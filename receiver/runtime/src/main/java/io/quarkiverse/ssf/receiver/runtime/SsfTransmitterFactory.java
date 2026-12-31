package io.quarkiverse.ssf.receiver.runtime;

import java.io.IOException;
import java.net.URI;
import java.security.GeneralSecurityException;
import java.security.PrivateKey;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.stream.Stream;

import org.easyssf.core.SsfDeliveryMethod;
import org.easyssf.core.http.SsfHttpClient;
import org.easyssf.core.stream.SsfStreamConfiguration;
import org.easyssf.core.stream.SsfStreamRequest;
import org.easyssf.core.support.SsfUris;
import org.easyssf.receiver.metrics.SsfReceiverMetrics;
import org.easyssf.receiver.poll.SsfPollAckStore;
import org.easyssf.receiver.poll.SsfPoller;
import org.easyssf.receiver.set.NimbusSsfSetVerifier;
import org.easyssf.receiver.set.SsfSetMaxAgePolicy;
import org.easyssf.receiver.set.SsfSetPolicies;
import org.easyssf.receiver.set.SsfSetProcessor;
import org.easyssf.receiver.set.SsfSetVerificationException;
import org.easyssf.receiver.stream.SsfReceiverStream;
import org.easyssf.receiver.stream.SsfStreamClient;
import org.easyssf.receiver.stream.SsfStreamRegistrar;
import org.easyssf.receiver.stream.SsfStreamVerification;
import org.easyssf.receiver.transmitter.ClientCredentialsSsfTransmitterTokenProvider;
import org.easyssf.receiver.transmitter.FileSsfClientAssertionProvider;
import org.easyssf.receiver.transmitter.SsfClientAssertionProvider;
import org.easyssf.receiver.transmitter.SsfTransmitter;
import org.easyssf.receiver.transmitter.SsfTransmitterMetadataResolver;
import org.easyssf.receiver.transmitter.SsfTransmitterTokenProvider;
import org.easyssf.receiver.transmitter.SsfTransmitterUnavailableException;
import org.easyssf.receiver.transmitter.SsfTransmitterUriPolicy;
import org.jboss.logging.Logger;

import io.quarkiverse.ssf.receiver.runtime.auth.NoopTransmitterTokenProvider;
import io.quarkiverse.ssf.receiver.runtime.auth.OidcTransmitterTokenProviders;
import io.quarkiverse.ssf.receiver.runtime.auth.PemPrivateKeys;
import io.quarkiverse.ssf.receiver.runtime.auth.StaticTransmitterTokenProvider;
import io.quarkus.runtime.configuration.ConfigurationException;

/**
 * Builds the parts of a transmitter from its {@link SsfTransmitterConfig}: the easyssf
 * metadata resolver, SET verifier, token provider, stream client, stream registrar and
 * poller. Configuration errors surface as {@link ConfigurationException} naming the
 * property.
 */
public final class SsfTransmitterFactory {

    private static final Logger LOG = Logger.getLogger(SsfTransmitterFactory.class);

    private static final String PREFIX = "quarkus.openid-ssf.receiver.";

    private SsfTransmitterFactory() {
    }

    /** The prefix of the properties of the transmitter, for messages. */
    public static String prefix(String name) {
        return SsfTransmitter.DEFAULT_NAME.equals(name) ? PREFIX : PREFIX + name + ".";
    }

    public static String issuer(String name, SsfTransmitterConfig config) {
        return config.transmitterIssuer().filter(issuer -> !issuer.isBlank())
                .orElseThrow(() -> new ConfigurationException(
                        prefix(name) + "transmitter-issuer: the issuer of the SSF transmitter must be configured"));
    }

    public static SsfTransmitterUriPolicy uriPolicy(SsfTransmitterConfig config) {
        return config.allowInsecureHttp() ? SsfTransmitterUriPolicy.INSECURE : SsfTransmitterUriPolicy.DEFAULT;
    }

    public static SsfTransmitterMetadataResolver metadataResolver(String name, SsfTransmitterConfig config,
            SsfHttpClient httpClient) {
        String issuer = issuer(name, config);
        SsfTransmitterMetadataResolver resolver;
        try {
            resolver = new SsfTransmitterMetadataResolver(issuer, config.transmitterMetadataUrl().orElse(null),
                    httpClient, uriPolicy(config));
        } catch (IllegalArgumentException e) {
            throw new ConfigurationException(prefix(name) + "transmitter-issuer: " + e.getMessage(), e);
        }
        LOG.infof("SSF transmitter %s: metadata is resolved from %s", describe(name, issuer),
                resolver.getMetadataUris().stream().map(SsfUris::forMessage).toList());
        if (config.allowInsecureHttp()) {
            // without a query, which may hold a secret and has no place in a log
            List<String> insecure = Stream
                    .concat(Stream.of(URI.create(issuer), config.transmitterJwksUrl().orElse(null)),
                            resolver.getMetadataUris().stream())
                    .filter(uri -> uri != null && SsfTransmitterUriPolicy.isInsecure(uri)
                            && !SsfTransmitterUriPolicy.isLoopback(uri))
                    .map(SsfUris::forMessage)
                    .toList();
            LOG.warnf("%sallow-insecure-http is on, the SSF transmitter %s is used without TLS. For development only%s",
                    prefix(name), describe(name, issuer), insecure.isEmpty() ? "." : ": " + insecure);
        }
        return resolver;
    }

    /**
     * The verifier of the transmitter. The audience it requires is the configured
     * {@code expected-audience}; without one, the audience of the stream once it is
     * registered or looked up, and SETs are left unverified
     * ({@link SsfTransmitterUnavailableException}: pushed SETs are answered with 503,
     * polled ones left unacknowledged, so the transmitter delivers them again) until it
     * is; without a stream, any audience, which only
     * {@code set-validation.allow-any-audience} allows.
     *
     * @throws ConfigurationException if the audience of the SETs cannot be known, or an
     *         algorithm or the JWK Set URL is not acceptable
     */
    public static NimbusSsfSetVerifier verifier(String name, SsfTransmitterConfig config, SsfHttpClient httpClient,
            SsfTransmitterMetadataResolver metadataResolver, SsfReceiverStream receiverStream) {
        SsfTransmitterConfig.SetValidation validation = config.setValidation();
        NimbusSsfSetVerifier verifier = new NimbusSsfSetVerifier(issuer(name, config),
                jwkSetUri(name, config, metadataResolver), httpClient);
        if (config.expectedAudience().filter(aud -> !aud.isBlank()).isPresent()) {
            verifier.setExpectedAudience(config.expectedAudience().get());
        } else if (registersStream(config)) {
            verifier.setExpectedAudiences(streamAudience(name, config, receiverStream));
        } else if (validation.allowAnyAudience()) {
            LOG.warnf("%sset-validation.allow-any-audience is on and %sexpected-audience is not set, SETs that the "
                    + "SSF transmitter %s issued for other receivers are accepted as well", prefix(name), prefix(name),
                    describe(name, issuer(name, config)));
        } else {
            throw new ConfigurationException(prefix(name) + "expected-audience: the audience of the SETs must be "
                    + "known. Set " + prefix(name) + "expected-audience, or let the receiver look the stream up ("
                    + prefix(name) + "stream-management=RECEIVER or " + prefix(name) + "stream-id), or set "
                    + prefix(name) + "set-validation.allow-any-audience=true to accept SETs the transmitter issued "
                    + "for other receivers as well");
        }
        try {
            verifier.setAcceptedAlgorithms(validation.acceptedAlgorithms());
        } catch (IllegalArgumentException e) {
            throw new ConfigurationException(
                    prefix(name) + "set-validation.accepted-algorithms: " + e.getMessage(), e);
        }
        verifier.setMinRsaKeySize(validation.minRsaKeySize());
        verifier.setRequireTypeHeader(validation.requireTypeHeader());
        verifier.setSubjectCompatibilityMode(validation.subjectCompatibility());
        verifier.setClockSkew(validation.clockSkew());
        configuredMaxAge(name, validation).ifPresent(verifier::addPolicy);
        return verifier;
    }

    /**
     * How old the SETs of the transmitter may be, as the configuration says it:
     * {@code set-validation.max-age} for all, and {@code set-validation.event-max-age} by
     * event type, family or namespace. The verifier {@link #verifier} makes has this
     * policy; the producer of the transmitters gives it to the verifier a transmitter has in
     * the end with {@link SsfSetPolicies#apply}, which adds it where it is not there yet:
     * two policies of the same configuration are equal.
     *
     * @return the policy, empty if the configuration says nothing of the age
     * @throws ConfigurationException if an age is not positive or an event is not known
     */
    public static Optional<SsfSetMaxAgePolicy> configuredMaxAge(String name,
            SsfTransmitterConfig.SetValidation validation) {
        SsfSetMaxAgePolicy policy = maxAgePolicy(name, validation);
        return policy.isEmpty() ? Optional.empty() : Optional.of(policy);
    }

    private static SsfSetMaxAgePolicy maxAgePolicy(String name, SsfTransmitterConfig.SetValidation validation) {
        SsfSetMaxAgePolicy.Builder policy = SsfSetMaxAgePolicy.builder();
        try {
            validation.maxAge().ifPresent(policy::maxAge);
        } catch (IllegalArgumentException e) {
            throw new ConfigurationException(prefix(name) + "set-validation.max-age: " + e.getMessage(), e);
        }
        validation.eventMaxAge().forEach((event, maxAge) -> {
            try {
                policy.maxAgeOf(event, maxAge);
            } catch (IllegalArgumentException e) {
                throw new ConfigurationException(
                        prefix(name) + "set-validation.event-max-age.\"" + event + "\": " + e.getMessage(), e);
            }
        });
        return policy.build();
    }

    /**
     * Chooses how the transmitter is called: a static token, then OAuth2 client
     * credentials (with a secret, a signed or provided JWT or the client certificate, by
     * {@code oauth2.client-auth-method}), then {@code quarkus-oidc-client} if present,
     * else without a token.
     *
     * @param oidcProviders creates OIDC client backed providers, {@code null} without
     *        {@code quarkus-oidc-client}
     * @param clientAssertionProvider provides the JWT for
     *        {@code oauth2.client-auth-method=client-assertion} when no
     *        {@code oauth2.client-assertion.file} is configured; {@code null} if there is
     *        none
     */
    public static SsfTransmitterTokenProvider tokenProvider(String name, SsfTransmitterConfig config,
            SsfHttpClient httpClient, OidcTransmitterTokenProviders oidcProviders,
            SsfClientAssertionProvider clientAssertionProvider) {
        SsfTransmitterTokenProvider provider = chooseTokenProvider(name, config, httpClient, oidcProviders,
                clientAssertionProvider);
        LOG.infof("SSF transmitter %s: calls are authenticated with %s", describe(name, issuer(name, config)),
                provider);
        return provider;
    }

    private static SsfTransmitterTokenProvider chooseTokenProvider(String name, SsfTransmitterConfig config,
            SsfHttpClient httpClient, OidcTransmitterTokenProviders oidcProviders,
            SsfClientAssertionProvider clientAssertionProvider) {
        if (config.transmitterAccessToken().filter(token -> !token.isBlank()).isPresent()) {
            return new StaticTransmitterTokenProvider(config.transmitterAccessToken().get());
        }
        SsfTransmitterConfig.Oauth2 oauth2 = config.oauth2();
        if (oauth2.tokenEndpoint().isPresent()) {
            return clientCredentialsTokenProvider(name, config, httpClient, clientAssertionProvider);
        }
        if (oidcProviders != null) {
            return oidcProviders.create(name, config.oidc());
        }
        return NoopTransmitterTokenProvider.INSTANCE;
    }

    private static ClientCredentialsSsfTransmitterTokenProvider clientCredentialsTokenProvider(String name,
            SsfTransmitterConfig config, SsfHttpClient httpClient, SsfClientAssertionProvider clientAssertionProvider) {
        SsfTransmitterConfig.Oauth2 oauth2 = config.oauth2();
        URI tokenEndpoint = oauth2.tokenEndpoint().get();
        try {
            // the client secret or assertion goes there, RFC 6749, section 3.2: the token
            // endpoint is held to the policy of the endpoints the access token goes to
            uriPolicy(config).checkEndpoint(tokenEndpoint, "The token endpoint");
        } catch (IllegalArgumentException e) {
            // easyssf names no URL in what it refuses; this one is of the configuration
            throw new ConfigurationException(prefix(name) + "oauth2.token-endpoint=" + SsfUris.forMessage(tokenEndpoint)
                    + ": " + e.getMessage(), e);
        }
        SsfTransmitterConfig.ClientAuthMethod method = oauth2.clientAuthMethod();
        String clientId = oauth2.clientId().filter(s -> !s.isBlank()).orElse(null);
        String clientSecret = oauth2.clientSecret().filter(s -> !s.isBlank()).orElse(null);
        // RFC 8705, section 2: the certificate of the HTTP client authenticates; RFC 7523,
        // section 2.2: a JWT does, which may tell the client as well. No secret in either case.
        boolean assertion = method == SsfTransmitterConfig.ClientAuthMethod.CLIENT_ASSERTION;
        boolean secret = method == SsfTransmitterConfig.ClientAuthMethod.BASIC
                || method == SsfTransmitterConfig.ClientAuthMethod.POST;
        if ((!assertion && clientId == null) || (secret && clientSecret == null)) {
            throw new ConfigurationException(prefix(name) + "oauth2.client-id and " + prefix(name)
                    + "oauth2.client-secret are required to obtain access tokens from " + prefix(name)
                    + "oauth2.token-endpoint (no secret with " + prefix(name)
                    + "oauth2.client-auth-method=tls-client-auth, private-key-jwt or client-assertion)");
        }
        ClientCredentialsSsfTransmitterTokenProvider provider = switch (method) {
            case TLS_CLIENT_AUTH -> ClientCredentialsSsfTransmitterTokenProvider.withTlsClientAuthentication(httpClient,
                    tokenEndpoint, clientId);
            case PRIVATE_KEY_JWT -> privateKeyJwtTokenProvider(name, oauth2, httpClient, tokenEndpoint, clientId);
            case CLIENT_ASSERTION -> ClientCredentialsSsfTransmitterTokenProvider.withClientAssertion(httpClient,
                    tokenEndpoint, clientId, clientAssertionProvider(name, oauth2, clientAssertionProvider));
            case BASIC, POST -> new ClientCredentialsSsfTransmitterTokenProvider(httpClient, tokenEndpoint, clientId,
                    clientSecret);
        };
        provider.setScopes(oauth2.scopes().orElse(List.of()));
        provider.setAuthenticateWithRequestBody(method == SsfTransmitterConfig.ClientAuthMethod.POST);
        provider.setExpirySafetyWindow(oauth2.expirySafetyWindow());
        provider.setAdditionalParameters(oauth2.additionalParams());
        return provider;
    }

    private static SsfClientAssertionProvider clientAssertionProvider(String name, SsfTransmitterConfig.Oauth2 oauth2,
            SsfClientAssertionProvider clientAssertionProvider) {
        if (oauth2.clientAssertion().file().isPresent()) {
            // the file may appear later, it is read with every token request
            return new FileSsfClientAssertionProvider(oauth2.clientAssertion().file().get());
        }
        if (clientAssertionProvider == null) {
            throw new ConfigurationException(prefix(name) + "oauth2.client-assertion.file: the file with the client "
                    + "assertion or a SsfClientAssertionProvider bean is required for " + prefix(name)
                    + "oauth2.client-auth-method=client-assertion");
        }
        return clientAssertionProvider;
    }

    private static ClientCredentialsSsfTransmitterTokenProvider privateKeyJwtTokenProvider(String name,
            SsfTransmitterConfig.Oauth2 oauth2, SsfHttpClient httpClient, URI tokenEndpoint, String clientId) {
        SsfTransmitterConfig.PrivateKeyJwt jwt = oauth2.privateKeyJwt();
        String property = prefix(name) + "oauth2.private-key-jwt.";
        String location = jwt.privateKey().filter(s -> !s.isBlank())
                .orElseThrow(() -> new ConfigurationException(property + "private-key: the private key to sign the "
                        + "client assertion with is required for " + prefix(name)
                        + "oauth2.client-auth-method=private-key-jwt"));
        ClientCredentialsSsfTransmitterTokenProvider provider;
        try {
            PrivateKey privateKey = PemPrivateKeys.read(location, jwt.privateKeyPassword().orElse(null));
            provider = ClientCredentialsSsfTransmitterTokenProvider.withPrivateKeyJwt(httpClient, tokenEndpoint,
                    clientId, privateKey, jwt.keyId().orElse(null));
        } catch (IOException | GeneralSecurityException | RuntimeException e) {
            // never the value: it may be the key itself
            throw new ConfigurationException(property + "private-key: the private key could not be read: "
                    + e.getClass().getSimpleName() + ": " + e.getMessage());
        }
        if (jwt.algorithm().filter(s -> !s.isBlank()).isPresent()) {
            try {
                provider.setClientAssertionAlgorithm(jwt.algorithm().get());
            } catch (IllegalArgumentException e) {
                throw new ConfigurationException(property + "algorithm: " + e.getMessage(), e);
            }
        }
        provider.setClientAssertionAudience(jwt.audience().orElse(null));
        return provider;
    }

    public static SsfStreamClient streamClient(SsfHttpClient httpClient, SsfTransmitterTokenProvider tokenProvider,
            SsfTransmitterMetadataResolver metadataResolver) {
        return new SsfStreamClient(httpClient, tokenProvider, metadataResolver);
    }

    public static SsfStreamVerification streamVerification(SsfReceiverStream receiverStream) {
        SsfStreamVerification verification = new SsfStreamVerification();
        verification.setStreamId(receiverStream::getStreamId);
        return verification;
    }

    /** @return the registrar, {@code null} if the stream is neither looked up nor managed */
    public static SsfStreamRegistrar streamRegistrar(String name, SsfTransmitterConfig config,
            SsfStreamClient streamClient, SsfReceiverStream receiverStream) {
        if (!registersStream(config)) {
            return null;
        }
        if (config.streamManagement() != SsfTransmitterConfig.StreamManagement.RECEIVER) {
            return SsfStreamRegistrar.forExistingStream(streamClient, receiverStream, config.streamId().get());
        }
        if (config.streamId().filter(id -> !id.isBlank()).isPresent()) {
            // the operator pinned the stream, there is nothing to create or update
            return SsfStreamRegistrar.forExistingStream(streamClient, receiverStream, config.streamId().get());
        }
        SsfStreamRegistrar registrar = SsfStreamRegistrar.forManagedStream(streamClient, receiverStream,
                desiredStream(name, config));
        registrar.setDeleteOnShutdown(config.receiverManaged().deleteOnShutdown());
        return registrar;
    }

    /**
     * The poller of a transmitter with POLL delivery, configured from {@code poll.*}:
     * interval, initial delay, batch size, rate limit handling, long polling, the
     * acknowledgement store and a virtual thread named {@code ssf-poller-<name>} for
     * {@link SsfPoller#start()}.
     *
     * @param ackStore where the acknowledgements wait for the next request, {@code null}
     *        for the in-memory store of the poller
     * @return the poller, {@code null} with PUSH delivery
     */
    public static SsfPoller poller(String name, SsfTransmitterConfig config, SsfHttpClient httpClient,
            SsfTransmitterTokenProvider tokenProvider, SsfSetProcessor processor, SsfReceiverStream receiverStream,
            SsfReceiverMetrics metrics, SsfPollAckStore ackStore) {
        if (config.deliveryMethod() != SsfTransmitterConfig.DeliveryMethod.POLL) {
            return null;
        }
        SsfTransmitterConfig.Poll poll = config.poll();
        SsfPoller poller = new SsfPoller(httpClient, tokenProvider, pollEndpoint(name, config, receiverStream),
                processor);
        poller.setUriPolicy(uriPolicy(config));
        poller.setTransmitter(issuer(name, config));
        poller.setMetrics((metrics != null) ? metrics : SsfReceiverMetrics.NOOP);
        if (ackStore != null) {
            poller.setAckStore(ackStore);
        }
        poller.setInterval(poll.interval());
        poller.setInitialDelay(poll.startDelay());
        poller.setMaxEvents(poll.maxEvents());
        poller.setAllowEmptyResponse(poll.allowEmptyResponse());
        poller.setRateLimitFallback(poll.rateLimit().fallbackBackoff().orElse(null));
        poller.setMaxPause(poll.rateLimit().maxBackoff());
        if (poll.longPolling()) {
            poller.setLongPolling(poll.longPollingHold());
        }
        poller.setThreadFactory(Thread.ofVirtual().name("ssf-poller-" + name).factory());
        return poller;
    }

    /**
     * A builder with every part of the transmitter built from its configuration.
     *
     * @param ackStore where the acknowledgements of the poller wait, {@code null} for the
     *        in-memory store of the poller
     * @param clientAssertionProvider provides the JWT for
     *        {@code oauth2.client-auth-method=client-assertion} without
     *        {@code oauth2.client-assertion.file}, {@code null} if there is none
     */
    public static SsfTransmitter.Builder builder(String name, SsfTransmitterConfig config, SsfHttpClient httpClient,
            SsfSetProcessor processor, SsfReceiverMetrics metrics, OidcTransmitterTokenProviders oidcProviders,
            SsfPollAckStore ackStore, SsfClientAssertionProvider clientAssertionProvider) {
        SsfReceiverStream receiverStream = new SsfReceiverStream();
        SsfTransmitterMetadataResolver metadataResolver = metadataResolver(name, config, httpClient);
        SsfTransmitterTokenProvider tokenProvider = tokenProvider(name, config, httpClient, oidcProviders,
                clientAssertionProvider);
        SsfStreamClient streamClient = streamClient(httpClient, tokenProvider, metadataResolver);
        return SsfTransmitter.builder(name, issuer(name, config))
                .metadataResolver(metadataResolver)
                .verifier(verifier(name, config, httpClient, metadataResolver, receiverStream))
                .tokenProvider(tokenProvider)
                .streamClient(streamClient)
                .receiverStream(receiverStream)
                .streamVerification(streamVerification(receiverStream))
                .streamRegistrar(streamRegistrar(name, config, streamClient, receiverStream))
                // the SsfPollScheduler starts and stops the poller with the application, after the
                // registrars, so that poll.auto-start is honoured in one place
                .poller(poller(name, config, httpClient, tokenProvider, processor, receiverStream, metrics, ackStore),
                        false)
                .pushAuthorizationHeader(config.push().expectedAuthHeader().orElse(null))
                .subjectIssuers(config.subjectIssuers().orElse(List.of()));
    }

    /**
     * The audiences of the SETs of a registered or looked-up stream: the transmitter
     * tells them with the stream configuration (SSF 1.0, section 8.1.1, {@code aud}).
     * Until the stream is known a SET cannot be checked, so it is left to the redelivery
     * instead of being accepted blindly; a stream without {@code aud} accepts any
     * audience only with {@code set-validation.allow-any-audience}.
     */
    private static Supplier<List<String>> streamAudience(String name, SsfTransmitterConfig config,
            SsfReceiverStream receiverStream) {
        boolean anyAudience = config.setValidation().allowAnyAudience();
        String transmitter = describe(name, issuer(name, config));
        return () -> {
            if (receiverStream.getConfiguration().isEmpty()) {
                throw new SsfTransmitterUnavailableException("The stream at " + transmitter
                        + " is not registered yet, so the audience of SETs cannot be checked", null);
            }
            List<String> audience = receiverStream.getAudience();
            if (audience.isEmpty() && !anyAudience) {
                throw new SsfSetVerificationException(SsfSetVerificationException.INVALID_AUDIENCE,
                        "The stream at " + transmitter + " has no audience (aud), set " + prefix(name)
                                + "expected-audience or " + prefix(name) + "set-validation.allow-any-audience");
            }
            return audience;
        };
    }

    /** Whether the stream is looked up or managed on startup. */
    public static boolean registersStream(SsfTransmitterConfig config) {
        return config.streamManagement() == SsfTransmitterConfig.StreamManagement.RECEIVER
                || config.streamId().filter(id -> !id.isBlank()).isPresent();
    }

    private static SsfStreamRequest desiredStream(String name, SsfTransmitterConfig config) {
        List<String> eventsRequested = config.eventsRequested().orElse(List.of());
        if (eventsRequested.isEmpty()) {
            throw new ConfigurationException(prefix(name)
                    + "events-requested: a stream managed by the receiver has to request at least one event type");
        }
        String description = config.receiverManaged().description().orElse(null);
        if (config.deliveryMethod() == SsfTransmitterConfig.DeliveryMethod.POLL) {
            return SsfStreamRequest.poll(eventsRequested, description);
        }
        URI deliveryEndpointUrl = config.push().deliveryEndpointUrl()
                .orElseThrow(() -> new ConfigurationException(prefix(name)
                        + "push.delivery-endpoint-url: a stream managed by the receiver needs the URL under which "
                        + "the transmitter reaches the push endpoint of this application"));
        if (deliveryEndpointUrl.getRawUserInfo() != null) {
            // easyssf refuses it without the property, and the value is not shown: it holds a password
            throw new ConfigurationException(prefix(name) + "push.delivery-endpoint-url: must not have user "
                    + "information; a push is authorized with " + prefix(name) + "push.expected-auth-header");
        }
        return SsfStreamRequest.push(deliveryEndpointUrl,
                config.push().expectedAuthHeader().filter(header -> !header.isBlank()).orElse(null),
                eventsRequested, description);
    }

    private static Supplier<URI> pollEndpoint(String name, SsfTransmitterConfig config,
            SsfReceiverStream receiverStream) {
        URI configured = config.poll().endpointUrl().orElse(null);
        if (configured != null) {
            try {
                uriPolicy(config).checkEndpoint(configured, "The poll endpoint");
            } catch (IllegalArgumentException e) {
                throw new ConfigurationException(prefix(name) + "poll.endpoint-url=" + SsfUris.forMessage(configured)
                        + ": " + e.getMessage(), e);
            }
            return () -> configured;
        }
        if (!registersStream(config)) {
            throw new ConfigurationException(prefix(name) + "poll.endpoint-url: POLL delivery needs the poll "
                    + "endpoint of the stream; set " + prefix(name) + "poll.endpoint-url, " + prefix(name)
                    + "stream-id or " + prefix(name) + "stream-management=RECEIVER");
        }
        return () -> receiverStream.getConfiguration()
                .filter(stream -> SsfDeliveryMethod.POLL.uri().equals(stream.deliveryMethod()))
                .map(SsfStreamConfiguration::deliveryEndpointUrl)
                .orElse(null);
    }

    private static Supplier<String> jwkSetUri(String name, SsfTransmitterConfig config,
            SsfTransmitterMetadataResolver metadataResolver) {
        URI configured = config.transmitterJwksUrl().orElse(null);
        if (configured != null) {
            try {
                uriPolicy(config).checkEndpoint(configured, "The JWK Set URL");
            } catch (IllegalArgumentException e) {
                throw new ConfigurationException(prefix(name) + "transmitter-jwks-url="
                        + SsfUris.forMessage(configured) + ": " + e.getMessage(), e);
            }
            return configured::toString;
        }
        return () -> {
            URI discovered = metadataResolver.resolve().jwksUri();
            if (discovered == null) {
                throw new IllegalStateException("The SSF transmitter metadata has no jwks_uri, configure "
                        + prefix(name) + "transmitter-jwks-url");
            }
            return discovered.toString();
        };
    }

    static String describe(String name, String issuer) {
        String shown = SsfUris.forMessage(issuer);
        return SsfTransmitter.DEFAULT_NAME.equals(name) ? shown : "'" + name + "' (" + shown + ")";
    }
}
