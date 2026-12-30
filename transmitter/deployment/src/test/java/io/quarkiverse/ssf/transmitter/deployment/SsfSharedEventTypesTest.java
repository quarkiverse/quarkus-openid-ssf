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
 * for the receiver and the transmitter alike: the transmitter supports the event types
 * of a family declared there by the name of the family.
 */
public class SsfSharedEventTypesTest {

    private static final String NAMESPACE = "https://events.shared.example/";

    @RegisterExtension
    static final QuarkusUnitTest TEST = Transmitters.test()
            .overrideConfigKey("quarkus.openid-ssf.transmitter.jdbc.enabled", "false")
            .overrideConfigKey("quarkus.openid-ssf.event-families.shared.namespace", NAMESPACE)
            .overrideConfigKey("quarkus.openid-ssf.event-families.shared.event-types", "login,logout")
            .overrideConfigKey("quarkus.openid-ssf.event-aliases.SharedPing", NAMESPACE + "ping")
            // an event type by its alias, and all the family names by the name of the family
            .overrideConfigKey("quarkus.openid-ssf.transmitter.events-supported", "CaepSessionRevoked,shared");

    @Inject
    SsfTransmitter transmitter;

    @Test
    @DisplayName("An alias and a family of quarkus.openid-ssf.* are known to the transmitter")
    void aliasOfTheApplication() {
        assertTrue(transmitter.getSettings().eventsSupported()
                .containsAll(java.util.List.of(NAMESPACE + "login", NAMESPACE + "logout")),
                transmitter.getSettings().eventsSupported().toString());
        assertEquals(NAMESPACE + "ping", SsfEventTypes.resolve("SharedPing"));
        assertEquals(SsfEventFamily.named("shared"), SsfEventFamily.of(SsfEventTypes.resolve("SharedLogin")));
    }
}
