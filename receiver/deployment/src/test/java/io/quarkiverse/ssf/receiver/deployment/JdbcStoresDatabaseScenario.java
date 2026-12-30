package io.quarkiverse.ssf.receiver.deployment;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import javax.sql.DataSource;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;

import org.easyssf.core.event.SsfEventToken;
import org.easyssf.core.event.SsfSubjectIdentifiers;
import org.easyssf.receiver.event.SsfEventContext;
import org.easyssf.receiver.event.SsfEventHandler;
import org.easyssf.receiver.jdbc.JdbcSsfJtiDedupStore;
import org.easyssf.receiver.jdbc.JdbcSsfPollAckStore;
import org.easyssf.receiver.jdbc.JdbcSsfStoreCleanup;
import org.easyssf.receiver.poll.SsfPendingAck;
import org.easyssf.receiver.poll.SsfPollAckStore;
import org.easyssf.receiver.set.SsfJtiDedupStore;
import org.easyssf.test.TestTransmitter;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import io.quarkus.test.QuarkusUnitTest;
import io.restassured.RestAssured;
import io.restassured.config.EncoderConfig;
import io.restassured.http.ContentType;

/**
 * What the receiver extension does with a database, the same for every product easyssf
 * has the tables of the receiver for: the datasource of Agroal, the tables created on
 * startup by the migrations, processed SETs and acknowledgements kept in them. Each
 * subclass runs it on the database of the Dev Services of its {@code db-kind}, which
 * needs Docker: the subclasses have the tag {@code databases} and are run with
 * {@code -Pdatabases} only.
 */
abstract class JdbcStoresDatabaseScenario {

    static final String TAG = "databases";

    /** The receiver on the database of the Dev Services of a {@code db-kind}, from a given image. */
    static QuarkusUnitTest on(String dbKind, String image) {
        return new QuarkusUnitTest()
                // the image of SQL Server is started only where its license was accepted, in a file
                // the Dev Services look for in the application
                .setArchiveProducer(() -> TestTransmitters.archive(JdbcStoresDatabaseScenario.class, CountingHandler.class)
                        .addAsResource("container-license-acceptance.txt"))
                .setBeforeAllCustomizer(
                        () -> TestTransmitters.addPushStream(TestTransmitters.DEFAULT, TestTransmitters.start()))
                .setAfterAllCustomizer(TestTransmitters::stop)
                .overrideConfigKey("quarkus.datasource.db-kind", dbKind)
                .overrideConfigKey("quarkus.datasource.devservices.image-name", image)
                .overrideConfigKey("quarkus.openid-ssf.receiver.jdbc.table-prefix", "TEST_")
                .overrideConfigKey("quarkus.openid-ssf.receiver.jdbc.cleanup-interval", "1s")
                .overrideConfigKey("quarkus.openid-ssf.receiver.dedup.lease", "1s")
                .overrideConfigKey("quarkus.openid-ssf.receiver.transmitter-issuer",
                        TestTransmitters.ref(TestTransmitters.issuerProperty(TestTransmitters.DEFAULT)))
                .overrideConfigKey("quarkus.openid-ssf.receiver.expected-audience", TestTransmitter.AUDIENCE)
                .overrideConfigKey("quarkus.openid-ssf.receiver.stream-management", "TRANSMITTER")
                .overrideConfigKey("quarkus.openid-ssf.receiver.stream-id",
                        TestTransmitters.ref(TestTransmitters.streamIdProperty(TestTransmitters.DEFAULT)))
                .overrideConfigKey("quarkus.openid-ssf.receiver.transmitter-access-token", TestTransmitter.ACCESS_TOKEN);
    }

    @Inject
    SsfEventHandler handler;

    @Inject
    SsfJtiDedupStore dedupStore;

    @Inject
    SsfPollAckStore ackStore;

    @Inject
    JdbcSsfStoreCleanup cleanup;

    @Inject
    DataSource dataSource;

    /** @return what the JDBC driver says the database is, as easyssf picks its scripts by */
    abstract String productName();

    /**
     * @return what a column keeps for an identifier (issuer, {@code jti}): the identifier
     *         itself, but on SQL Server, where easyssf writes it with a character behind it
     */
    String stored(String identifier) {
        return identifier;
    }

    @BeforeAll
    static void registerSeceventEncoder() {
        RestAssured.config = RestAssured.config().encoderConfig(
                EncoderConfig.encoderConfig().encodeContentTypeAs("application/secevent+jwt", ContentType.TEXT));
    }

    @Test
    @DisplayName("Processed SETs are remembered in the table, a duplicate reaches the handler once")
    void duplicateSkippedThroughTheDatabase() throws Exception {
        assertInstanceOf(JdbcSsfJtiDedupStore.class, dedupStore);
        assertTrue(cleanup.isRunning(), "the periodic cleanup runs");
        try (Connection connection = dataSource.getConnection()) {
            assertEquals(productName(), connection.getMetaData().getDatabaseProductName());
        }
        String set = TestTransmitters.current().set("CaepSessionRevoked", SsfSubjectIdentifiers.opaque("user-1234"));
        String jti = com.nimbusds.jwt.SignedJWT.parse(set).getJWTClaimsSet().getJWTID();
        CountingHandler counting = (CountingHandler) handler;
        counting.invocations.set(0);
        for (int i = 0; i < 2; i++) {
            given().header("Content-Type", "application/secevent+jwt").body(set)
                    .when().post("/ssf/push")
                    .then().statusCode(202);
        }
        assertEquals(1, counting.invocations.get());
        assertEquals(1, count("TEST_PROCESSED_SET WHERE JTI = '" + stored(jti) + "'"), "the SET is in the table");
    }

    @Test
    @DisplayName("A claim is taken over once the lease passed, and a processed SET stays processed")
    void lease() throws Exception {
        SsfEventToken token = new SsfEventToken("lease-" + System.nanoTime(), TestTransmitters.current().issuer(),
                Instant.now(), List.of(TestTransmitter.AUDIENCE), Map.of(TestTransmitters.EVENT_TYPE, Map.of()),
                null, null, Map.of());
        SsfJtiDedupStore.Claim first = dedupStore.claim(token);
        assertEquals(SsfJtiDedupStore.State.NEW, first.state());
        assertEquals(SsfJtiDedupStore.State.IN_PROGRESS, dedupStore.claim(token).state(), "claimed by this instance");
        Thread.sleep(1200);
        SsfJtiDedupStore.Claim takenOver = dedupStore.claim(token);
        assertEquals(SsfJtiDedupStore.State.NEW, takenOver.state(), "the lease of 1s passed, the claim is abandoned");
        dedupStore.processed(token, takenOver);
        assertEquals(SsfJtiDedupStore.State.PROCESSED, dedupStore.claim(token).state());
    }

    @Test
    @DisplayName("Acknowledgements of a poller are kept in the table until they are removed")
    void acknowledgements() throws Exception {
        assertInstanceOf(JdbcSsfPollAckStore.class, ackStore);
        String issuer = "https://poller.example/" + System.nanoTime();
        ackStore.record(issuer, SsfPendingAck.ack("jti-1"));
        ackStore.record(issuer, SsfPendingAck.error("jti-2", "invalid_request", "not for this receiver"));
        assertEquals(2, ackStore.size(issuer));
        assertEquals(2, count("TEST_POLL_ACK WHERE ISSUER = '" + stored(issuer) + "'"));
        List<SsfPendingAck> pending = ackStore.pending(issuer, 10);
        assertEquals(2, pending.size());
        assertTrue(pending.stream().anyMatch(ack -> ack.isError() && "jti-2".equals(ack.jti())), pending.toString());
        ackStore.remove(issuer, List.of("jti-1", "jti-2"));
        assertEquals(0, ackStore.size(issuer));
    }

    private int count(String from) throws Exception {
        try (Connection connection = dataSource.getConnection();
                Statement statement = connection.createStatement();
                ResultSet rows = statement.executeQuery("SELECT COUNT(*) FROM " + from)) {
            rows.next();
            return rows.getInt(1);
        }
    }

    @Singleton
    public static class CountingHandler implements SsfEventHandler {

        final AtomicInteger invocations = new AtomicInteger();

        @Override
        public void handle(SsfEventContext eventContext) {
            invocations.incrementAndGet();
        }
    }
}
