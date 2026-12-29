package io.quarkiverse.ssf.receiver.deployment;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.fail;

import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.spec.JavaArchive;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkus.test.QuarkusUnitTest;

/**
 * The stores in a database keep an issuer of 255 characters. A transmitter with a longer
 * one fails the start, naming the property, and not the first SET; the message does not
 * quote the issuer.
 */
public class JdbcIssuerTooLongRefusedTest {

    private static final String ISSUER = "https://idp.example/realms/" + "a".repeat(240);

    @RegisterExtension
    static final QuarkusUnitTest TEST = new QuarkusUnitTest()
            .setArchiveProducer(() -> ShrinkWrap.create(JavaArchive.class))
            .overrideConfigKey("quarkus.datasource.db-kind", "h2")
            .overrideConfigKey("quarkus.datasource.jdbc.url", "jdbc:h2:mem:ssf-issuer-too-long;DB_CLOSE_DELAY=-1")
            .overrideConfigKey("quarkus.openid-ssf.receiver.jdbc.table-prefix", "TEST_")
            .overrideConfigKey("quarkus.openid-ssf.receiver.transmitter-issuer", ISSUER)
            .overrideConfigKey("quarkus.openid-ssf.receiver.expected-audience", "https://receiver.example")
            .overrideConfigKey("quarkus.openid-ssf.receiver.stream-management", "TRANSMITTER")
            .overrideConfigKey("quarkus.openid-ssf.receiver.transmitter-access-token", "token")
            .assertException(failure -> {
                String messages = "";
                for (Throwable t = failure; t != null; t = t.getCause()) {
                    messages += t.getMessage() + "\n";
                }
                assertThat(messages, containsString("quarkus.openid-ssf.receiver.transmitter-issuer: "));
                assertThat(messages, containsString("An issuer of " + ISSUER.length() + " characters"));
                assertThat(messages, containsString("TEST_PROCESSED_SET"));
                assertThat(messages, not(containsString(ISSUER)));
            });

    @Test
    @DisplayName("An issuer of more than 255 characters with the JDBC stores -> the start fails naming the property")
    void startRefused() {
        fail("the application must not start");
    }
}
