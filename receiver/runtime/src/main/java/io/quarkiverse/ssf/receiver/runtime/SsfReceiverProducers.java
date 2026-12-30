package io.quarkiverse.ssf.receiver.runtime;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.net.ssl.SSLContext;

import jakarta.annotation.PostConstruct;
import jakarta.enterprise.inject.Disposes;
import jakarta.enterprise.inject.Instance;
import jakarta.enterprise.inject.Produces;
import jakarta.enterprise.inject.Typed;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;

import org.easyssf.core.event.SsfEventToken;
import org.easyssf.core.http.JdkSsfHttpClient;
import org.easyssf.core.http.SsfHttpClient;
import org.easyssf.receiver.event.SsfEventAction;
import org.easyssf.receiver.event.SsfEventActionHandler;
import org.easyssf.receiver.event.SsfEventHandler;
import org.easyssf.receiver.metrics.SsfReceiverMetrics;
import org.easyssf.receiver.poll.SsfPollAckStore;
import org.easyssf.receiver.push.SsfPushHandler;
import org.easyssf.receiver.set.SsfJtiDedupStore;
import org.easyssf.receiver.set.SsfSetPolicies;
import org.easyssf.receiver.set.SsfSetPolicy;
import org.easyssf.receiver.set.SsfSetProcessor;
import org.easyssf.receiver.set.SsfSetVerifier;
import org.easyssf.receiver.transmitter.SsfClientAssertionProvider;
import org.easyssf.receiver.transmitter.SsfTransmitter;
import org.easyssf.receiver.transmitter.SsfTransmitters;
import org.jboss.logging.Logger;

import io.quarkiverse.ssf.receiver.runtime.auth.OidcTransmitterTokenProviders;
import io.quarkiverse.ssf.receiver.runtime.event.SsfEventActions;
import io.quarkiverse.ssf.receiver.runtime.event.SsfEventAliases;
import io.quarkus.arc.DefaultBean;
import io.quarkus.arc.InjectableInstance;
import io.quarkus.arc.InstanceHandle;
import io.quarkus.runtime.configuration.ConfigurationException;
import io.quarkus.tls.TlsConfiguration;
import io.quarkus.tls.TlsConfigurationRegistry;

/**
 * Wires the easyssf receiver into CDI. Every producer is a {@link DefaultBean}: an
 * application bean of the same type replaces it.
 *
 * <ul>
 * <li>{@link SsfHttpClient}: the JDK HTTP client with the {@code http.*} timeouts and the
 * TLS configuration {@code http.tls-configuration-name}.</li>
 * <li>{@link SsfReceiverMetrics}: records nothing; {@code quarkus-micrometer} swaps in
 * the Micrometer implementation.</li>
 * <li>{@link SsfSetProcessor}: verifies, de-duplicates and dispatches SETs of every
 * transmitter to the {@link SsfEventHandler} beans. With a dedup store it renews the
 * claim of a SET every third of {@code dedup.lease} while the handlers run, so a handler
 * that runs longer than the lease keeps its SET.</li>
 * <li>{@link SsfPushHandler}: handles push requests, authenticating each transmitter
 * with its {@code push.expected-auth-header}.</li>
 * <li>A {@link SsfClientAssertionProvider} bean of the application, if any, provides the
 * JWT of {@code oauth2.client-auth-method=client-assertion}.</li>
 * <li>{@link SsfTransmitters}: one {@link SsfTransmitter} per configured transmitter,
 * built by {@link SsfTransmitterFactory} and customized by the
 * {@link SsfTransmitterCustomizer} beans. The pollers share the {@link SsfPollAckStore}
 * bean (in memory, or JDBC with {@code quarkus-agroal}).</li>
 * </ul>
 */
@Singleton
public class SsfReceiverProducers {

    private static final Logger LOG = Logger.getLogger(SsfReceiverProducers.class);

    @Inject
    SsfReceiverConfig config;

    @Inject
    SsfConfig sharedConfig;

    @PostConstruct
    void registerEventAliases() {
        SsfEventAliases.register(sharedConfig, config);
    }

    @Produces
    @Singleton
    @DefaultBean
    public SsfHttpClient httpClient(TlsConfigurationRegistry tlsRegistry) {
        SsfReceiverConfig.Http http = config.http();
        JdkSsfHttpClient httpClient = new JdkSsfHttpClient(http.connectTimeout(), http.readTimeout(),
                sslContext(http, tlsRegistry));
        httpClient.setUserAgent(http.userAgent().orElse(null));
        httpClient.setMaxResponseSize(http.maxResponseSize().asLongValue());
        return httpClient;
    }

    /**
     * The trust material and, for mutual TLS (RFC 8705), the client certificate of the
     * TLS configuration {@code http.tls-configuration-name}.
     *
     * @return {@code null} for the defaults of the JDK, when no name is configured
     */
    private static SSLContext sslContext(SsfReceiverConfig.Http http, TlsConfigurationRegistry tlsRegistry) {
        String name = http.tlsConfigurationName().filter(s -> !s.isBlank()).orElse(null);
        if (name == null) {
            return null;
        }
        String property = "quarkus.openid-ssf.receiver.http.tls-configuration-name: ";
        TlsConfiguration tls = tlsRegistry.get(name).orElseThrow(() -> new ConfigurationException(property
                + "there is no TLS configuration '" + name + "', configure it at quarkus.tls." + name + ".*"));
        try {
            return tls.createSSLContext();
        } catch (Exception e) {
            throw new ConfigurationException(property + "the TLS configuration '" + name + "' cannot be used: "
                    + e.getMessage(), e);
        }
    }

    @Produces
    @Singleton
    @DefaultBean
    public SsfReceiverMetrics metrics() {
        return SsfReceiverMetrics.NOOP;
    }

    /**
     * Processes the SETs of every transmitter: the issuer of a SET selects the
     * transmitter that verifies it. The transmitters are looked up when the first SET
     * arrives, as the pollers of the transmitters need the processor.
     */
    @Produces
    @Singleton
    @DefaultBean
    public SsfSetProcessor setProcessor(Instance<SsfTransmitters> transmitters, Instance<SsfJtiDedupStore> dedupStore,
            InjectableInstance<SsfEventHandler> handlers, SsfEventActionHandler eventActions,
            SsfReceiverMetrics metrics) {
        SsfJtiDedupStore store = config.dedup().enabled() ? dedupStore.get() : null;
        SsfSetVerifier verifier = new SsfSetVerifier() {
            @Override
            public SsfEventToken verify(String encodedSet) {
                return transmitters.get().verifier().verify(encodedSet);
            }

            // tells the metrics which issuers of rejected SETs are transmitters of the receiver
            @Override
            public boolean knowsIssuer(String issuer) {
                return transmitters.get().verifier().knowsIssuer(issuer);
            }
        };
        SsfSetProcessor processor = new SsfSetProcessor(verifier, store, withActions(orderedHandlers(handlers),
                eventActions));
        if (store != null) {
            // a handler may run longer than the lease: the claim is renewed meanwhile
            processor.setClaimRenewal(config.dedup().lease().dividedBy(3));
        }
        processor.setMetrics(metrics);
        processor.setStreamVerifications(issuer -> transmitters.get().streamVerification(issuer));
        processor.setUnderstoodSubjectMembers(Set.copyOf(config.understoodSubjectMembers()));
        processor.setCriticalSubjectMembers(issuer -> transmitters.get().criticalSubjectMembers(issuer));
        processor.setSubjectIssuers(issuer -> transmitters.get().subjectIssuers(issuer));
        return processor;
    }

    /** Stops the thread that renews the claims, if any was started. */
    void closeSetProcessor(@Disposes SsfSetProcessor processor) {
        processor.close();
    }

    @Produces
    @Singleton
    @DefaultBean
    public SsfPushHandler pushHandler(SsfSetProcessor processor, Instance<SsfTransmitters> transmitters,
            SsfReceiverMetrics metrics) {
        // with one transmitter the header is checked before the SET is even read; with
        // several it depends on the issuer of the SET at the shared endpoint
        SsfPushHandler handler = (config.configuredTransmitters().size() == 1)
                ? new SsfPushHandler(processor, transmitters.get().all().get(0).getPushAuthorizationHeader())
                : new SsfPushHandler(processor, issuer -> transmitters.get().pushAuthorizationHeader(issuer));
        handler.setMetrics(metrics);
        return handler;
    }

    @Produces
    @Singleton
    @DefaultBean
    public SsfTransmitters transmitters(SsfHttpClient httpClient, SsfSetProcessor processor,
            SsfReceiverMetrics metrics, Instance<OidcTransmitterTokenProviders> oidcProviders,
            Instance<SsfTransmitterCustomizer> customizers, Instance<SsfPollAckStore> ackStore,
            Instance<SsfClientAssertionProvider> clientAssertionProvider, Instance<SsfSetPolicy> setPolicies,
            Instance<SsfJtiDedupStore> dedupStore) {
        Map<String, SsfTransmitterConfig> configured = config.configuredTransmitters();
        if (configured.isEmpty()) {
            throw new ConfigurationException("quarkus.openid-ssf.receiver.transmitter-issuer: the issuer of the SSF "
                    + "transmitter must be configured, or transmitters under quarkus.openid-ssf.receiver.<name>. Set "
                    + "quarkus.openid-ssf.receiver.enabled=false to switch the receiver off.");
        }
        OidcTransmitterTokenProviders oidc = oidcProviders.isResolvable() ? oidcProviders.get() : null;
        List<SsfTransmitterCustomizer> customizerList = customizers.stream().toList();
        List<SsfSetPolicy> policies = setPolicies.stream().toList();
        List<SsfTransmitter> transmitters = new ArrayList<>();
        SsfPollAckStore acks = ackStore.isResolvable() ? ackStore.get() : null;
        SsfJtiDedupStore dedup = (config.dedup().enabled() && dedupStore.isResolvable()) ? dedupStore.get() : null;
        SsfClientAssertionProvider assertions = clientAssertionProvider.isResolvable() ? clientAssertionProvider.get()
                : null;
        configured.forEach((name, transmitterConfig) -> {
            SsfTransmitter.Builder builder = SsfTransmitterFactory.builder(name, transmitterConfig, httpClient,
                    processor, metrics, oidc, acks, assertions);
            customizerList.forEach(customizer -> customizer.customize(builder));
            // after the customizers: whatever verifier the transmitter ends up with is held
            // to the age the configuration says, then to the policies of the application
            if (builder.verifier() != null) {
                List<SsfSetPolicy> all = new ArrayList<>();
                SsfTransmitterFactory.configuredMaxAge(name, transmitterConfig.setValidation()).ifPresent(all::add);
                all.addAll(policies);
                builder.verifier(SsfSetPolicies.apply(builder.verifier(), all));
            }
            SsfTransmitter transmitter = builder.build();
            // said now and not with the first SET or poll: the stores in a database keep an
            // issuer of 255 characters, and the poller is known by the issuer. Only of a
            // store that is used: the one for acknowledgements is there without a poller too
            try {
                if (dedup != null) {
                    dedup.requireStorableIssuer(transmitter.getIssuer());
                }
                if (acks != null && transmitter.getPoller() != null) {
                    acks.requireStorableIssuer(transmitter.getIssuer());
                }
            } catch (IllegalArgumentException e) {
                throw new ConfigurationException(
                        SsfTransmitterFactory.prefix(name) + "transmitter-issuer: " + e.getMessage(), e);
            }
            transmitters.add(transmitter);
        });
        try {
            SsfTransmitters all = new SsfTransmitters(transmitters);
            if (all.all().size() > 1) {
                LOG.infof("SSF transmitters: %s", all.all());
            }
            return all;
        } catch (IllegalArgumentException e) {
            throw new ConfigurationException("quarkus.openid-ssf.receiver: " + e.getMessage(), e);
        }
    }

    /**
     * Applies the actions of {@code event-actions.*}: the built-in {@code log} and the
     * {@link SsfEventAction} beans of the application, by their names. It is a bean of
     * its own type only, so that the application without an {@link SsfEventHandler} bean
     * keeps the default one, and it is not one of the handlers an application orders.
     */
    @Produces
    @Singleton
    @DefaultBean
    @Typed(SsfEventActionHandler.class)
    public SsfEventActionHandler eventActionHandler(InjectableInstance<SsfEventAction> actions) {
        List<InstanceHandle<SsfEventAction>> handles = new ArrayList<>();
        actions.handles().forEach(handles::add);
        handles.sort(Comparator.comparingInt((InstanceHandle<SsfEventAction> h) -> h.getBean().getPriority())
                .reversed());
        return SsfEventActions.handler(config, handles.stream().map(InstanceHandle::get).toList());
    }

    /** The handlers of the application, then the actions of the configuration. */
    private static List<SsfEventHandler> withActions(List<SsfEventHandler> handlers, SsfEventActionHandler actions) {
        List<SsfEventHandler> all = new ArrayList<>(handlers);
        // one the application declared as an SsfEventHandler bean is among them already
        if (!all.contains(actions)) {
            all.add(actions);
        }
        return all;
    }

    /**
     * The handler beans, those with a higher {@code @Priority} first; the order of beans
     * without one is unspecified.
     */
    private static List<SsfEventHandler> orderedHandlers(InjectableInstance<SsfEventHandler> handlers) {
        List<InstanceHandle<SsfEventHandler>> handles = new ArrayList<>();
        handlers.handles().forEach(handles::add);
        handles.sort(Comparator.comparingInt((InstanceHandle<SsfEventHandler> h) -> h.getBean().getPriority())
                .reversed());
        return handles.stream().map(InstanceHandle::get).toList();
    }
}
