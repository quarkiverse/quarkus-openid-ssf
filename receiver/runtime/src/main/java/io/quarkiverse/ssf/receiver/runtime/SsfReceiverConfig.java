package io.quarkiverse.ssf.receiver.runtime;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.easyssf.core.jdbc.SsfJdbcDatabase;
import org.easyssf.receiver.jdbc.JdbcSsfSchema;
import org.easyssf.receiver.transmitter.SsfTransmitter;

import io.quarkus.runtime.annotations.ConfigDocMapKey;
import io.quarkus.runtime.annotations.ConfigDocSection;
import io.quarkus.runtime.annotations.ConfigPhase;
import io.quarkus.runtime.annotations.ConfigRoot;
import io.quarkus.runtime.configuration.MemorySize;
import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;
import io.smallrye.config.WithDefaults;
import io.smallrye.config.WithParentName;
import io.smallrye.config.WithUnnamedKey;

/**
 * Configuration of the {@code quarkus-openid-ssf-receiver} extension, prefixed with
 * {@code quarkus.openid-ssf.receiver.}.
 *
 * <p>
 * The settings of a transmitter ({@link SsfTransmitterConfig}) at
 * {@code quarkus.openid-ssf.receiver.*} configure the {@code default} transmitter;
 * {@code quarkus.openid-ssf.receiver.<name>.*} configures a further, named transmitter,
 * each complete on its own. Everything else is shared by all transmitters: the push
 * endpoint, the HTTP client, de-duplication, and the database stores. The event
 * types of the application are in {@link SsfConfig}.
 */
@ConfigRoot(phase = ConfigPhase.RUN_TIME)
@ConfigMapping(prefix = "quarkus.openid-ssf.receiver")
public interface SsfReceiverConfig {

    /**
     * Master kill switch for the SSF receiver. When {@code false}, no push endpoint is
     * registered, no stream is looked up or registered and no transmitter is polled.
     * The beans of the extension stay injectable, but need a configured transmitter to
     * do anything.
     */
    @WithDefault("true")
    boolean enabled();

    /**
     * The transmitters this receiver gets events from. The settings directly under
     * {@code quarkus.openid-ssf.receiver.} configure the transmitter named
     * {@code default}; {@code quarkus.openid-ssf.receiver.<name>.} configures another
     * transmitter with the same settings. The name is the {@code transmitter} tag of the
     * metrics.
     */
    @WithParentName
    @WithDefaults
    @WithUnnamedKey(SsfTransmitter.DEFAULT_NAME)
    @ConfigDocMapKey("transmitter-name")
    @ConfigDocSection
    Map<String, SsfTransmitterConfig> transmitters();

    /**
     * Aliases for event type URIs, as {@code quarkus.openid-ssf.event-aliases}, which is
     * for the receiver and the transmitter of an application alike and takes the place of
     * this property.
     *
     * @deprecated since 0.10.0, use {@code quarkus.openid-ssf.event-aliases}
     */
    @Deprecated(since = "0.10.0", forRemoval = true)
    @ConfigDocMapKey("alias")
    Map<String, String> eventAliases();

    /**
     * What an event does, by event type: the alias or the URI of an event type as key,
     * the name of an action as value.
     *
     * <pre>
     *   quarkus.openid-ssf.receiver.event-actions.CaepSessionRevoked=revoke-tokens
     *   quarkus.openid-ssf.receiver.event-actions.CaepCredentialChange=log
     *   quarkus.openid-ssf.receiver.event-actions."https://events.acme.example/login"=ignore
     * </pre>
     *
     * <p>
     * {@code log} logs the event and its subject and does nothing else, to see what a
     * transmitter sends before acting on it. {@code ignore} does nothing, which takes an
     * entry of another configuration source away. Any other name is that of an
     * {@code SsfEventAction} bean of the application; a name no bean has fails the
     * start. A bean named {@code log} takes the place of the built-in action. The
     * {@code SsfEventHandler} beans of the application see every event as before,
     * whatever its type is mapped to here, and run first.
     */
    @ConfigDocMapKey("event-type")
    Map<String, String> eventActions();

    /**
     * The members of a complex subject the application interprets. A transmitter can
     * declare members critical ({@code critical_subject_members} in its metadata); a SET
     * whose subject has such a member that is not listed here is rejected as
     * {@code invalid_request}, as the SSF specification requires critical members to be
     * interpreted by the receiver. Defaults to the members {@code SsfSubject} gives access
     * to.
     */
    @WithDefault("user,session,device,application,tenant,org_unit,group")
    List<String> understoodSubjectMembers();

    /** The push endpoints of this application (RFC 8935). */
    PushEndpoint push();

    /** Outbound HTTP calls to the transmitters. */
    Http http();

    /** De-duplication of SETs by {@code jti}. */
    Dedup dedup();

    /** Stores that keep the state of the receiver in the database of the application. */
    Jdbc jdbc();

    /**
     * The transmitters that are configured, by name: the default one if its issuer is
     * set, and the named ones.
     */
    default Map<String, SsfTransmitterConfig> configuredTransmitters() {
        Map<String, SsfTransmitterConfig> configured = new LinkedHashMap<>();
        transmitters().forEach((name, transmitter) -> {
            boolean isDefault = SsfTransmitter.DEFAULT_NAME.equals(name);
            if (!isDefault || transmitter.transmitterIssuer().filter(issuer -> !issuer.isBlank()).isPresent()) {
                configured.put(name, transmitter);
            }
        });
        return configured;
    }

    interface PushEndpoint {
        /**
         * Path of the push endpoint, relative to {@code quarkus.http.root-path}. The
         * transmitters with {@code delivery-method=PUSH} post their SETs there; which
         * transmitter sent a SET is told by its issuer.
         */
        @WithDefault("/ssf/push")
        String endpointPath();

        /**
         * Which push endpoints to expose: {@code shared}, one for all transmitters at the
         * endpoint path, which the issuer of a SET tells apart; {@code per-transmitter},
         * one for each transmitter that delivers by PUSH at the endpoint path followed by
         * its name ({@code /ssf/push/default}, {@code /ssf/push/<name>}), that only
         * accepts the SETs of that transmitter and checks its
         * {@code push.expected-auth-header} before the body is read; or {@code both}.
         */
        @WithDefault("shared")
        Endpoints endpoints();
    }

    /** The push endpoints of a receiver. */
    enum Endpoints {
        /** One endpoint for all transmitters. */
        SHARED,
        /** An endpoint for each transmitter, at a path with its name. */
        PER_TRANSMITTER,
        /** The shared endpoint and the ones per transmitter. */
        BOTH;

        public boolean isShared() {
            return this != PER_TRANSMITTER;
        }

        public boolean isPerTransmitter() {
            return this != SHARED;
        }
    }

    interface Http {
        /** Connect timeout for calls to the transmitters. */
        @WithDefault("5s")
        Duration connectTimeout();

        /**
         * Read timeout for calls to the transmitters: how long to wait for the response
         * to a metadata, JWK Set, stream management, token or poll request.
         */
        @WithDefault("5s")
        Duration readTimeout();

        /**
         * {@code User-Agent} header for calls to the transmitters. The default of the JDK
         * HTTP client ({@code Java-http-client/<version>}) is sent when not set.
         */
        Optional<String> userAgent();

        /**
         * The largest response body accepted from a transmitter (metadata, JWK Set, stream
         * configuration, poll response); a larger response fails the call as if the
         * transmitter were unavailable instead of being buffered.
         */
        @WithDefault("4M")
        MemorySize maxResponseSize();

        /**
         * Name of the TLS configuration ({@code quarkus.tls.<name>.*}) for calls to the
         * transmitters and to the token endpoint: its trust store and, for mutual TLS
         * (RFC 8705, {@code oauth2.client-auth-method=tls-client-auth} and
         * certificate-bound access tokens), its key store with the client certificate of
         * this receiver. The defaults of the JDK are used when not set.
         */
        Optional<String> tlsConfigurationName();
    }

    interface Dedup {
        /**
         * Whether SETs that were already processed are skipped. A SET that was processed
         * before is acknowledged ({@code 202} on PUSH, acknowledged on POLL) without
         * invoking the handlers again. Set to {@code false} when the handlers are
         * idempotent anyway.
         */
        @WithDefault("true")
        boolean enabled();

        /**
         * Number of SET identifiers the in-memory store remembers. Overflow evicts the
         * oldest. Ignored by a JDBC store or a custom {@code SsfJtiDedupStore} bean.
         */
        @WithDefault("10000")
        int capacity();

        /**
         * How long the JDBC store remembers a processed SET. Has to cover the time the
         * transmitter keeps trying to deliver a SET.
         */
        @WithDefault("7d")
        Duration retention();

        /**
         * How long a SET counts as being handled by the instance that claimed it without
         * renewing the claim, which it does every third of this time while its handlers
         * run. A SET is claimed in the store before the handlers run and marked processed
         * afterwards; another instance that receives the same SET meanwhile neither
         * handles nor acknowledges it, the transmitter delivers it again. A claim that was
         * not renewed for the lease counts as abandoned by an instance that crashed, and
         * the SET is handled again.
         */
        @WithDefault("60s")
        Duration lease();
    }

    interface Jdbc {
        /**
         * Whether the state of the receiver is kept in the default datasource of the
         * application, if it has one ({@code quarkus-agroal}), so that all instances of
         * the application share it and it survives a restart: the processed SETs
         * ({@code <prefix>PROCESSED_SET}) and, with POLL delivery, the acknowledgements
         * a poller owes its transmitter ({@code <prefix>POLL_ACK}). Otherwise both are
         * kept in memory.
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
         * Whether the tables are created at startup if they do not exist, and columns a
         * release added are added to an existing table. With {@code false} the tables
         * have to be created with the statements in
         * {@code classpath:org/easyssf/receiver/jdbc/schema.sql} (a fresh installation)
         * or the versioned scripts in
         * {@code classpath:org/easyssf/receiver/jdbc/migration/} (Flyway naming, plain
         * SQL), for example by a schema migration, and the start fails naming the
         * statements to run if a table or a column is missing.
         */
        @WithDefault("true")
        boolean initializeSchema();

        /** Prefix of the names of the tables. */
        @WithDefault(JdbcSsfSchema.DEFAULT_TABLE_PREFIX)
        String tablePrefix();

        /**
         * How often expired rows (processed SETs past {@code dedup.retention},
         * acknowledgements past {@code jdbc.ack-retention}) are purged. The stores also
         * purge when they are written to; {@code 0} turns the periodic cleanup off.
         */
        @WithDefault("15m")
        Duration cleanupInterval();

        /**
         * How long an acknowledgement or error report the transmitter never accepted is
         * kept in the {@code <prefix>POLL_ACK} table.
         */
        @WithDefault("7d")
        Duration ackRetention();

        /**
         * How many acknowledgements one {@code DELETE} statement removes from the
         * {@code <prefix>POLL_ACK} table ({@code JTI IN (...)}). Databases limit the
         * number of parameters of a statement (SQL Server to 2100, Oracle to 1000 list
         * members); a smaller batch means more statements per poll.
         */
        @WithDefault("100")
        int ackDeleteBatchSize();
    }
}
