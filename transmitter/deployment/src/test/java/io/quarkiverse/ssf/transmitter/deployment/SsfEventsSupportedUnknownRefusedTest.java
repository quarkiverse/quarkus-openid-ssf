package io.quarkiverse.ssf.transmitter.deployment;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkus.test.QuarkusUnitTest;

/**
 * A name in {@code events-supported} that is no event type, alias or family, a misspelled
 * alias for instance, stops the start naming the property: it would otherwise be published
 * in the metadata as an event type that is no URI.
 */
public class SsfEventsSupportedUnknownRefusedTest {

    @RegisterExtension
    static final QuarkusUnitTest TEST = Transmitters.test()
            .overrideConfigKey("quarkus.openid-ssf.transmitter.jdbc.enabled", "false")
            .overrideConfigKey("quarkus.openid-ssf.transmitter.events-supported", "CaepSessionRevoked,CaepSesionRevoked")
            .assertException(failure -> assertTrue(
                    messages(failure)
                            .contains("quarkus.openid-ssf.transmitter.events-supported: 'CaepSesionRevoked' is no event type"),
                    messages(failure)));

    private static String messages(Throwable failure) {
        StringBuilder messages = new StringBuilder();
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            messages.append(cause.getMessage()).append('\n');
        }
        return messages.toString();
    }

    @Test
    @DisplayName("A misspelled alias in events-supported is refused at the start, naming the property")
    void refused() {
        fail("The application should not have started");
    }
}
