package io.quarkiverse.ssf.transmitter.conformance;

import java.util.Map;

import org.easyssf.test.conformance.ConformanceSuite;
import org.easyssf.test.conformance.transmitter.AbstractTransmitterConformanceTest;

import io.quarkus.test.common.QuarkusTestResourceLifecycleManager;

/**
 * Starts the OpenID conformance suite with Testcontainers before the transmitter under
 * test and tells the transmitter what depends on it: the issuer, which has the host the
 * suite reaches the Docker host under, the port it listens on with TLS, and the
 * certificate of the suite, which the pushes trust through the TLS registry. The suite is
 * a singleton the plan tests share; it is stopped with the JVM.
 */
public class ConformanceSuiteResource implements QuarkusTestResourceLifecycleManager {

    static final String ACCESS_TOKEN = "quarkus-transmitter-access-token";

    static String issuer(ConformanceSuite suite) {
        return "https://" + suite.systemUnderTestHost() + ":" + AbstractTransmitterConformanceTest.transmitterPort();
    }

    @Override
    public Map<String, String> start() {
        ConformanceSuite suite = ConformanceSuite.instance();
        return Map.of(
                "quarkus.http.test-ssl-port", String.valueOf(AbstractTransmitterConformanceTest.transmitterPort()),
                "quarkus.tls.conformance-suite.trust-store.pem.certs", suite.certificateFile().toString(),
                "quarkus.openid-ssf.transmitter.issuer", issuer(suite),
                "quarkus.openid-ssf.transmitter.receivers.conformance-suite.access-token", ACCESS_TOKEN);
    }

    @Override
    public void stop() {
        // the suite is shared by the plan tests and stopped with the JVM
    }
}
