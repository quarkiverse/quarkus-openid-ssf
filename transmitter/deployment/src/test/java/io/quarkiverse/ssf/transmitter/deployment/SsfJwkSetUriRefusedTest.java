package io.quarkiverse.ssf.transmitter.deployment;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkus.test.QuarkusUnitTest;

/**
 * The keys of an authorization server are read over https: a {@code jwk-set-uri} without
 * TLS that is not of this machine stops the start, and not the first token.
 */
public class SsfJwkSetUriRefusedTest {

    @RegisterExtension
    static final QuarkusUnitTest TEST = Transmitters.test()
            .overrideConfigKey("quarkus.openid-ssf.transmitter.jdbc.enabled", "false")
            .overrideConfigKey("quarkus.openid-ssf.transmitter.receivers.acme.issuer-uri", "https://login.example")
            .overrideConfigKey("quarkus.openid-ssf.transmitter.receivers.acme.jwk-set-uri", "http://login.example/keys")
            .assertException(failure -> assertTrue(
                    messages(failure).contains("quarkus.openid-ssf.transmitter.receivers.acme.jwk-set-uri")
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
    @DisplayName("A JWK Set URI without TLS is refused at the start, with the name of its property")
    void refused() {
        fail("The application should not have started");
    }
}
