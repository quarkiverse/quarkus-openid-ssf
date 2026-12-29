package io.quarkiverse.ssf.transmitter.deployment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;

import javax.sql.DataSource;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;

import org.easyssf.core.caep.SsfCaepEvent;
import org.easyssf.core.event.SsfSubject;
import org.easyssf.transmitter.SsfTransmitter;
import org.easyssf.transmitter.jdbc.JdbcSsfOutboxStore;
import org.easyssf.transmitter.jdbc.JdbcSsfStreamStore;
import org.easyssf.transmitter.outbox.SsfOutboxStore;
import org.easyssf.transmitter.stream.SsfStreamStore;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkus.test.QuarkusUnitTest;

/**
 * The stores with {@code quarkus-agroal}, on the H2 datasource of the Dev Services: the
 * tables are created on startup, and an event published in a JTA transaction is queued
 * with it.
 */
public class SsfTransmitterJdbcTest {

    @RegisterExtension
    static final QuarkusUnitTest TEST = Transmitters.test(Publisher.class);

    @Inject
    SsfStreamStore streamStore;

    @Inject
    SsfOutboxStore outboxStore;

    @Inject
    DataSource dataSource;

    @Inject
    Publisher publisher;

    @Test
    @DisplayName("Streams and the outbox are kept in the default datasource")
    void storesAreJdbc() throws Exception {
        assertInstanceOf(JdbcSsfStreamStore.class, streamStore);
        assertInstanceOf(JdbcSsfOutboxStore.class, outboxStore);
        assertEquals(5, count("INFORMATION_SCHEMA.TABLES WHERE TABLE_NAME IN ('EASYSSF_STREAM', "
                + "'EASYSSF_STREAM_SUBJECT', 'EASYSSF_OUTBOX', 'EASYSSF_LOCK', 'EASYSSF_SCHEMA_VERSION')"));
    }

    @Test
    @DisplayName("An event published in a transaction that is rolled back is not queued")
    void publishTakesPartInTheTransaction() throws Exception {
        // a receiver has one stream
        String streamId = (String) Transmitters.createPollStream().get("stream_id");
        assertEquals(1, count("EASYSSF_STREAM WHERE STREAM_ID = '" + streamId + "'"));

        assertThrows(IllegalStateException.class, () -> publisher.publish("user-rolled-back", true));
        assertEquals(0, Transmitters.poll(streamId).size());

        publisher.publish("user-committed", false);
        assertEquals(1, Transmitters.poll(streamId).size());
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
