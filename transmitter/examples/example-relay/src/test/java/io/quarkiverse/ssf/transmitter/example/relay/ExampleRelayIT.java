package io.quarkiverse.ssf.transmitter.example.relay;

import io.quarkus.test.junit.QuarkusIntegrationTest;

/**
 * {@link ExampleRelayTest} against the packaged application, the native binary with
 * {@code -Pnative}: where the signing and the JSON support shaded in Nimbus and the virtual
 * threads of easyssf-transmitter are exercised under GraalVM.
 */
@QuarkusIntegrationTest
public class ExampleRelayIT extends ExampleRelayTest {
}
