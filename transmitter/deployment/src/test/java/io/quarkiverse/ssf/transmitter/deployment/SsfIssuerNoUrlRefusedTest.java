package io.quarkiverse.ssf.transmitter.deployment;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkus.test.QuarkusUnitTest;

/**
 * An issuer that is no URL of an authorization server, here one without a host by a slash
 * that is missing, stops the start with what it lacks. The setting for development would
 * not put it right, so it is not named.
 */
public class SsfIssuerNoUrlRefusedTest {

    @RegisterExtension
    static final QuarkusUnitTest TEST = Transmitters.test()
            .overrideConfigKey("quarkus.openid-ssf.transmitter.jdbc.enabled", "false")
            .overrideConfigKey("quarkus.openid-ssf.transmitter.receivers.acme.issuer-uri", "https:/login.example/realm")
            .assertException(failure -> assertTrue(
                    messages(failure)
                            .contains("quarkus.openid-ssf.transmitter.receivers.acme.issuer-uri=https:/login.example/realm:")
                            && messages(failure).contains("needs a host")
                            && !messages(failure).contains("insecure-urls"),
                    messages(failure)));

    private static String messages(Throwable failure) {
        StringBuilder messages = new StringBuilder();
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            messages.append(cause.getMessage()).append('\n');
        }
        return messages.toString();
    }

    @Test
    @DisplayName("An issuer without a host is refused at the start with what it lacks")
    void refused() {
        fail("The application should not have started");
    }
}
