package io.quarkiverse.ssf.transmitter.example.relay;

import java.util.Map;

import org.easyssf.core.event.SsfSubjectIdentifiers;
import org.easyssf.test.TestTransmitter;

import io.quarkus.test.common.QuarkusTestResourceLifecycleManager;

/**
 * Starts easyssf's test transmitter before the application and makes it the upstream
 * transmitter of the relay. A signed SET of it is handed to the test through a system
 * property, as the test methods of a {@code @QuarkusTest} cannot share objects with this
 * class.
 */
public class TestTransmitterResource implements QuarkusTestResourceLifecycleManager {

    static final String PROP_SET = "test.ssf.set";

    static final String PROP_ISSUER = "test.ssf.issuer";

    private TestTransmitter transmitter;

    @Override
    public Map<String, String> start() {
        transmitter = new TestTransmitter();
        System.setProperty(PROP_SET, transmitter.set("CaepSessionRevoked",
                SsfSubjectIdentifiers.issSub(transmitter.issuer(), "alice")));
        System.setProperty(PROP_ISSUER, transmitter.issuer());
        return Map.of(
                "quarkus.openid-ssf.receiver.transmitter-issuer", transmitter.issuer(),
                "quarkus.openid-ssf.receiver.transmitter-access-token", TestTransmitter.ACCESS_TOKEN,
                "quarkus.openid-ssf.receiver.expected-audience", TestTransmitter.AUDIENCE,
                "quarkus.openid-ssf.receiver.push.delivery-endpoint-url", "http://localhost:29004/ssf/push",
                "quarkus.openid-ssf.receiver.receiver-managed.delete-on-shutdown", "true");
    }

    @Override
    public void stop() {
        if (transmitter != null) {
            transmitter.close();
        }
        System.clearProperty(PROP_SET);
        System.clearProperty(PROP_ISSUER);
    }
}
