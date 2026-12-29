package io.quarkiverse.ssf.transmitter.deployment;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkus.test.QuarkusUnitTest;

/**
 * The metadata of an authorization server is read over https: an {@code issuer-uri}
 * without TLS that is not of this machine, and without a {@code jwk-set-uri} that says
 * where its keys are, stops the start, and not the first token.
 */
public class SsfIssuerRefusedTest {

    @RegisterExtension
    static final QuarkusUnitTest TEST = Transmitters.test()
            .overrideConfigKey("quarkus.openid-ssf.transmitter.jdbc.enabled", "false")
            .overrideConfigKey("quarkus.openid-ssf.transmitter.receivers.acme.issuer-uri", "http://login.example")
            .assertException(failure -> assertTrue(
                    messages(failure).contains("quarkus.openid-ssf.transmitter.receivers.acme.issuer-uri=http://login.example:")
                            && messages(failure).contains("quarkus.openid-ssf.transmitter.oauth2.insecure-urls"),
                    messages(failure)));

    private static String messages(Throwable failure) {
        StringBuilder messages = new StringBuilder();
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            messages.append(cause.getMessage()).append('\n');
        }
        return messages.toString();
    }

    @Test
    @DisplayName("An issuer whose metadata is not at https is refused at the start, with the name of its property")
    void refused() {
        fail("The application should not have started");
    }
}
