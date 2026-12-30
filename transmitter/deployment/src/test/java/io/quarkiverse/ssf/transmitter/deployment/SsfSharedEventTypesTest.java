package io.quarkiverse.ssf.transmitter.deployment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.inject.Inject;

import org.easyssf.core.event.SsfEventFamily;
import org.easyssf.core.event.SsfEventTypes;
import org.easyssf.transmitter.SsfTransmitter;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkus.test.QuarkusUnitTest;

/**
 * The event types of an application are declared once at {@code quarkus.openid-ssf.*},
 * for the receiver and the transmitter alike: the transmitter supports an event type by
 * the alias declared there.
 */
public class SsfSharedEventTypesTest {

    private static final String NAMESPACE = "https://events.shared.example/";

    @RegisterExtension
    static final QuarkusUnitTest TEST = Transmitters.test()
            .overrideConfigKey("quarkus.openid-ssf.transmitter.jdbc.enabled", "false")
            .overrideConfigKey("quarkus.openid-ssf.event-families.shared", NAMESPACE)
            .overrideConfigKey("quarkus.openid-ssf.event-aliases.SharedLogin", NAMESPACE + "login")
            .overrideConfigKey("quarkus.openid-ssf.transmitter.events-supported", "CaepSessionRevoked,SharedLogin");

    @Inject
    SsfTransmitter transmitter;

    @Test
    @DisplayName("An alias and a family of quarkus.openid-ssf.* are known to the transmitter")
    void aliasOfTheApplication() {
        assertTrue(transmitter.getSettings().eventsSupported().contains(NAMESPACE + "login"),
                transmitter.getSettings().eventsSupported().toString());
        assertEquals(SsfEventFamily.named("shared"), SsfEventFamily.of(SsfEventTypes.resolve("SharedLogin")));
    }
}
