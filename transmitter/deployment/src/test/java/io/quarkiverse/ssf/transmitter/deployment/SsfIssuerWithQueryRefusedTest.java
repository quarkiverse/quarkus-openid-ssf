package io.quarkiverse.ssf.transmitter.deployment;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkus.test.QuarkusUnitTest;

/**
 * An issuer that is refused is named without its query, by the extension and by easyssf: a URL of a
 * configuration may hold a secret there, and the message ends up in a log.
 */
public class SsfIssuerWithQueryRefusedTest {

    @RegisterExtension
    static final QuarkusUnitTest TEST = Transmitters.test()
            .overrideConfigKey("quarkus.openid-ssf.transmitter.jdbc.enabled", "false")
            .overrideConfigKey("quarkus.openid-ssf.transmitter.receivers.acme.issuer-uri",
                    "https://login.example/realm?access_token=s3cret")
            .assertException(failure -> assertTrue(
                    messages(failure).contains("quarkus.openid-ssf.transmitter.receivers.acme.issuer-uri="
                            + "https://login.example/realm (the rest of the URL is left out): ")
                            && !messages(failure).contains("s3cret"),
                    messages(failure)));

    private static String messages(Throwable failure) {
        StringBuilder messages = new StringBuilder();
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            messages.append(cause.getMessage()).append('\n');
        }
        return messages.toString();
    }

    @Test
    @DisplayName("An issuer with a query is refused at the start, and the query is in no message")
    void refused() {
        fail("The application should not have started");
    }
}
