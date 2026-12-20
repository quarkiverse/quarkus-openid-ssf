package io.quarkiverse.ssf.receiver.deployment;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.startsWith;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

import jakarta.inject.Inject;

import org.easyssf.receiver.event.SsfEventHandler;
import org.easyssf.receiver.transmitter.SsfTransmitters;
import org.easyssf.test.TestTlsIdentity;
import org.easyssf.test.TestTransmitter;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkus.test.QuarkusUnitTest;

/**
 * {@code oauth2.client-auth-method=tls-client-auth} (OAuth 2.0 Mutual-TLS Client
 * Authentication, RFC 8705) with the TLS configuration of
 * {@code http.tls-configuration-name}. The transmitter serves over TLS, issues the token
 * to the certificate of the handshake and accepts it only with that certificate: the
 * token request, the stream management and the long poll all have to present it.
 */
public class MutualTlsClientAuthTest {

    private static final String KEY_STORE_PROPERTY = "test.ssf.tls.key-store";

    private static final String TRUST_STORE_PROPERTY = "test.ssf.tls.trust-store";

    @RegisterExtension
    static final QuarkusUnitTest TEST = ClientAuthScenario.configure(new QuarkusUnitTest()
            .setArchiveProducer(
                    () -> TestTransmitters.archive(ClientAuthScenario.class, ClientAuthScenario.RecordingHandler.class))
            .setBeforeAllCustomizer(() -> {
                try {
                    Path directory = Files.createTempDirectory("ssf-mutual-tls");
                    TestTlsIdentity transmitterIdentity = TestTlsIdentity.create(directory, "transmitter");
                    TestTlsIdentity receiverIdentity = TestTlsIdentity.create(directory, "receiver");
                    Path trustStore = TestTlsIdentity.writeTrustStore(directory.resolve("truststore.p12"),
                            transmitterIdentity);
                    System.setProperty(KEY_STORE_PROPERTY, receiverIdentity.keyStoreFile().toString());
                    System.setProperty(TRUST_STORE_PROPERTY, trustStore.toString());
                    TestTransmitter transmitter = TestTransmitters.start(TestTransmitters.DEFAULT, new TestTransmitter(
                            TestTransmitter.MetadataLocation.SSF, transmitterIdentity.sslContext(receiverIdentity)));
                    transmitter.requireClientCertificate(receiverIdentity.certificate());
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            })
            .setAfterAllCustomizer(() -> {
                TestTransmitters.stop();
                System.clearProperty(KEY_STORE_PROPERTY);
                System.clearProperty(TRUST_STORE_PROPERTY);
            }))
            .overrideConfigKey("quarkus.openid-ssf.receiver.poll.long-polling", "true")
            .overrideConfigKey("quarkus.openid-ssf.receiver.poll.long-polling-hold", "1s")
            .overrideConfigKey("quarkus.openid-ssf.receiver.oauth2.client-id", TestTransmitter.CLIENT_ID)
            .overrideConfigKey("quarkus.openid-ssf.receiver.oauth2.client-auth-method", "tls-client-auth")
            .overrideConfigKey("quarkus.openid-ssf.receiver.http.tls-configuration-name", "receiver")
            .overrideConfigKey("quarkus.tls.receiver.key-store.p12.path", TestTransmitters.ref(KEY_STORE_PROPERTY))
            .overrideConfigKey("quarkus.tls.receiver.key-store.p12.password", TestTlsIdentity.PASSWORD)
            .overrideConfigKey("quarkus.tls.receiver.trust-store.p12.path", TestTransmitters.ref(TRUST_STORE_PROPERTY))
            .overrideConfigKey("quarkus.tls.receiver.trust-store.p12.password", TestTlsIdentity.PASSWORD);

    @Inject
    SsfTransmitters transmitters;

    @Inject
    SsfEventHandler handler;

    @Test
    @DisplayName("The receiver registers its stream and long polls with a token bound to its certificate")
    void registersItsStreamAndLongPolls() {
        TestTransmitter transmitter = TestTransmitters.current();
        assertThat(transmitter.issuer(), startsWith("https://"));
        var receiver = transmitters.primary().orElseThrow();
        ClientAuthScenario.awaitStream(receiver);

        // held by the transmitter until the SET is queued
        transmitter.setLongPollHold(Duration.ofSeconds(1));
        ClientAuthScenario.deliver(receiver, handler, "session-1");

        assertThat(transmitter.tokenRequests(), equalTo(1));
        // neither the token request nor a request with the token came without the certificate
        ClientAuthScenario.assertNoClientAuthenticationFailures();
    }
}
