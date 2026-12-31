package io.quarkiverse.ssf.transmitter.deployment;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import org.jboss.shrinkwrap.api.asset.StringAsset;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkus.test.QuarkusUnitTest;

/**
 * A signing key that is no JWK, a PEM file for instance, fails the start with the property and
 * without anything of the file: a parser quotes what it stumbled over, which is a piece of the key.
 */
public class SsfSigningKeyNoJwkRefusedTest {

    private static final String KEY_MATERIAL = "MC4CAQAwBQYDK2VwBCIEIexampleexampleexampleexampleexampleexam";

    @RegisterExtension
    static final QuarkusUnitTest TEST = Transmitters
            .test(jar -> jar.addAsResource(
                    new StringAsset("-----BEGIN PRIVATE KEY-----\n" + KEY_MATERIAL + "\n-----END PRIVATE KEY-----\n"),
                    "signing-key.pem"))
            .overrideConfigKey("quarkus.openid-ssf.transmitter.jdbc.enabled", "false")
            .overrideConfigKey("quarkus.openid-ssf.transmitter.signing.jwk-location", "classpath:signing-key.pem")
            .assertException(failure -> assertTrue(
                    messages(failure).contains("quarkus.openid-ssf.transmitter.signing.jwk-location: ")
                            && messages(failure).contains("it is no JSON object")
                            && !messages(failure).contains("MC4CAQ") && !messages(failure).contains("BEGIN"),
                    messages(failure)));

    private static String messages(Throwable failure) {
        StringBuilder messages = new StringBuilder();
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            messages.append(cause.getMessage()).append('\n');
        }
        return messages.toString();
    }

    @Test
    @DisplayName("signing.jwk-location with a PEM file -> the start fails, and nothing of the file is in a message")
    void refused() {
        fail("The application should not have started");
    }
}
