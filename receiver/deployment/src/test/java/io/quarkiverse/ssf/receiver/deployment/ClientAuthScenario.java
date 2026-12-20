package io.quarkiverse.ssf.receiver.deployment;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import jakarta.inject.Singleton;

import org.awaitility.Awaitility;
import org.easyssf.core.event.SsfSubjectIdentifiers;
import org.easyssf.receiver.event.SsfEventContext;
import org.easyssf.receiver.event.SsfEventHandler;
import org.easyssf.receiver.transmitter.SsfTransmitter;
import org.easyssf.test.TestTransmitter;

import com.nimbusds.jwt.JWTClaimsSet;

/**
 * What the tests of the client authentication methods share: a receiver that manages its
 * stream and polls, so that the token of the method is used from the stream registration
 * to an acknowledged SET.
 */
final class ClientAuthScenario {

    private ClientAuthScenario() {
    }

    /** The configuration of the receiver but for its client authentication. */
    static io.quarkus.test.QuarkusUnitTest configure(io.quarkus.test.QuarkusUnitTest test) {
        return test
                .overrideConfigKey("quarkus.openid-ssf.receiver.transmitter-issuer",
                        TestTransmitters.ref(TestTransmitters.issuerProperty(TestTransmitters.DEFAULT)))
                .overrideConfigKey("quarkus.openid-ssf.receiver.stream-management", "RECEIVER")
                .overrideConfigKey("quarkus.openid-ssf.receiver.events-requested", "CaepSessionRevoked")
                .overrideConfigKey("quarkus.openid-ssf.receiver.delivery-method", "POLL")
                .overrideConfigKey("quarkus.openid-ssf.receiver.poll.interval", "100ms")
                .overrideConfigKey("quarkus.openid-ssf.receiver.jdbc.enabled", "false")
                .overrideConfigKey("quarkus.openid-ssf.receiver.oauth2.token-endpoint",
                        TestTransmitters.ref(TestTransmitters.tokenUriProperty(TestTransmitters.DEFAULT)));
    }

    /** Waits for the stream the receiver registers with its first token. */
    static void awaitStream(SsfTransmitter transmitter) {
        TestTransmitters.awaitRegistered(transmitter);
        assertThat(TestTransmitters.current().streams(), hasSize(1));
    }

    /**
     * Queues a SET for the stream of the receiver and waits until the receiver handled
     * and acknowledged it.
     */
    static void deliver(SsfTransmitter receiver, SsfEventHandler handler, String sessionId) {
        TestTransmitter transmitter = TestTransmitters.current();
        JWTClaimsSet set = transmitter.setClaims("CaepSessionRevoked", SsfSubjectIdentifiers.opaque(sessionId))
                .audience(receiver.getReceiverStream().getAudience())
                .build();
        transmitter.queueSet(transmitter.signSet(set));
        Awaitility.await().atMost(Duration.ofSeconds(10)).pollInterval(Duration.ofMillis(50))
                .until(() -> transmitter.acknowledgedSets().contains(set.getJWTID()));
        assertThat(((RecordingHandler) handler).handled, hasItem(sessionId));
    }

    static void assertNoClientAuthenticationFailures() {
        assertThat(TestTransmitters.current().clientAuthenticationFailures(), empty());
    }

    @Singleton
    public static class RecordingHandler implements SsfEventHandler {
        final List<String> handled = new CopyOnWriteArrayList<>();

        @Override
        public void handle(SsfEventContext eventContext) {
            handled.add(eventContext.subjectFor("CaepSessionRevoked").opaqueId());
        }
    }
}
