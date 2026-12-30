package io.quarkiverse.ssf.transmitter.deployment;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.anyOf;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.List;
import java.util.Map;

import javax.sql.DataSource;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;

import org.easyssf.core.caep.SsfCaepEvent;
import org.easyssf.core.event.SsfSubject;
import org.easyssf.transmitter.SsfTransmitter;
import org.easyssf.transmitter.jdbc.JdbcSsfOutboxStore;
import org.easyssf.transmitter.jdbc.JdbcSsfStreamStore;
import org.easyssf.transmitter.jdbc.JdbcSsfStreamSubjectStore;
import org.easyssf.transmitter.outbox.SsfOutboxStore;
import org.easyssf.transmitter.stream.SsfStreamStore;
import org.easyssf.transmitter.stream.SsfStreamSubjectStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import io.quarkus.test.QuarkusUnitTest;
import io.restassured.http.ContentType;

/**
 * What the transmitter extension does with a database, the same for every product: the
 * datasource of Agroal, the tables created on startup, the statements of the dialect
 * easyssf picks by the product name, and the JTA transaction of the caller. Each
 * subclass runs it on the database of the Dev Services of its {@code db-kind}, which
 * needs Docker: the subclasses have the tag {@code databases} and are run with
 * {@code -Pdatabases} only.
 *
 * <p>
 * The SQL of the test itself is what all the products take: unquoted names, no catalog.
 */
abstract class SsfTransmitterDatabaseScenario {

    static final String TAG = "databases";

    /** The transmitter on the database of the Dev Services of a {@code db-kind}, from a given image. */
    static QuarkusUnitTest on(String dbKind, String image) {
        // the image of SQL Server is started only where its license was accepted, in a file
        // the Dev Services look for in the application
        return Transmitters.test(jar -> jar.addAsResource("container-license-acceptance.txt"),
                SsfTransmitterDatabaseScenario.class, Publisher.class)
                .overrideConfigKey("quarkus.datasource.db-kind", dbKind)
                .overrideConfigKey("quarkus.datasource.devservices.image-name", image)
                // the outbox is looked at while the test runs, with the lock of the database
                .overrideConfigKey("quarkus.openid-ssf.transmitter.outbox.interval", "1S")
                .overrideConfigKey("quarkus.openid-ssf.transmitter.default-subjects", "NONE");
    }

    @Inject
    SsfStreamStore streamStore;

    @Inject
    SsfStreamSubjectStore subjectStore;

    @Inject
    SsfOutboxStore outboxStore;

    @Inject
    DataSource dataSource;

    @Inject
    Publisher publisher;

    /** A receiver has one stream: the one of the test before is deleted, also where that test failed. */
    @BeforeEach
    void deleteStreams() {
        List<String> streamIds = given().auth().oauth2(Transmitters.TOKEN).when().get("/ssf/streams")
                .then().statusCode(200).extract().jsonPath().getList("stream_id");
        streamIds.forEach(streamId -> given().auth().oauth2(Transmitters.TOKEN)
                .when().delete("/ssf/streams?stream_id=" + streamId).then().statusCode(204));
    }

    /** @return what the JDBC driver says the database is, as easyssf picks its dialect by */
    abstract String productName();

    @Test
    @DisplayName("The stores are the JDBC ones and the tables are there, at a schema version")
    void storesAreJdbc() throws Exception {
        assertInstanceOf(JdbcSsfStreamStore.class, streamStore);
        assertInstanceOf(JdbcSsfStreamSubjectStore.class, subjectStore);
        assertInstanceOf(JdbcSsfOutboxStore.class, outboxStore);
        try (Connection connection = dataSource.getConnection()) {
            assertEquals(productName(), connection.getMetaData().getDatabaseProductName());
        }
        assertTrue(count("EASYSSF_SCHEMA_VERSION") > 0, "the migrations are recorded");
        assertEquals(0, count("EASYSSF_STREAM WHERE STREAM_ID = 'no-such-stream'"));
        assertEquals(0, count("EASYSSF_STREAM_SUBJECT WHERE STREAM_ID = 'no-such-stream'"));
        assertEquals(0, count("EASYSSF_OUTBOX WHERE ISSUER = 'https://nobody.example'"));
    }

    @Test
    @DisplayName("A receiver adds a subject, gets its event, acknowledges it, and removes the subject")
    void subjectEventAndAcknowledgement() throws Exception {
        String streamId = (String) Transmitters.createPollStream().get("stream_id");
        assertEquals(1, count("EASYSSF_STREAM WHERE STREAM_ID = '" + streamId + "'"));
        Map<String, Object> alice = Map.of("format", "iss_sub", "iss", "https://idp.example", "sub", "alice");

        // default-subjects=NONE: nothing before the receiver asked for the subject
        publisher.publish("alice", false);
        assertEquals(0, Transmitters.poll(streamId).size());
        subjects("add", streamId, alice);
        assertEquals(1, count("EASYSSF_STREAM_SUBJECT WHERE STREAM_ID = '" + streamId + "'"));
        publisher.publish("alice", false);
        publisher.publish("bob", false);
        Map<String, String> sets = Transmitters.poll(streamId);
        assertEquals(1, sets.size());

        // acknowledged, it is not handed out again
        String jti = sets.keySet().iterator().next();
        Map<String, String> after = given().auth().oauth2(Transmitters.TOKEN).contentType(ContentType.JSON)
                .body(Map.of("ack", List.of(jti), "returnImmediately", true))
                .when().post("/ssf/poll/" + streamId)
                .then().statusCode(200).extract().jsonPath().getMap("sets");
        assertEquals(0, after.size());

        subjects("remove", streamId, alice);
        assertEquals(0, count("EASYSSF_STREAM_SUBJECT WHERE STREAM_ID = '" + streamId + "'"));
        publisher.publish("alice", false);
        assertEquals(0, Transmitters.poll(streamId).size());

        given().auth().oauth2(Transmitters.TOKEN).when().delete("/ssf/streams?stream_id=" + streamId)
                .then().statusCode(204);
        assertEquals(0, count("EASYSSF_STREAM WHERE STREAM_ID = '" + streamId + "'"));
    }

    @Test
    @DisplayName("An event published in a transaction that is rolled back is not queued")
    void publishTakesPartInTheTransaction() throws Exception {
        String streamId = (String) Transmitters.createPollStream().get("stream_id");
        subjects("add", streamId, Map.of("format", "iss_sub", "iss", "https://idp.example", "sub", "carol"));
        assertThrows(IllegalStateException.class, () -> publisher.publish("carol", true));
        assertEquals(0, Transmitters.poll(streamId).size());
        publisher.publish("carol", false);
        assertEquals(1, Transmitters.poll(streamId).size());
    }

    @Test
    @DisplayName("The outbox is looked at with the lock of the database, and the transmitter stays well")
    void deliveryRunsWithTheLock() throws Exception {
        // a few rounds of outbox.interval
        Thread.sleep(3500);
        given().when().get("/q/health/well")
                .then().statusCode(200).body("checks.findAll { it.status == 'UP' }.name", hasItem("SSF transmitter"));
    }

    private static void subjects(String operation, String streamId, Map<String, Object> subject) {
        given().auth().oauth2(Transmitters.TOKEN).contentType(ContentType.JSON)
                .body(Map.of("stream_id", streamId, "subject", subject))
                .when().post("/ssf/subjects/" + operation)
                .then().statusCode(anyOf(is(200), is(204)));
    }

    private int count(String from) throws Exception {
        try (Connection connection = dataSource.getConnection();
                Statement statement = connection.createStatement();
                ResultSet rows = statement.executeQuery("SELECT COUNT(*) FROM " + from)) {
            rows.next();
            return rows.getInt(1);
        }
    }

    @ApplicationScoped
    public static class Publisher {

        @Inject
        SsfTransmitter transmitter;

        @Transactional
        public void publish(String user, boolean fail) {
            transmitter.publish(SsfCaepEvent.builder(Transmitters.EVENT_TYPE).build(),
                    SsfSubject.issSub("https://idp.example", user));
            if (fail) {
                throw new IllegalStateException("rolled back");
            }
        }
    }
}
