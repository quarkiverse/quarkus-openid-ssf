package io.quarkiverse.ssf.transmitter.deployment;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkus.test.QuarkusUnitTest;

/**
 * Nothing of SSF logs in with a password in a URL: an issuer with user information is refused, and
 * the message says so without the issuer.
 */
public class SsfIssuerWithUserInformationRefusedTest {

    @RegisterExtension
    static final QuarkusUnitTest TEST = Transmitters.test()
            .overrideConfigKey("quarkus.openid-ssf.transmitter.jdbc.enabled", "false")
            .overrideConfigKey("quarkus.openid-ssf.transmitter.issuer", "https://user:s3cret@idp.example")
            .assertException(failure -> assertTrue(
                    messages(failure).contains("quarkus.openid-ssf.transmitter.issuer: ")
                            && messages(failure).contains("must not have user information")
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
    @DisplayName("An issuer with user information is refused at the start, and is in no message")
    void refused() {
        fail("The application should not have started");
    }
}
