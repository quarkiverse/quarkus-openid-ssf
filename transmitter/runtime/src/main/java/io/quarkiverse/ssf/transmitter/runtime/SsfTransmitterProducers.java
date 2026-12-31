package io.quarkiverse.ssf.transmitter.runtime;

import java.io.IOException;
import java.io.InputStream;
import java.net.URISyntaxException;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import jakarta.annotation.PostConstruct;
import jakarta.enterprise.inject.Disposes;
import jakarta.enterprise.inject.Instance;
import jakarta.enterprise.inject.Produces;
import jakarta.enterprise.inject.Typed;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;

import org.easyssf.core.http.JdkSsfHttpClient;
import org.easyssf.core.http.SsfHttpClient;
import org.easyssf.core.support.SsfUris;
import org.easyssf.transmitter.SsfTransmitter;
import org.easyssf.transmitter.SsfTransmitterCustomizer;
import org.easyssf.transmitter.auth.SsfReceiverAuthenticator;
import org.easyssf.transmitter.auth.SsfReceiverAuthenticatorContribution;
import org.easyssf.transmitter.auth.SsfTransmitterAuthorizer;
import org.easyssf.transmitter.auth.oauth2.NimbusSsfDpopProofVerifier;
import org.easyssf.transmitter.auth.oauth2.SsfAccessTokenVerifier;
import org.easyssf.transmitter.auth.oauth2.SsfAccessTokenVerifierFactory;
import org.easyssf.transmitter.auth.oauth2.SsfDpopProofStore;
import org.easyssf.transmitter.auth.oauth2.SsfDpopProofVerifier;
import org.easyssf.transmitter.auth.oauth2.SsfOAuth2Receivers;
import org.easyssf.transmitter.auth.oauth2.SsfOAuth2Settings;
import org.easyssf.transmitter.delivery.SsfSetDelivery;
import org.easyssf.transmitter.delivery.poll.SsfPollService;
import org.easyssf.transmitter.delivery.push.JdkSsfSetPusher;
import org.easyssf.transmitter.delivery.push.SsfHttpSetPusher;
import org.easyssf.transmitter.delivery.push.SsfPushAuthorizer;
import org.easyssf.transmitter.delivery.push.SsfSetPusher;
import org.easyssf.transmitter.http.SsfTransmitterEndpoints;
import org.easyssf.transmitter.lock.SsfTransmitterLock;
import org.easyssf.transmitter.metadata.SseTransmitterMetadataProvider;
import org.easyssf.transmitter.metadata.SsfTransmitterMetadataProvider;
import org.easyssf.transmitter.metrics.SsfTransmitterMetrics;
import org.easyssf.transmitter.observation.SsfTransmitterObservations;
import org.easyssf.transmitter.outbox.SsfOutboxListener;
import org.easyssf.transmitter.outbox.SsfOutboxStore;
import org.easyssf.transmitter.receiver.SsfReceiverRegistration;
import org.easyssf.transmitter.receiver.SsfReceiverRegistrationStore;
import org.easyssf.transmitter.receiver.SsfReceiverSettings;
import org.easyssf.transmitter.receiver.SsfReceiverSettingsException;
import org.easyssf.transmitter.registry.SsfTransmitterResolver;
import org.easyssf.transmitter.registry.SsfTransmitters;
import org.easyssf.transmitter.set.NimbusSsfSetSigner;
import org.easyssf.transmitter.set.SsfSetFactory;
import org.easyssf.transmitter.set.SsfSetSigner;
import org.easyssf.transmitter.settings.SsfTransmitterSettings;
import org.easyssf.transmitter.stream.SsfEventMapper;
import org.easyssf.transmitter.stream.SsfPushEndpointPolicy;
import org.easyssf.transmitter.stream.SsfSecretStore;
import org.easyssf.transmitter.stream.SsfStreamEventFilter;
import org.easyssf.transmitter.stream.SsfStreamStore;
import org.easyssf.transmitter.stream.SsfStreamSubjectStore;
import org.easyssf.transmitter.stream.SsfSubjectMapper;
import org.easyssf.transmitter.stream.SsfSubjectMatcher;
import org.easyssf.transmitter.thread.SsfTransmitterThreads;
import org.eclipse.microprofile.config.Config;
import org.eclipse.microprofile.config.ConfigProvider;
import org.jboss.logging.Logger;

import io.quarkus.arc.DefaultBean;
import io.quarkus.arc.InjectableInstance;
import io.quarkus.arc.InstanceHandle;
import io.quarkus.runtime.configuration.ConfigurationException;
import io.quarkus.tls.TlsConfiguration;
import io.quarkus.tls.TlsConfigurationRegistry;

/**
 * Produces the beans of the SSF transmitter from easyssf's parts; every one is a
 * {@link DefaultBean} that a bean of the application replaces. The counterpart of
 * easyssf's {@code SsfTransmitterAutoConfiguration} for Spring Boot.
 *
 * <ul>
 * <li>The transmitter of {@code quarkus.openid-ssf.transmitter.issuer}:
 * {@link SsfTransmitterSettings}, {@link SsfSetSigner} and the {@link SsfTransmitter},
 * built with the store beans (in memory, or JDBC with {@code quarkus-agroal}), the
 * optional beans of its parts and the {@link SsfTransmitterCustomizer} beans.</li>
 * <li>{@link SsfTransmitters}: every {@link SsfTransmitter} bean, by its issuer. An
 * application with a transmitter for each tenant declares them as beans or registers them
 * there while it runs; with an {@link SsfTransmitterResolver} bean of its own the
 * endpoints ask that instead.</li>
 * <li>{@link SsfReceiverAuthenticator}: the receivers of the configuration with a fixed
 * token, the ones that are clients of an authorization server, and the
 * {@link SsfReceiverAuthenticatorContribution} beans.</li>
 * <li>{@link SsfTransmitterEndpoints}: what the Vert.x route hands the requests to.</li>
 * </ul>
 */
@Singleton
public class SsfTransmitterProducers {

    static final String PREFIX = "quarkus.openid-ssf.transmitter.";

    private static final Logger LOG = Logger.getLogger(SsfTransmitterProducers.class);

    @Inject
    SsfTransmitterConfig config;

    @Inject
    SsfConfig sharedConfig;

    /** The event families and aliases of {@code quarkus.openid-ssf.*}, before a bean resolves an event type. */
    @PostConstruct
    void registerEventTypes() {
        sharedConfig.apply();
    }

    // ---- the transmitter of the configuration

    @Produces
    @Singleton
    @DefaultBean
    public SsfTransmitterSettings settings() {
        String issuer = config.issuer().filter(value -> !value.isBlank())
                .orElseThrow(() -> new ConfigurationException(PREFIX + "issuer: the issuer of the SSF transmitter "
                        + "must be configured. An application with several transmitters declares them as "
                        + "SsfTransmitter beans; set " + PREFIX + "enabled=false to switch the transmitter off."));
        SsfTransmitterSettings.Builder settings;
        try {
            settings = SsfTransmitterSettings.builder(issuer);
        } catch (IllegalArgumentException e) {
            // not the message of the parser for an issuer that is no URL, nor the parser's exception as the
            // cause: both quote the issuer, with a query it may have
            if (e.getCause() instanceof URISyntaxException) {
                throw new ConfigurationException(PREFIX + "issuer: the issuer is no URL");
            }
            throw new ConfigurationException(PREFIX + "issuer: " + e.getMessage(), e);
        }
        try {
            config.eventsSupported().filter(events -> !events.isEmpty()).ifPresent(settings::eventsSupported);
        } catch (IllegalArgumentException e) {
            // a name that is no event type, alias or family
            throw new ConfigurationException(PREFIX + "events-supported: " + e.getMessage(), e);
        }
        List<String> insecure = config.insecurePushEndpointUrls().orElse(List.of());
        try {
            settings.insecurePushEndpointPatterns(insecure);
        } catch (IllegalArgumentException e) {
            throw new ConfigurationException(PREFIX + "insecure-push-endpoint-urls: " + e.getMessage(), e);
        }
        if (!insecure.isEmpty()) {
            LOG.warnf("The SSF transmitter pushes SETs without TLS to %s (%sinsecure-push-endpoint-urls), which is for "
                    + "development only", shown(insecure), PREFIX);
        }
        if (!config.subjectManagementEnabled() && config.defaultSubjects() != SsfTransmitterConfig.DefaultSubjects.ALL) {
            // not refused: the application may register the subjects of the streams itself
            LOG.warnf("%1$ssubject-management-enabled=false with %1$sdefault-subjects=NONE: no receiver can add a "
                    + "subject, so a stream gets events only of the subjects the application registers for it "
                    + "itself, and none until it does", PREFIX);
        }
        try {
            return settings.deliveryMethods(config.deliveryMethods())
                    .profiles(config.profiles())
                    .defaultSubjects(config.defaultSubjects().name())
                    .subjectManagementEnabled(config.subjectManagementEnabled())
                    .authorizationSchemes(config.authorizationSchemes())
                    .maxPollEvents(config.maxPollEvents())
                    .maxSetSize(Math.toIntExact(config.maxSetSize().asLongValue()))
                    .minVerificationInterval(config.minVerificationInterval())
                    .verifyStreamAfterCreation(config.verifyStreamAfterCreation())
                    .verifyStreamAfterCreationDelay(config.verifyStreamAfterCreationDelay())
                    .streamPerDeliveryMethod(config.streamPerDeliveryMethod())
                    .inactivityTimeout(config.inactivityTimeout().orElse(null))
                    .inactivityAction(config.inactivityAction())
                    .build();
        } catch (IllegalArgumentException | ArithmeticException e) {
            throw new ConfigurationException("quarkus.openid-ssf.transmitter: " + e.getMessage(), e);
        }
    }

    @Produces
    @Singleton
    @DefaultBean
    public SsfSetSigner signer() {
        String key = config.signing().jwkLocation().filter(value -> !value.isBlank()).orElse(null);
        String keys = config.signing().jwkSetLocation().filter(value -> !value.isBlank()).orElse(null);
        if (key != null && keys != null) {
            throw new ConfigurationException(PREFIX + "signing.jwk-set-location: set either jwk-location, for one "
                    + "key, or jwk-set-location, for several, not both");
        }
        if (keys != null) {
            try {
                NimbusSsfSetSigner signer = NimbusSsfSetSigner.ofJwkSet(read(keys));
                LOG.infof("The SSF transmitter signs with the key %s and publishes %s", signer.keyId(),
                        signer.publishedKeyIds());
                return signer;
            } catch (IOException | IllegalArgumentException e) {
                throw new ConfigurationException(PREFIX + "signing.jwk-set-location: the signing keys could not be "
                        + "read from " + keys + ": " + e.getMessage(), e);
            }
        }
        if (key != null) {
            try {
                return NimbusSsfSetSigner.ofJwk(read(key));
            } catch (IOException | IllegalArgumentException e) {
                throw new ConfigurationException(PREFIX + "signing.jwk-location: the signing key could not be read "
                        + "from " + key + ": " + e.getMessage(), e);
            }
        }
        LOG.warnf("The SSF transmitter signs with a key generated for this run, as neither %1$ssigning.jwk-location "
                + "nor %1$ssigning.jwk-set-location is set: fine for development, but every instance and every start "
                + "has another key", PREFIX);
        return NimbusSsfSetSigner.generate();
    }

    /** A classpath resource if there is one of that name, a file otherwise. */
    private static String read(String location) throws IOException {
        String resource = location.startsWith("classpath:") ? location.substring("classpath:".length()) : location;
        try (InputStream input = Thread.currentThread().getContextClassLoader()
                .getResourceAsStream(resource.startsWith("/") ? resource.substring(1) : resource)) {
            if (input != null) {
                return new String(input.readAllBytes(), StandardCharsets.UTF_8);
            }
        }
        if (location.startsWith("classpath:")) {
            throw new IOException("no such classpath resource");
        }
        return Files.readString(Path.of(location.startsWith("file:") ? location.substring("file:".length()) : location));
    }

    @Produces
    @Singleton
    @DefaultBean
    public SsfSetPusher pusher(TlsConfigurationRegistry tlsRegistry, Instance<SsfPushAuthorizer> authorizer) {
        HttpClient.Builder client = HttpClient.newBuilder().connectTimeout(config.push().connectTimeout());
        String name = config.push().tlsConfigurationName().filter(value -> !value.isBlank()).orElse(null);
        if (name != null) {
            String property = PREFIX + "push.tls-configuration-name: ";
            TlsConfiguration tls = tlsRegistry.get(name).orElseThrow(() -> new ConfigurationException(property
                    + "there is no TLS configuration '" + name + "', configure it at quarkus.tls." + name + ".*"));
            try {
                client.sslContext(tls.createSSLContext());
            } catch (Exception e) {
                throw new ConfigurationException(property + "the TLS configuration '" + name + "' cannot be used: "
                        + e.getMessage(), e);
            }
        }
        SsfHttpSetPusher pusher = new JdkSsfSetPusher(client.build());
        if (authorizer.isResolvable()) {
            pusher.setAuthorizer(authorizer.get());
        }
        return pusher;
    }

    @Produces
    @Singleton
    @DefaultBean
    public SsfTransmitterMetrics metrics() {
        return SsfTransmitterMetrics.NOOP;
    }

    /**
     * The transmitter of the configuration. Closed with the application; what waits for
     * delivery stays in the outbox.
     */
    @Produces
    @Singleton
    @DefaultBean
    public SsfTransmitter transmitter(SsfTransmitterSettings settings, SsfSetSigner signer, SsfStreamStore streamStore,
            SsfStreamSubjectStore subjectStore, SsfOutboxStore outboxStore, SsfSetPusher pusher,
            SsfReceiverRegistrationStore receiverRegistrations, SsfTransmitterMetrics metrics,
            Instance<SsfTransmitterMetadataProvider> metadataProvider,
            Instance<SseTransmitterMetadataProvider> sseMetadataProvider, Instance<SsfPollService> pollService,
            Instance<SsfSetFactory> setFactory, Instance<SsfStreamEventFilter> eventFilter,
            Instance<SsfSetDelivery> delivery, Instance<SsfOutboxListener> outboxListeners,
            Instance<SsfTransmitterLock> lock, Instance<SsfSubjectMapper> subjectMapper,
            Instance<SsfSubjectMatcher> subjectMatchers,
            Instance<SsfEventMapper> eventMapper, Instance<SsfTransmitterThreads> threads,
            Instance<SsfPushEndpointPolicy> pushEndpointPolicy, Instance<SsfSecretStore> secretStore,
            Instance<SsfTransmitterObservations> observations, Instance<SsfTransmitterAuthorizer> authorizer,
            Instance<SsfTransmitterCustomizer> customizers) {
        SsfTransmitter.Builder builder = SsfTransmitter.builder(settings, signer)
                .streamStore(streamStore)
                .subjectStore(subjectStore)
                .outboxStore(outboxStore)
                .receiverRegistrationStore(receiverRegistrations)
                .pusher(pusher)
                .metrics(metrics);
        optional(metadataProvider).ifPresent(builder::metadataProvider);
        optional(sseMetadataProvider).ifPresent(builder::sseMetadataProvider);
        optional(pollService).ifPresent(builder::pollService);
        optional(setFactory).ifPresent(builder::setFactory);
        optional(eventFilter).ifPresent(builder::eventFilter);
        optional(delivery).ifPresent(builder::delivery);
        optional(lock).ifPresent(builder::lock);
        optional(subjectMapper).ifPresent(builder::subjectMapper);
        // the matchers of the application, and the one the property asks for
        List<SsfSubjectMatcher> matchers = new ArrayList<>(subjectMatchers.stream().toList());
        if (config.matchSubjectsByOrigin()) {
            matchers.add(SsfSubjectMatcher.uriOrigin());
        }
        if (!matchers.isEmpty()) {
            builder.subjectMatcher(SsfSubjectMatcher.anyOf(matchers));
        }
        optional(eventMapper).ifPresent(builder::eventMapper);
        // the policy of the application, or the rules of the library; the property adds to either
        SsfPushEndpointPolicy policy = optional(pushEndpointPolicy).orElseGet(SsfPushEndpointPolicy::standard);
        builder.pushEndpointPolicy(config.publicPushEndpointsOnly()
                ? policy.and(SsfPushEndpointPolicy.publicAddressesOnly())
                : policy);
        optional(secretStore).ifPresent(builder::secretStore);
        optional(observations).ifPresent(builder::observations);
        optional(authorizer).ifPresent(builder::authorizer);
        optional(threads).ifPresent(builder::threads);
        builder.pushSettings(config.outbox().toPushSettings());
        builder.pollSettings(config.outbox().toPollSettings());
        SsfOutboxListener[] listeners = outboxListeners.stream().toArray(SsfOutboxListener[]::new);
        if (listeners.length > 0) {
            builder.outboxListener(SsfOutboxListener.composite(listeners));
        }
        customizers.forEach(customizer -> customizer.customize(builder));
        try {
            SsfTransmitter transmitter = builder.build();
            LOG.infof("SSF transmitter %s delivers by %s", SsfUris.forMessage(settings.issuer()),
                    settings.deliveryMethods());
            return transmitter;
        } catch (IllegalArgumentException | IllegalStateException e) {
            throw new ConfigurationException("quarkus.openid-ssf.transmitter: " + e.getMessage(), e);
        }
    }

    void close(@Disposes SsfTransmitter transmitter) {
        transmitter.close();
    }

    // ---- all transmitters

    /**
     * Every {@link SsfTransmitter} bean, to find by its issuer; further ones are
     * registered while the application runs. The transmitter of the configuration is
     * left out where no issuer is configured, so that an application may have none, or
     * only ones of its own.
     */
    @Produces
    @Singleton
    @DefaultBean
    @Typed(SsfTransmitters.class)
    public SsfTransmitters transmitters(InjectableInstance<SsfTransmitter> transmitters) {
        SsfTransmitters registry = new SsfTransmitters();
        boolean configured = config.issuer().filter(value -> !value.isBlank()).isPresent();
        for (InstanceHandle<SsfTransmitter> handle : transmitters.handles()) {
            if (!configured && handle.getBean().isDefaultBean()) {
                continue;
            }
            registry.register(handle.get());
        }
        return registry;
    }

    @Produces
    @Singleton
    @DefaultBean
    public SsfTransmitterEndpoints endpoints(SsfTransmitters transmitters, Instance<SsfTransmitterResolver> resolver,
            SsfReceiverAuthenticator authenticator) {
        // SsfTransmitters is typed as itself only, so a resolver bean is one of the application
        SsfTransmitterEndpoints endpoints = new SsfTransmitterEndpoints(
                resolver.isResolvable() ? resolver.get() : transmitters, authenticator);
        applyDefaults(endpoints, config);
        return endpoints;
    }

    /** URLs of the configuration as a log may have them: without query, fragment and user information. */
    private static List<String> shown(Collection<String> urls) {
        return urls.stream().map(SsfUris::forMessage).toList();
    }

    /**
     * Sets {@code endpoints.max-request-size} and {@code endpoints.cors.enabled}, also on
     * the endpoints an application declares itself, unless it said these itself.
     */
    static void applyDefaults(SsfTransmitterEndpoints endpoints, SsfTransmitterConfig config) {
        try {
            endpoints.setDefaultMaxRequestSize(Math.toIntExact(config.endpoints().maxRequestSize().asLongValue()));
        } catch (IllegalArgumentException | ArithmeticException e) {
            throw new ConfigurationException(PREFIX + "endpoints.max-request-size: " + e.getMessage(), e);
        }
        endpoints.setDefaultCorsEnabled(config.endpoints().cors().enabled());
    }

    // ---- receivers

    /**
     * The receivers of {@code quarkus.openid-ssf.transmitter.receivers.*} for the
     * transmitter of the configuration: the ones with a fixed token, the ones that are
     * clients of an authorization server ({@code issuer-uri}), and what the application
     * contributes. What a receiver has to be like, and which authenticator knows it,
     * decides easyssf ({@link SsfReceiverSettings}, {@link SsfOAuth2Receivers}).
     */
    @Produces
    @Singleton
    @DefaultBean
    public SsfReceiverAuthenticator receiverAuthenticator(Instance<SsfReceiverAuthenticatorContribution> contributions,
            SsfReceiverRegistrationStore receiverRegistrations, Instance<SsfHttpClient> httpClient,
            Instance<SsfAccessTokenVerifierFactory> verifiers, Instance<SsfTenantVerifiers> tenantVerifiers,
            SsfDpopProofVerifier dpopProofVerifier) {
        List<SsfReceiverAuthenticator> receivers = new ArrayList<>();
        List<SsfReceiverSettings> settings = receiverSettings(config);
        SsfOAuth2Settings oauth2 = oauth2Settings(config);
        SsfHttpClient client = optional(httpClient).orElseGet(JdkSsfHttpClient::new);
        try {
            // a receiver that is a client and names no issuer is one a contribution knows by its client
            receivers.addAll(SsfReceiverSettings.fixedTokenAuthenticators(settings, !contributions.isUnsatisfied()));
            // the tokens of a tenant are verified by quarkus-oidc, the others by the factory of the
            // application or the one on Nimbus
            SsfAccessTokenVerifierFactory others = optional(verifiers)
                    .orElseGet(() -> SsfAccessTokenVerifierFactory.nimbus(client, oauth2));
            Map<String, SsfAccessTokenVerifier> ofTenants = tenantVerifiers(config, tenantVerifiers);
            receivers.addAll(SsfOAuth2Receivers.authenticators(settings, oauth2, receiverRegistrations,
                    (tokenIssuer, jwkSetUri) -> ofTenants.containsKey(tokenIssuer) ? ofTenants.get(tokenIssuer)
                            : others.create(tokenIssuer, jwkSetUri),
                    client, dpopProofVerifier));
        } catch (SsfReceiverSettingsException e) {
            throw invalid(e);
        }
        contributions.stream().map(SsfReceiverAuthenticatorContribution::authenticator).forEach(receivers::add);
        String issuer = config.issuer().filter(value -> !value.isBlank()).orElse(null);
        if (issuer == null) {
            if (!receivers.isEmpty()) {
                LOG.warnf("The SSF receivers of the configuration are not used: they belong to the transmitter of "
                        + "%sissuer, which is not set. An application with several transmitters declares an "
                        + "SsfReceiverAuthenticator that knows the receivers of each", PREFIX);
            }
            return SsfReceiverAuthenticator.anyOf(List.of());
        }
        if (receivers.isEmpty()) {
            LOG.warnf("No SSF receiver is configured at %sreceivers and there is no SsfReceiverAuthenticator bean: "
                    + "the stream management API answers every request with 401", PREFIX);
        }
        return SsfReceiverAuthenticator.forIssuer(issuer, SsfReceiverAuthenticator.anyOf(receivers));
    }

    /**
     * Verifies the DPoP proof of a receiver whose access token is bound to a key (RFC
     * 9449). The proofs that were used are remembered in memory, or in the
     * {@link SsfDpopProofStore} of the application, which several instances share.
     */
    @Produces
    @Singleton
    @DefaultBean
    public SsfDpopProofVerifier dpopProofVerifier(Instance<SsfDpopProofStore> proofs) {
        return proofs.isResolvable() ? new NimbusSsfDpopProofVerifier(proofs.get()) : new NimbusSsfDpopProofVerifier();
    }

    private static SsfOAuth2Settings oauth2Settings(SsfTransmitterConfig config) {
        SsfTransmitterConfig.Oauth2 oauth2 = config.oauth2();
        List<String> insecureUrls = oauth2.insecureUrls().orElse(List.of());
        if (!insecureUrls.isEmpty()) {
            LOG.warnf("The SSF transmitter calls authorization servers without TLS at %s (%soauth2.insecure-urls), "
                    + "which is for development only", shown(insecureUrls), PREFIX);
        }
        try {
            return SsfOAuth2Settings.builder()
                    .insecureUrlPatterns(insecureUrls)
                    .manageScope(oauth2.manageScope())
                    .readScope(oauth2.readScope())
                    .clientCredentialsOnly(oauth2.clientCredentialsOnly())
                    .audiences(oauth2.audiences().orElse(List.of()))
                    .clientIdClaims(oauth2.clientIdClaims())
                    .clientTokenClaims(oauth2.clientTokenClaims())
                    .introspectionCacheDuration(oauth2.introspectionCacheDuration())
                    .build();
        } catch (IllegalArgumentException e) {
            throw new ConfigurationException(PREFIX + "oauth2: " + e.getMessage(), e);
        }
    }

    /**
     * Checks the receivers of the configuration against the transmitter of the
     * configuration without registering them: an application with a store or an
     * authenticator of its own replaces the beans that would.
     */
    static void validateConfigured(SsfTransmitterConfig config, SsfTransmitterSettings settings) {
        try {
            SsfReceiverSettings.validate(settings, receiverSettings(config));
        } catch (SsfReceiverSettingsException e) {
            throw invalid(e);
        }
    }

    /**
     * Registers the receivers of the configuration for the transmitter of the
     * configuration, in whatever store there is.
     *
     * @param settings the settings of that transmitter, asked for only if it has an issuer
     */
    public static void registerConfigured(SsfReceiverRegistrationStore store, SsfTransmitterConfig config,
            Instance<SsfTransmitterSettings> settings) {
        if (config.issuer().filter(value -> !value.isBlank()).isEmpty()) {
            return;
        }
        try {
            SsfReceiverSettings.register(store, settings.get(), receiverSettings(config));
        } catch (SsfReceiverSettingsException e) {
            throw invalid(e);
        }
    }

    /**
     * What verifies the tokens of the receivers that are clients of a tenant of
     * {@code quarkus-oidc}, by the issuer of that tenant. Asked for at the start, so that
     * a tenant nobody knows is said then.
     */
    private static Map<String, SsfAccessTokenVerifier> tenantVerifiers(SsfTransmitterConfig config,
            Instance<SsfTenantVerifiers> tenantVerifiers) {
        Map<String, SsfAccessTokenVerifier> byIssuer = new LinkedHashMap<>();
        Map<String, String> tenants = new LinkedHashMap<>();
        config.receivers().forEach((name, receiver) -> {
            String tenant = text(receiver.oidcTenant());
            if (tenant == null) {
                return;
            }
            String property = PREFIX + "receivers." + name + ".oidc-tenant";
            if (!tenantVerifiers.isResolvable()) {
                throw new ConfigurationException(property + ": a receiver that is a client of an OIDC tenant needs "
                        + "the quarkus-oidc extension");
            }
            String tenantIssuer = tenantIssuer(name, receiver);
            String other = tenants.putIfAbsent(tenantIssuer, tenant);
            if (other != null && !other.equalsIgnoreCase(tenant)) {
                throw new ConfigurationException(property + ": the tenants '" + other + "' and '" + tenant
                        + "' have the same issuer " + tenantIssuer + ", whose tokens one of them verifies");
            }
            byIssuer.computeIfAbsent(tenantIssuer, issuer -> tenantVerifiers.get().verifier(tenant));
        });
        return byIssuer;
    }

    /**
     * The issuer of the tokens of a receiver that is a client of a tenant of
     * {@code quarkus-oidc}: what the receiver says, what the tenant expects of its tokens,
     * or where its provider is, which is the issuer of most providers.
     */
    private static String tenantIssuer(String name, SsfTransmitterConfig.Receiver receiver) {
        String issuer = text(receiver.issuerUri());
        if (issuer != null) {
            return issuer;
        }
        String tenant = receiver.oidcTenant().orElseThrow().strip();
        String tenantPrefix = "default".equalsIgnoreCase(tenant) ? "quarkus.oidc."
                : "quarkus.oidc." + (tenant.contains(".") ? "\"" + tenant + "\"" : tenant) + ".";
        Config properties = ConfigProvider.getConfig();
        issuer = text(properties.getOptionalValue(tenantPrefix + "token.issuer", String.class)
                .filter(value -> !"any".equals(value)));
        if (issuer == null) {
            issuer = text(properties.getOptionalValue(tenantPrefix + "auth-server-url", String.class));
        }
        if (issuer == null) {
            throw new ConfigurationException(PREFIX + "receivers." + name + ".issuer-uri: the issuer of the access "
                    + "tokens of the OIDC tenant '" + tenant + "' is not known. Set " + tenantPrefix + "token.issuer, "
                    + tenantPrefix + "auth-server-url or this property");
        }
        return issuer;
    }

    /** The receivers of the configuration as easyssf takes them. */
    static List<SsfReceiverSettings> receiverSettings(SsfTransmitterConfig config) {
        List<SsfReceiverSettings> receivers = new ArrayList<>();
        config.receivers().forEach((name, receiver) -> {
            try {
                SsfReceiverRegistration.Builder registration = SsfReceiverRegistration.builder(name)
                        .audience(receiver.audience().orElse(List.of()))
                        .access(receiver.access())
                        .profile(receiver.profile())
                        .minVerificationInterval(receiver.minVerificationInterval().orElse(null))
                        .inactivityTimeout(receiver.inactivityTimeout().orElse(null))
                        .defaultStreamStatus(receiver.defaultStreamStatus().orElse(null))
                        .verifyStreamAfterCreation(receiver.verifyStreamAfterCreation().orElse(null))
                        .verificationRegardlessOfStatus(receiver.verificationRegardlessOfStatus().orElse(null))
                        .tracePropagation(receiver.tracePropagation().orElse(null))
                        .pushEndpointPatterns(receiver.pushEndpointUrls().orElse(List.of()));
                receiver.events().filter(events -> !events.isEmpty()).ifPresent(registration::events);
                receiver.deliveryMethods().filter(methods -> !methods.isEmpty())
                        .ifPresent(registration::deliveryMethods);
                boolean ofTenant = text(receiver.oidcTenant()) != null;
                if (ofTenant && (text(receiver.jwkSetUri()) != null || introspection(receiver.introspection()) != null)) {
                    throw new ConfigurationException(PREFIX + "receivers." + name + ".oidc-tenant: the keys and the "
                            + "introspection of a tenant are configured at quarkus.oidc, not with jwk-set-uri or "
                            + "introspection of the receiver");
                }
                receivers.add(SsfReceiverSettings.builder(registration.build())
                        .accessToken(receiver.accessToken().orElse(null))
                        .clientId(receiver.clientId().orElse(null))
                        .authorizationServer(ofTenant ? tenantIssuer(name, receiver) : receiver.issuerUri().orElse(null))
                        .jwkSetUri(receiver.jwkSetUri().orElse(null))
                        .introspection(introspection(receiver.introspection()))
                        .build());
            } catch (IllegalArgumentException e) {
                throw new ConfigurationException(PREFIX + "receivers." + name + ": " + e.getMessage(), e);
            }
        });
        return receivers;
    }

    /** How the authorization server of a receiver is asked, {@code null} if nothing of it is set. */
    private static SsfReceiverSettings.Introspection introspection(SsfTransmitterConfig.Introspection introspection) {
        String uri = text(introspection.uri());
        String clientId = text(introspection.clientId());
        String clientSecret = text(introspection.clientSecret());
        if (uri == null && clientId == null && clientSecret == null) {
            return null;
        }
        return new SsfReceiverSettings.Introspection(uri, clientId, clientSecret,
                introspection.clientAuthenticationMethod(), text(introspection.clientAssertionAudience()));
    }

    private static String text(Optional<String> value) {
        return value.filter(text -> !text.isBlank()).orElse(null);
    }

    /** What easyssf refuses of a receiver, said with the name of its property. */
    private static ConfigurationException invalid(SsfReceiverSettingsException e) {
        if (e.receiver() == null) {
            return new ConfigurationException(PREFIX + "receivers: " + e.getMessage(), e);
        }
        String property = PREFIX + "receivers." + e.receiver() + switch (e.setting()) {
            case ACCESS -> ".access";
            case ACCESS_TOKEN -> ".access-token";
            case CLIENT_ID -> ".client-id";
            case PROFILE -> ".profile";
            case ISSUER, METADATA_URI -> ".issuer-uri";
            case JWK_SET_URI -> ".jwk-set-uri";
            case INTROSPECTION, INTROSPECTION_URI -> ".introspection.uri";
            case INTROSPECTION_CLIENT_ID -> ".introspection.client-id";
            case INTROSPECTION_CLIENT_SECRET -> ".introspection.client-secret";
        };
        String hint = switch (e.setting()) {
            case PROFILE -> ", see " + PREFIX + "profiles";
            case METADATA_URI, JWK_SET_URI, INTROSPECTION_URI -> " (" + PREFIX + "oauth2.insecure-urls)";
            default -> "";
        };
        // the value that was refused, where easyssf says it: the issuer of a receiver, without a
        // query, which may hold a secret
        String value = (e.value() != null) ? "=" + SsfUris.forMessage(e.value()) : "";
        return new ConfigurationException(property + value + ": " + e.getMessage() + hint, e);
    }

    private static <T> Optional<T> optional(Instance<T> instance) {
        return instance.isResolvable() ? Optional.of(instance.get()) : Optional.empty();
    }
}
