package io.quarkiverse.ssf.receiver.deployment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import jakarta.inject.Inject;

import org.easyssf.receiver.transmitter.SsfTransmitters;
import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.spec.JavaArchive;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkus.test.QuarkusUnitTest;

/**
 * Only the stores a transmitter uses are asked about its issuer: with de-duplication off
 * and SETs that are pushed, neither the table of processed SETs nor the one of
 * acknowledgements gets a row of the transmitter, and an issuer of more than 255
 * characters is none of their business.
 */
public class JdbcIssuerTooLongUnusedStoresTest {

    private static final String ISSUER = "https://idp.example/realms/" + "a".repeat(240);

    @RegisterExtension
    static final QuarkusUnitTest TEST = new QuarkusUnitTest()
            .setArchiveProducer(() -> ShrinkWrap.create(JavaArchive.class))
            .overrideConfigKey("quarkus.datasource.db-kind", "h2")
            .overrideConfigKey("quarkus.datasource.jdbc.url", "jdbc:h2:mem:ssf-issuer-too-long-unused;DB_CLOSE_DELAY=-1")
            .overrideConfigKey("quarkus.openid-ssf.receiver.jdbc.table-prefix", "TEST_")
            .overrideConfigKey("quarkus.openid-ssf.receiver.transmitter-issuer", ISSUER)
            .overrideConfigKey("quarkus.openid-ssf.receiver.expected-audience", "https://receiver.example")
            .overrideConfigKey("quarkus.openid-ssf.receiver.stream-management", "TRANSMITTER")
            .overrideConfigKey("quarkus.openid-ssf.receiver.dedup.enabled", "false")
            .overrideConfigKey("quarkus.openid-ssf.receiver.transmitter-access-token", "token");

    @Inject
    SsfTransmitters transmitters;

    @Test
    @DisplayName("De-duplication off and no poller -> a long issuer does not fail the start")
    void starts() {
        assertEquals(1, transmitters.all().size());
        assertEquals(ISSUER, transmitters.all().iterator().next().getIssuer());
        assertNull(transmitters.all().iterator().next().getPoller());
    }
}
