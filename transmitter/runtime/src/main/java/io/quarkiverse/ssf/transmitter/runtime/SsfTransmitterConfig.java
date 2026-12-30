package io.quarkiverse.ssf.transmitter.runtime;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;

import org.easyssf.core.SsfDeliveryMethod;
import org.easyssf.core.SsfProfile;
import org.easyssf.core.jdbc.SsfJdbcDatabase;
import org.easyssf.core.stream.SsfStreamState;
import org.easyssf.transmitter.auth.SsfReceiverAccess;
import org.easyssf.transmitter.auth.oauth2.HttpSsfTokenIntrospector;
import org.easyssf.transmitter.jdbc.JdbcSsfTransmitterSchema;
import org.easyssf.transmitter.outbox.SsfOutboxBackoff;
import org.easyssf.transmitter.outbox.SsfOutboxKinds;
import org.easyssf.transmitter.outbox.SsfOutboxSettings;
import org.easyssf.transmitter.settings.SsfTransmitterSettings;

import io.quarkus.runtime.annotations.ConfigDocMapKey;
import io.quarkus.runtime.annotations.ConfigDocSection;
import io.quarkus.runtime.annotations.ConfigPhase;
import io.quarkus.runtime.annotations.ConfigRoot;
import io.quarkus.runtime.configuration.MemorySize;
import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;

/**
 * Configuration of the {@code quarkus-openid-ssf-transmitter} extension, prefixed with
 * {@code quarkus.openid-ssf.transmitter.}. The names follow {@code easyssf.transmitter.*}
 * of the Spring Boot starter of easyssf.
 *
 * <p>
 * The properties configure the one transmitter of the application, the one with the
 * {@link #issuer()}. An application with a transmitter for each of its tenants declares
 * them as {@code SsfTransmitter} beans, built with the shared stores, and leaves the
 * issuer unset.
 */
@ConfigRoot(phase = ConfigPhase.RUN_TIME)
@ConfigMapping(prefix = "quarkus.openid-ssf.transmitter")
public interface SsfTransmitterConfig {

    /**
     * Master kill switch for the SSF transmitter. When {@code false}, no endpoint is
     * served and no transmitter is started.
     */
    @WithDefault("true")
    boolean enabled();

    /**
     * The issuer of the transmitter, an https URL (http on a loopback address): the
     * {@code iss} of its SETs and the URL its endpoints are below. The metadata is served
     * at {@code /.well-known/ssf-configuration} followed by the path of the issuer.
     * Behind a reverse proxy the application has to honour the forwarded headers
     * ({@code quarkus.http.proxy.*}), as a request is matched by the URL the receiver
     * called.
     */
    Optional<String> issuer();

    /**
     * The event types the transmitter delivers, as URIs or aliases. All event types
     * easyssf knows if not set.
     */
    Optional<List<String>> eventsSupported();

    /**
     * The delivery methods the transmitter offers.
     */
    @WithDefault("PUSH,POLL")
    Set<SsfDeliveryMethod> deliveryMethods();

    /**
     * The versions of the protocol the transmitter speaks: {@code SSF_1_0}, and
     * {@code SSE_CAEP} for receivers of the drafts before it.
     */
    @WithDefault("SSF_1_0")
    Set<SsfProfile> profiles();

    /**
     * Whether a new stream gets the events about all subjects ({@code ALL}) or only about
     * the ones its receiver adds ({@code NONE}).
     */
    @WithDefault("ALL")
    DefaultSubjects defaultSubjects();

    /**
     * Whether receivers add subjects to their streams and remove them. With {@code false}
     * the transmitter has no Add Subject and no Remove Subject Endpoint and its metadata
     * names none. With {@code default-subjects=NONE} a stream then gets the events of the
     * subjects the application registers for it itself only.
     */
    @WithDefault("true")
    boolean subjectManagementEnabled();

    /**
     * Whether a {@code uri} subject without a path that a receiver added or removed, such
     * as {@code wimse://trust.example.com}, stands for every {@code uri} subject under it.
     */
    @WithDefault("false")
    boolean matchSubjectsByOrigin();

    /**
     * The {@code authorization_schemes} of the transmitter metadata.
     */
    @WithDefault("urn:ietf:rfc:6750")
    List<String> authorizationSchemes();

    /**
     * How many SETs a poll response holds at most.
     */
    @WithDefault("100")
    int maxPollEvents();

    /**
     * The largest SET the transmitter signs.
     */
    @WithDefault("65535")
    MemorySize maxSetSize();

    /**
     * How often a receiver may ask for a verification event
     * ({@code min_verification_interval}).
     */
    @WithDefault("60S")
    Duration minVerificationInterval();

    /**
     * Whether a verification event is sent on a stream right after it was created.
     */
    @WithDefault("false")
    boolean verifyStreamAfterCreation();

    /**
     * How long the transmitter waits before it sends that verification event.
     */
    @WithDefault("PT1.5S")
    Duration verifyStreamAfterCreationDelay();

    /**
     * Whether a receiver gets a stream that is pushed to and one it polls, with different
     * event types.
     */
    @WithDefault("false")
    boolean streamPerDeliveryMethod();

    /**
     * After how long without a request of its receiver a stream is paused, disabled or
     * deleted ({@code inactivity_timeout}). Never if not set.
     */
    Optional<Duration> inactivityTimeout();

    /**
     * What happens to a stream whose receiver stayed away for the inactivity timeout.
     */
    @WithDefault("PAUSE")
    SsfTransmitterSettings.InactivityAction inactivityAction();

    /**
     * The {@code http} URLs the transmitter pushes to without TLS, as patterns;
     * {@code http://*} for any. For development only.
     */
    Optional<List<String>> insecurePushEndpointUrls();

    /**
     * Whether the transmitter pushes to public addresses only.
     */
    @WithDefault("false")
    boolean publicPushEndpointsOnly();

    /**
     * The receivers of the transmitter, by their names.
     */
    @ConfigDocMapKey("receiver-name")
    @ConfigDocSection
    Map<String, Receiver> receivers();

    /**
     * The access tokens of receivers that are OAuth 2.0 clients.
     */
    Oauth2 oauth2();

    /**
     * The key the SETs are signed with.
     */
    Signing signing();

    /**
     * The HTTP endpoints of the transmitter.
     */
    Endpoints endpoints();

    /**
     * Push delivery.
     */
    Push push();

    /**
     * The database stores.
     */
    Jdbc jdbc();

    /**
     * The outbox the SETs are delivered from.
     */
    Outbox outbox();

    /**
     * Micrometer metrics.
     */
    Metrics metrics();

    enum DefaultSubjects {
        ALL,
        NONE
    }

    interface Receiver {

        /**
         * The bearer token the receiver authenticates with. A receiver without one is an
         * OAuth 2.0 client: of the authorization server at {@code issuer-uri}, or one an
         * {@code SsfReceiverAuthenticatorContribution} of the application knows by its
         * {@code client-id}.
         */
        Optional<String> accessToken();

        /**
         * The OAuth 2.0 client the receiver is. Defaults to the name of the receiver, if
         * it has no access token.
         */
        Optional<String> clientId();

        /**
         * For a receiver that is a client of an authorization server: the issuer of that
         * authorization server, the {@code iss} of the access tokens the receiver calls
         * with. Its keys are read from its metadata unless {@code jwk-set-uri} is set.
         */
        Optional<String> issuerUri();

        /**
         * Where the keys of the authorization server of {@code issuer-uri} are, if they
         * are not to be read from its metadata.
         */
        Optional<String> jwkSetUri();

        /**
         * For a receiver that is a client of the OpenID provider of the application: the
         * tenant of {@code quarkus-oidc} whose provider it is, {@code default} for the
         * default tenant. The access tokens of the receiver, which are JWTs, are then
         * verified by {@code quarkus-oidc} as it verifies the tokens of the users of the
         * application, with the keys, the TLS configuration and the caches of that tenant,
         * and the receiver is the client {@code client-id} of that provider. The issuer of
         * the tokens is {@code quarkus.oidc.token.issuer} of the tenant, or its
         * {@code auth-server-url}; {@code issuer-uri} says it where it is another.
         * {@code jwk-set-uri} and {@code introspection} are the tenant's and not set
         * here. Needs {@code quarkus-oidc}; a tenant other than the default one needs an
         * {@code SsfOidcTenant} bean of the application.
         */
        Optional<String> oidcTenant();

        /**
         * For a client of an authorization server that is asked about every access token
         * (RFC 7662), which allows opaque tokens and refuses revoked ones. It holds for
         * all receivers of that {@code issuer-uri}.
         */
        Introspection introspection();

        /**
         * What the receiver may do: {@code READ} its streams and poll them, or
         * {@code MANAGE} them.
         */
        @WithDefault("MANAGE")
        SsfReceiverAccess access();

        /**
         * The {@code aud} of the SETs for the receiver.
         */
        Optional<List<String>> audience();

        /**
         * The event types the receiver may get, all the transmitter supports if not set.
         */
        Optional<List<String>> events();

        /**
         * The delivery methods the receiver may use, all the transmitter offers if not
         * set.
         */
        Optional<Set<SsfDeliveryMethod>> deliveryMethods();

        /**
         * The URLs the receiver may be pushed to, as patterns.
         */
        Optional<List<String>> pushEndpointUrls();

        /**
         * The version of the protocol the receiver speaks.
         */
        @WithDefault("SSF_1_0")
        SsfProfile profile();

        /**
         * How often this receiver may ask for a verification event.
         */
        Optional<Duration> minVerificationInterval();

        /**
         * The inactivity timeout of the streams of this receiver.
         */
        Optional<Duration> inactivityTimeout();

        /**
         * The status a stream of this receiver is created with.
         */
        Optional<SsfStreamState> defaultStreamStatus();

        /**
         * Whether a verification event is sent on a stream of this receiver right after
         * it was created.
         */
        Optional<Boolean> verifyStreamAfterCreation();

        /**
         * Whether verification events are delivered on a stream that is paused or
         * disabled.
         */
        Optional<Boolean> verificationRegardlessOfStatus();

        /**
         * Whether the trace context is sent with the pushes to this receiver.
         */
        Optional<Boolean> tracePropagation();
    }

    interface Introspection {

        /**
         * The introspection endpoint of the authorization server. With it the access
         * tokens of that authorization server are not verified as JWTs but asked about.
         */
        Optional<String> uri();

        /**
         * The client the transmitter is at that authorization server, to call the
         * introspection endpoint.
         */
        Optional<String> clientId();

        /**
         * The secret of that client.
         */
        Optional<String> clientSecret();

        /**
         * How the transmitter authenticates at the introspection endpoint.
         */
        @WithDefault("CLIENT_SECRET_BASIC")
        HttpSsfTokenIntrospector.ClientAuthentication clientAuthenticationMethod();

        /**
         * Who the assertion of {@code CLIENT_SECRET_JWT} is for, its {@code aud}. Defaults
         * to the issuer of the authorization server.
         */
        Optional<String> clientAssertionAudience();
    }

    /**
     * What an access token has to be like that a receiver calls the transmitter with.
     */
    interface Oauth2 {

        /**
         * The scope of an access token that allows everything: also to create, change and
         * delete streams and to ask for verification.
         */
        @WithDefault("ssf.manage")
        String manageScope();

        /**
         * The scope of an access token that allows to read the configuration and the
         * status of streams, and to poll them.
         */
        @WithDefault("ssf.read")
        String readScope();

        /**
         * Whether only a token of the client itself is accepted, issued with the client
         * credentials grant, and not one a user got for the client.
         */
        @WithDefault("true")
        boolean clientCredentialsOnly();

        /**
         * What the {@code aud} of an access token has to name one of. Defaults to the
         * issuer of the transmitter.
         */
        Optional<List<String>> audiences();

        /**
         * The claims the client of an access token is read from, the first that is there.
         */
        @WithDefault("client_id,azp")
        List<String> clientIdClaims();

        /**
         * How an access token shows that the client got it for itself: the value one of
         * these claims has to have, by the name of the claim, with {@code {client_id}}
         * for the client and {@code {client_id:lowercase}} for it in lower case. Defaults
         * to {@code sub} being the client.
         */
        @ConfigDocMapKey("claim")
        Map<String, String> clientTokenClaims();

        /**
         * Patterns of the {@code http} URLs of authorization servers the transmitter calls
         * without TLS, for their metadata, their keys ({@code jwk-set-uri}) and their
         * introspection endpoint: {@code http://keycloak:8080/*}, or {@code http://*} for
         * any. Without them it calls https only, and http on this machine. For
         * development, not for production: with the keys of an authorization server
         * whoever is on the way can change every access token.
         */
        Optional<List<String>> insecureUrls();

        /**
         * How long the answer of an introspection endpoint for an active token is kept; 0
         * for asking with every request. A token that was revoked is accepted for that
         * long at most.
         */
        @WithDefault("0S")
        Duration introspectionCacheDuration();
    }

    interface Signing {

        /**
         * A private JWK the SETs are signed with: a classpath resource or a file. A key
         * is generated for every start if neither this nor {@code jwk-set-location} is
         * set, which is for development.
         */
        Optional<String> jwkLocation();

        /**
         * A JWK Set: the SETs are signed with its first private key and all keys are
         * published, for a change of the key. A classpath resource or a file.
         */
        Optional<String> jwkSetLocation();
    }

    interface Endpoints {

        /**
         * Whether the endpoints of the transmitters are served: metadata, JWK Set, stream
         * management and poll delivery.
         */
        @WithDefault("true")
        boolean enabled();

        /**
         * The largest request body that is read.
         */
        @WithDefault("256K")
        MemorySize maxRequestSize();

        /**
         * Cross-Origin Resource Sharing for the public documents of the transmitter.
         */
        Cors cors();
    }

    interface Cors {

        /**
         * Whether the metadata and the JWK Set may be read from a page of another origin:
         * they are answered with {@code Access-Control-Allow-Origin: *}, and a preflight
         * request for them is answered. The endpoints a receiver authenticates for never
         * permit it. The CORS filter of the application ({@code quarkus.http.cors}) is not
         * asked about the endpoints of a transmitter, with either setting.
         */
        @WithDefault("true")
        boolean enabled();
    }

    interface Push {

        /**
         * The TLS configuration ({@code quarkus.tls.<name>.*}) of the pushes to the
         * receivers: what certificates are trusted. The defaults of the JDK if not set.
         */
        Optional<String> tlsConfigurationName();

        /**
         * How long a connection to a receiver may take to be established.
         */
        @WithDefault("5S")
        Duration connectTimeout();
    }

    interface Jdbc {

        /**
         * Whether streams, subjects and the outbox are kept in the default datasource
         * when the application has one ({@code quarkus-agroal}). In memory otherwise.
         */
        @WithDefault("true")
        boolean enabled();

        /**
         * The database to take the one of the datasource for, where it is compatible with
         * another and its JDBC driver reports a name of its own: {@code postgresql},
         * {@code mysql}, {@code mariadb}, {@code oracle}, {@code sqlserver} or {@code h2}.
         * The tables and statements are the ones of that database. By default the one the
         * driver names.
         */
        Optional<SsfJdbcDatabase> database();

        /**
         * Whether the tables are created and migrated at startup. With {@code false}
         * they have to exist and to be at the schema of this release.
         */
        @WithDefault("true")
        boolean initializeSchema();

        /**
         * Prefix of the names of the tables.
         */
        @WithDefault(JdbcSsfTransmitterSchema.DEFAULT_TABLE_PREFIX)
        String tablePrefix();

        /**
         * Whether the receiver registrations are kept in the database as well; the ones
         * of the configuration are written there at startup.
         */
        @WithDefault("false")
        boolean storeReceivers();
    }

    interface Outbox {

        /**
         * How often the outbox is looked through for SETs that are due.
         */
        @WithDefault("5S")
        Duration interval();

        /**
         * How many SETs are claimed at once.
         */
        @WithDefault("100")
        int batchSize();

        /**
         * How often a push is tried before the SET is given up; the default of easyssf
         * if not set.
         */
        OptionalInt maxAttempts();

        /**
         * The delays between the attempts; the defaults of easyssf if not set.
         */
        Optional<List<Duration>> backoff();

        /**
         * For how long a claimed SET belongs to the instance that claimed it.
         */
        @WithDefault("5M")
        Duration claimLease();

        /**
         * How many SETs of one stream are claimed at once, {@code 0} for no limit.
         */
        @WithDefault("0")
        int perStreamBatchSize();

        /**
         * To how many streams a look through the outbox pushes at the same time.
         */
        @WithDefault("1")
        int deliveryConcurrency();

        /**
         * How long a SET may wait to be pushed before it is given up.
         */
        @WithDefault("3D")
        Duration pendingMaxAge();

        /**
         * How long a delivered SET is kept.
         */
        @WithDefault("1H")
        Duration deliveredRetention();

        /**
         * How long a SET that was given up is kept.
         */
        @WithDefault("7D")
        Duration deadLetterRetention();

        /**
         * Whether several instances deliver at the same time instead of in turns.
         */
        @WithDefault("false")
        boolean parallel();

        /**
         * The SETs that wait for their receiver to fetch them.
         */
        Poll poll();

        interface Poll {

            /**
             * How long a SET may wait to be fetched before it is given up.
             */
            @WithDefault("7D")
            Duration pendingMaxAge();

            /**
             * How long an acknowledged SET is kept.
             */
            @WithDefault("1H")
            Duration deliveredRetention();

            /**
             * How long a SET that was given up or reported with an error is kept.
             */
            @WithDefault("14D")
            Duration deadLetterRetention();

            /**
             * How often the SETs of poll delivery are tidied.
             */
            @WithDefault("1M")
            Duration cleanupInterval();
        }

        default SsfOutboxSettings toPushSettings() {
            return SsfOutboxSettings.builder(SsfOutboxKinds.PUSH)
                    .parallel(parallel())
                    .interval(interval())
                    .batchSize(batchSize())
                    .backoff(new SsfOutboxBackoff(maxAttempts().orElse(SsfOutboxBackoff.DEFAULT.maxAttempts()),
                            backoff().orElse(SsfOutboxBackoff.DEFAULT.delays())))
                    .claimLease(claimLease())
                    .perOwnerBatchSize(perStreamBatchSize())
                    .deliveryConcurrency(deliveryConcurrency())
                    .pendingMaxAge(pendingMaxAge())
                    .deliveredRetention(deliveredRetention())
                    .deadLetterRetention(deadLetterRetention())
                    .build();
        }

        default SsfOutboxSettings toPollSettings() {
            return SsfOutboxSettings.builder(SsfOutboxKinds.POLL)
                    .parallel(parallel())
                    .interval(poll().cleanupInterval())
                    .batchSize(batchSize())
                    .pendingMaxAge(poll().pendingMaxAge())
                    .deliveredRetention(poll().deliveredRetention())
                    .deadLetterRetention(poll().deadLetterRetention())
                    .build();
        }
    }

    interface Metrics {

        /**
         * Whether the transmitter is measured with Micrometer when
         * {@code quarkus-micrometer} is present.
         */
        @WithDefault("true")
        boolean enabled();

        /**
         * For how long the counts of the outbox are given again without asking the
         * outbox.
         */
        @WithDefault("10S")
        Duration outboxCountsMaxAge();
    }
}
