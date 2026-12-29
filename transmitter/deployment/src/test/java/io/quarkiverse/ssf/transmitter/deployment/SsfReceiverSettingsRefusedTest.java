package io.quarkiverse.ssf.transmitter.deployment;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Singleton;

import org.easyssf.transmitter.auth.SsfReceiverAuthenticator;
import org.easyssf.transmitter.receiver.InMemorySsfReceiverRegistrationStore;
import org.easyssf.transmitter.receiver.SsfReceiverRegistrationStore;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkus.test.QuarkusUnitTest;

/**
 * A receiver of the configuration that cannot be is refused at the start, with the name
 * of its property, also where the application replaces the two beans that would notice:
 * the store the receivers are registered in and what authenticates them.
 */
public class SsfReceiverSettingsRefusedTest {

    @RegisterExtension
    static final QuarkusUnitTest TEST = Transmitters.test(OwnBeans.class)
            .overrideConfigKey("quarkus.openid-ssf.transmitter.jdbc.enabled", "false")
            .overrideConfigKey("quarkus.openid-ssf.transmitter.receivers.both.access-token", "a-token")
            .overrideConfigKey("quarkus.openid-ssf.transmitter.receivers.both.issuer-uri", "https://login.example")
            .assertException(failure -> assertTrue(messages(failure).contains(
                    "quarkus.openid-ssf.transmitter.receivers.both.access-token") && messages(failure).contains("not both"),
                    messages(failure)));

    private static String messages(Throwable failure) {
        StringBuilder messages = new StringBuilder();
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            messages.append(cause.getMessage()).append('\n');
        }
        return messages.toString();
    }

    @Test
    @DisplayName("A receiver with a token that is a client as well is refused without the beans of the extension")
    void refused() {
        fail("The application should not have started");
    }

    @ApplicationScoped
    public static class OwnBeans {

        @Produces
        @Singleton
        SsfReceiverRegistrationStore store() {
            return new InMemorySsfReceiverRegistrationStore();
        }

        @Produces
        @Singleton
        SsfReceiverAuthenticator authenticator() {
            return SsfReceiverAuthenticator.anyOf(java.util.List.of());
        }
    }
}
