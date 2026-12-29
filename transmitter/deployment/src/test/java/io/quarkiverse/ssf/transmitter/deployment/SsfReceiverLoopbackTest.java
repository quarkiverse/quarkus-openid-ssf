package io.quarkiverse.ssf.transmitter.deployment;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import org.awaitility.Awaitility;
import org.easyssf.core.caep.SsfCaepEvent;
import org.easyssf.core.event.SsfSubject;
import org.easyssf.receiver.event.SsfEventContext;
import org.easyssf.receiver.event.SsfEventHandler;
import org.easyssf.receiver.stream.SsfStreamRegistrar;
import org.easyssf.receiver.transmitter.SsfTransmitters;
import org.easyssf.transmitter.SsfTransmitter;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkus.test.QuarkusUnitTest;

/**
 * An application that is a transmitter and, with {@code quarkus-openid-ssf-receiver}, a
 * receiver of itself: the receiver extension reads the metadata of the transmitter
 * extension, creates its stream there and gets pushed what the application publishes.
 * Both extensions and both halves of easyssf in one application.
 */
public class SsfReceiverLoopbackTest {

    @RegisterExtension
    static final QuarkusUnitTest TEST = Transmitters.test(Captured.class)
            .overrideConfigKey("quarkus.openid-ssf.transmitter.jdbc.enabled", "false")
            .overrideConfigKey("quarkus.openid-ssf.transmitter.insecure-push-endpoint-urls", "http://localhost:8081/*")
            .overrideConfigKey("quarkus.openid-ssf.transmitter.outbox.interval", "1S")
            .overrideConfigKey("quarkus.openid-ssf.receiver.enabled", "true")
            .overrideConfigKey("quarkus.openid-ssf.receiver.jdbc.enabled", "false")
            .overrideConfigKey("quarkus.openid-ssf.receiver.transmitter-issuer", Transmitters.ISSUER)
            .overrideConfigKey("quarkus.openid-ssf.receiver.transmitter-access-token", Transmitters.TOKEN)
            .overrideConfigKey("quarkus.openid-ssf.receiver.stream-management", "RECEIVER")
            .overrideConfigKey("quarkus.openid-ssf.receiver.delivery-method", "PUSH")
            .overrideConfigKey("quarkus.openid-ssf.receiver.push.delivery-endpoint-url",
                    "http://localhost:8081/ssf/push")
            .overrideConfigKey("quarkus.openid-ssf.receiver.push.expected-auth-header", "Bearer push-secret")
            .overrideConfigKey("quarkus.openid-ssf.receiver.events-requested", "CaepSessionRevoked");

    @Inject
    SsfTransmitter transmitter;

    @Inject
    SsfTransmitters receiverTransmitters;

    @Inject
    Captured captured;

    @Test
    @DisplayName("The receiver extension registers its stream at the transmitter extension and is pushed an event")
    void pushedToTheReceiverOfTheSameApplication() {
        SsfStreamRegistrar registrar = receiverTransmitters.primary().orElseThrow().getStreamRegistrar();
        Awaitility.await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertEquals(
                SsfStreamRegistrar.State.REGISTERED, registrar.getState(), () -> registrar.getLastError()));

        transmitter.publish(SsfCaepEvent.builder(Transmitters.EVENT_TYPE).reasonAdmin("en", "Logged out").build(),
                SsfSubject.issSub("https://idp.example", "user-1"));

        Awaitility.await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertEquals(1, captured.events().size()));
        SsfEventContext event = captured.events().get(0);
        assertEquals(Transmitters.ISSUER, event.eventToken().iss());
        assertEquals("user-1", event.subject().identifier().claim("sub"));
    }

    @ApplicationScoped
    public static class Captured implements SsfEventHandler {

        private final List<SsfEventContext> events = new CopyOnWriteArrayList<>();

        /** Through the client proxy, which has no state of its own. */
        List<SsfEventContext> events() {
            return events;
        }

        @Override
        public void handle(SsfEventContext eventContext) {
            if (eventContext.hasEvent("CaepSessionRevoked")) {
                events.add(eventContext);
            }
        }
    }
}
