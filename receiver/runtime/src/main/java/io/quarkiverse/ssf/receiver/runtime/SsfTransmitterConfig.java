package io.quarkiverse.ssf.receiver.runtime;

import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.easyssf.core.event.SubjectCompatibilityMode;

import io.quarkus.runtime.annotations.ConfigDocMapKey;
import io.quarkus.runtime.annotations.ConfigGroup;
import io.smallrye.config.WithDefault;

/**
 * The settings of one SSF transmitter. {@link SsfReceiverConfig} binds them at
 * {@code quarkus.openid-ssf.receiver.*} for the {@code default} transmitter and at
 * {@code quarkus.openid-ssf.receiver.<name>.*} for every other one.
 */
@ConfigGroup
public interface SsfTransmitterConfig {

    /**
     * The default of {@code set-validation.accepted-algorithms}: the value of
     * {@code NimbusSsfSetVerifier.DEFAULT_ACCEPTED_ALGORITHMS}, as a constant for the
     * annotation.
     */
    String DEFAULT_ACCEPTED_ALGORITHMS = "RS256,RS384,RS512,PS256,PS384,PS512,ES384,ES512";

    /**
     * Issuer of the SSF transmitter, for example a Keycloak realm URL. Every inbound SET
     * must carry this value as its {@code iss} claim. It must use {@code https}, or
     * {@code http} on a loopback address, see {@link #allowInsecureHttp()}.
     */
    Optional<String> transmitterIssuer();

    /**
     * Location of the transmitter's SSF configuration metadata.
     *
     * <p>
     * If unset, the URL is derived from {@link #transmitterIssuer()} per SSF 1.0
     * section 7.2: {@code /.well-known/ssf-configuration} is inserted between the host
     * and the path of the issuer, so {@code https://tr.example.com/realms/r1} is looked
     * up at {@code https://tr.example.com/.well-known/ssf-configuration/realms/r1}. As
     * transmitters that grew out of OpenID providers tend to append it instead
     * ({@code https://tr.example.com/realms/r1/.well-known/ssf-configuration}), that
     * location is tried as a fallback.
     */
    Optional<URI> transmitterMetadataUrl();

    /**
     * Location of the JWK Set used to verify SET signatures. Discovered from the
     * transmitter metadata ({@code jwks_uri}) when not set.
     */
    Optional<URI> transmitterJwksUrl();

    /**
     * Whether the transmitter issuer, the endpoints it publishes and the poll endpoint
     * may use plain {@code http} on hosts other than loopback addresses. For test setups only, SSF
     * requires {@code https}: the metadata of the transmitter decides where keys come
     * from, and without TLS anyone on the path can change it.
     */
    @WithDefault("false")
    boolean allowInsecureHttp();

    /**
     * Audience this receiver is known as at the transmitter. When set, every inbound SET
     * must contain it in its {@code aud} claim. When not set, the audience of the stream
     * the receiver registers or looks up on startup ({@code stream-management=RECEIVER},
     * {@code stream-id}) is required instead, once the stream is known; until then a
     * pushed SET is answered with {@code 503} and a polled one left unacknowledged, so
     * that the transmitter delivers it again. One of the two, or
     * {@code set-validation.allow-any-audience}, is required: a receiver that cannot know
     * the audience of its SETs does not start, as it would accept SETs the transmitter
     * issued for other receivers.
     */
    Optional<String> expectedAudience();

    /**
     * Issuers the transmitter is responsible for besides its own: its events only take
     * effect on the sessions and access tokens of users of its own issuer, of the
     * {@code iss} of its SETs and of these issuers. To set when the transmitter is not the
     * identity provider that issues the tokens, an SSF service next to it for instance;
     * the handlers of easyssf that end sessions and revoke tokens
     * ({@code SsfSessionTerminationEventHandler}, {@code SsfTokenRevocationEventHandler})
     * ignore its events otherwise. A handler of the application reads them with
     * {@code SsfEventContext.subjectIssuers()}.
     */
    Optional<List<String>> subjectIssuers();

    /**
     * Who manages the stream. {@code RECEIVER} (the default): the extension looks the
     * stream of this receiver up on startup and creates or updates it if necessary.
     * {@code TRANSMITTER}: the stream is created at the transmitter and its identifier
     * is pinned with {@link #streamId()}; without a stream id the receiver does not call
     * the stream management API on startup at all.
     */
    @WithDefault("RECEIVER")
    StreamManagement streamManagement();

    /**
     * Identifier of a stream that was created at the transmitter. When set, the stream
     * is looked up on startup to learn its audience and poll endpoint.
     */
    Optional<String> streamId();

    /**
     * How SETs are delivered. {@code PUSH} (the default, RFC 8935): the transmitter
     * posts each SET to the push endpoint of this application. {@code POLL} (RFC 8936):
     * the extension fetches SETs from the poll endpoint of the transmitter, see
     * {@link #poll()}.
     */
    @WithDefault("PUSH")
    DeliveryMethod deliveryMethod();

    /**
     * Event types this receiver wants to subscribe to, as a full URI or an alias (the
     * built-in aliases of the SSF, CAEP, RISC and SCIM event types,
     * {@code CaepSessionRevoked}, {@code RiscAccountDisabled}, {@code ScimProvCreateFull},
     * ... or one of {@code event-aliases}). Required for a stream managed by the
     * receiver, where it becomes {@code events_requested}; informational for a
     * transmitter-managed one.
     */
    Optional<List<String>> eventsRequested();

    /**
     * Static bearer access token to send on calls to the transmitter, for transmitters
     * such as <a href="https://ssf.caep.dev">caep.dev</a> that hand out long-lived
     * tokens out-of-band. Takes precedence over {@link #oauth2()} and the OIDC client.
     */
    Optional<String> transmitterAccessToken();

    /** PUSH delivery (RFC 8935) from this transmitter. */
    Push push();

    /** POLL delivery (RFC 8936) from this transmitter. */
    Poll poll();

    /** A stream managed by the receiver ({@code stream-management=RECEIVER}). */
    ReceiverManaged receiverManaged();

    /** Validation of inbound SETs. */
    SetValidation setValidation();

    /**
     * OAuth2 client credentials to authenticate with at the stream management and poll
     * endpoints of the transmitter, without {@code quarkus-oidc-client}. Active when
     * {@code oauth2.token-endpoint} is set.
     */
    Oauth2 oauth2();

    /**
     * The {@code quarkus-oidc-client} backed token provider, used when neither
     * {@link #transmitterAccessToken()} nor {@code oauth2.token-endpoint} is set and
     * {@code quarkus-oidc-client} is on the classpath. The client itself is configured
     * with {@code quarkus.oidc-client.*}.
     */
    Oidc oidc();

    interface Push {
        /**
         * Exact value the transmitter must send in the {@code Authorization} header, for
         * example {@code Bearer s3cr3t}. No header check is performed when not set.
         */
        Optional<String> expectedAuthHeader();

        /**
         * URL under which the transmitter reaches the push endpoint of this application,
         * advertised as {@code delivery.endpoint_url} of a stream managed by the
         * receiver. Required with {@code stream-management=RECEIVER} and PUSH delivery.
         * With {@code push.endpoints=per-transmitter} it is the URL of the endpoint of
         * this transmitter, which ends with its name.
         */
        Optional<URI> deliveryEndpointUrl();
    }

    interface Poll {
        /**
         * Poll endpoint of the transmitter. Taken from the configuration of the stream
         * when not set, which needs the stream to be looked up or managed on startup.
         * Either way it must use {@code https} ({@code http} on loopback addresses only,
         * or with {@code allow-insecure-http}), as the access token is sent to it.
         */
        Optional<URI> endpointUrl();

        /**
         * Whether the transmitter is polled by the extension, on a virtual thread of its
         * own per transmitter: every {@code interval}, or with one request outstanding
         * when {@code long-polling} is on. Set to {@code false} to drive polling from
         * application code with {@code SsfPollScheduler.pollNow()}.
         */
        @WithDefault("true")
        boolean autoStart();

        /** Time to wait before the first poll after startup. */
        @WithDefault("0s")
        Duration startDelay();

        /**
         * Time between two polls. With {@code long-polling}, the pause after a failed
         * request, or after a transmitter that does not hold requests answered an empty
         * one at once. The first poll follows the registration of the stream at once.
         */
        @WithDefault("30s")
        Duration interval();

        /**
         * Long polling (RFC 8936, section 2.5): the poller keeps one request outstanding
         * that the transmitter holds until SETs are available or
         * {@code long-polling-hold} elapses, instead of asking every {@code interval}
         * whether there is something. A SET is then fetched as soon as the transmitter
         * has it. The transmitter has to support long polling; one that answers at once
         * is polled every {@code interval} as with {@code false}.
         */
        @WithDefault("false")
        boolean longPolling();

        /**
         * How long the transmitter holds a long poll request, part of the agreement with
         * it (RFC 8936, section 2.2). The request waits that long plus a margin for the
         * response, {@code http.read-timeout} does not apply to it.
         */
        @WithDefault("30s")
        Duration longPollingHold();

        /** Maximum number of SETs to fetch with one request ({@code maxEvents}, RFC 8936). */
        @WithDefault("100")
        int maxEvents();

        /**
         * Whether a poll response with an empty body or without the {@code sets} member
         * counts as a response without SETs. RFC 8936 requires an empty {@code sets}
         * object, so such an answer fails the poll by default, like a failed request. For
         * a transmitter that does not follow the RFC there; the first such answer is
         * logged with a warning. A {@code sets} that is not a JSON object fails the poll
         * in any case.
         */
        @WithDefault("false")
        boolean allowEmptyResponse();

        /**
         * How the poller reacts when the transmitter rate-limits the poll endpoint
         * ({@code 429 Too Many Requests}, or {@code 503 Service Unavailable} with a
         * {@code Retry-After} header).
         */
        RateLimit rateLimit();
    }

    interface RateLimit {
        /**
         * Pause after a {@code 429} without a {@code Retry-After} header. Not set: poll
         * again at the regular interval.
         */
        Optional<Duration> fallbackBackoff();

        /**
         * Longest pause a {@code Retry-After} header or {@code fallback-backoff} can
         * cause. Protects the receiver from a transmitter that asks it to stay away for
         * hours.
         */
        @WithDefault("5m")
        Duration maxBackoff();
    }

    interface ReceiverManaged {
        /**
         * Whether the stream managed by the receiver is deleted at the transmitter when
         * the application stops, so that short-lived receivers (dev mode, tests) do not
         * leave streams behind. {@code false} keeps the stream across restarts. For a
         * single instance only: several instances share the stream, so the first one to
         * stop deletes it for the others, and the next one to start creates a new stream
         * with a new audience.
         */
        @WithDefault("false")
        boolean deleteOnShutdown();

        /** Description of the stream managed by the receiver. */
        Optional<String> description();
    }

    /**
     * The defaults accept the signature algorithms a transmitter may choose since the
     * CAEP Interoperability Profile no longer asks for RS256, with RSA keys of at least
     * 2048 bits.
     */
    interface SetValidation {
        /**
         * JWS algorithms accepted for SET signatures. Only asymmetric signature
         * algorithms are allowed. A SET signed with another algorithm is rejected. The
         * default is the one of easyssf
         * ({@code NimbusSsfSetVerifier.DEFAULT_ACCEPTED_ALGORITHMS}); set {@code RS256}
         * for the behaviour before 0.9.0. Algorithms on 256-bit elliptic curves
         * ({@code ES256}, {@code ES256K}, {@code EdDSA}, {@code Ed25519}) are accepted
         * when listed, with a warning, as they are being deprecated for JOSE.
         */
        @WithDefault(DEFAULT_ACCEPTED_ALGORITHMS)
        List<String> acceptedAlgorithms();

        /**
         * Minimum RSA key size in bits for SET signing keys. {@code 0} disables the
         * check.
         */
        @WithDefault("2048")
        int minRsaKeySize();

        /** Whether a SET must be explicitly typed with a {@code typ} header of {@code secevent+jwt}. */
        @WithDefault("true")
        boolean requireTypeHeader();

        /**
         * How strictly the subject of a SET is validated: {@code strict-ssf-1-0} requires
         * the top-level {@code sub_id} claim of SSF 1.0, {@code legacy} accepts SETs of
         * transmitters following earlier drafts, which put the subject into the event
         * payload.
         */
        @WithDefault("STRICT_SSF_1_0")
        SubjectCompatibilityMode subjectCompatibility();

        /** Tolerated clock skew when checking that a SET was not issued in the future. */
        @WithDefault("60s")
        Duration clockSkew();

        /**
         * How long ago a SET may have been issued ({@code iat}); any age if not set. Has
         * to be longer than the transmitter keeps trying to deliver a SET.
         */
        Optional<Duration> maxAge();

        /**
         * How long ago a SET with an event of a type or a family may have been issued, in
         * place of {@code max-age}: by the alias or URI of an event type, by {@code caep},
         * {@code risc}, {@code scim}, {@code ssf} or a name of
         * {@code quarkus.openid-ssf.event-families} for all event types of that
         * family, or by what the URIs of the event types of an application start
         * with, ending in {@code /} or {@code :}. A URI as key is quoted:
         * {@code event-max-age."https://events.example.com/"=5m}.
         */
        Map<String, Duration> eventMaxAge();

        /**
         * Accepts SETs whatever audience they carry when neither {@code expected-audience}
         * is set nor a stream is registered or looked up ({@code stream-management},
         * {@code stream-id}) that tells the audience, with a warning on startup. Off by
         * default: a receiver without a known audience fails to start, because it would
         * accept SETs the transmitter issued for other receivers. Only for a transmitter
         * that sends no {@code aud}.
         */
        @WithDefault("false")
        boolean allowAnyAudience();
    }

    interface Oauth2 {
        /**
         * Token endpoint to obtain access tokens from with the client credentials grant.
         * Setting it activates this provider. It must use {@code https} ({@code http} on
         * loopback addresses only, or with {@code allow-insecure-http}), as the client
         * secret or assertion is sent to it.
         */
        Optional<URI> tokenEndpoint();

        /**
         * Client id of this receiver. Optional with
         * {@code client-auth-method=client-assertion}, for an authorization server that
         * tells the client by the assertion alone.
         */
        Optional<String> clientId();

        /**
         * Client secret of this receiver, for the client authentication methods
         * {@code basic} and {@code post}.
         */
        Optional<String> clientSecret();

        /** Scopes to request, sent space-separated in the {@code scope} parameter. */
        Optional<List<String>> scopes();

        /**
         * How the client authenticates at the token endpoint: {@code basic}
         * ({@code client_secret_basic}, the default), {@code post}
         * ({@code client_secret_post}, credentials in the form body),
         * {@code private-key-jwt} with a JWT signed with the key of
         * {@code private-key-jwt.private-key} ({@code private_key_jwt}),
         * {@code client-assertion} with a JWT of the platform, read from
         * {@code client-assertion.file} or provided by a
         * {@code SsfClientAssertionProvider} bean (RFC 7523, section 2.2), or
         * {@code tls-client-auth} with the client certificate of the TLS configuration
         * {@code quarkus.openid-ssf.receiver.http.tls-configuration-name}
         * ({@code tls_client_auth} and {@code self_signed_tls_client_auth} of RFC 8705).
         */
        @WithDefault("basic")
        ClientAuthMethod clientAuthMethod();

        /** The JWT of the client authentication method {@code private-key-jwt}. */
        PrivateKeyJwt privateKeyJwt();

        /** The JWT of the client authentication method {@code client-assertion}. */
        ClientAssertion clientAssertion();

        /**
         * Form parameters to send with the token request in addition to the grant, for
         * extensions of the token endpoint.
         */
        @ConfigDocMapKey("parameter")
        Map<String, String> additionalParams();

        /**
         * How long before its expiry an access token is renewed; never more than a
         * quarter of the token's lifetime.
         */
        @WithDefault("30s")
        Duration expirySafetyWindow();
    }

    interface PrivateKeyJwt {
        /**
         * Private key of this receiver to sign the JWT with, an RSA or EC key in PEM
         * format (PKCS#8, {@code -----BEGIN PRIVATE KEY-----} or
         * {@code -----BEGIN ENCRYPTED PRIVATE KEY-----}): the path of a file, a resource
         * of the application ({@code classpath:receiver.key}) or the PEM content itself.
         */
        Optional<String> privateKey();

        /** Password of the private key, if it is encrypted. */
        Optional<String> privateKeyPassword();

        /**
         * Key id ({@code kid}) of the JWT, by which the authorization server picks the
         * key from the JWK Set of the client. None is sent when not set.
         */
        Optional<String> keyId();

        /**
         * JWS algorithm of the JWT. When not set: {@code RS256} for an RSA key,
         * {@code ES256}, {@code ES384} or {@code ES512} by the curve of an EC key.
         */
        Optional<String> algorithm();

        /**
         * Audience ({@code aud}) of the JWT, for an authorization server that expects its
         * issuer there. The token endpoint when not set.
         */
        Optional<String> audience();
    }

    interface ClientAssertion {
        /**
         * File that holds the JWT, such as the projected service account token of a
         * Kubernetes pod. It is read with every token request, so a token the platform
         * renews is picked up. Takes precedence over a {@code SsfClientAssertionProvider}
         * bean.
         */
        Optional<Path> file();
    }

    interface Oidc {
        /**
         * Name of the OIDC client ({@code quarkus.oidc-client.<name>.*}) to obtain access
         * tokens from. The default client ({@code quarkus.oidc-client.*}) when not set.
         */
        Optional<String> clientName();

        /** Maximum time to wait for an access token from the OIDC client. */
        @WithDefault("2s")
        Duration tokenTimeout();
    }

    enum StreamManagement {
        TRANSMITTER,
        RECEIVER
    }

    enum DeliveryMethod {
        PUSH,
        POLL
    }

    enum ClientAuthMethod {
        /** {@code client_secret_basic}: the secret with HTTP basic authentication. */
        BASIC,
        /** {@code client_secret_post}: the secret in the request body. */
        POST,
        /** {@code private_key_jwt}: a JWT signed with the private key of the client. */
        PRIVATE_KEY_JWT,
        /** A JWT the client is given instead of one it signs (RFC 7523, section 2.2). */
        CLIENT_ASSERTION,
        /** The client certificate of the TLS handshake (RFC 8705, section 2). */
        TLS_CLIENT_AUTH
    }
}
