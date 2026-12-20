package io.quarkiverse.ssf.receiver.deployment;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.greaterThan;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.security.interfaces.RSAPublicKey;
import java.util.Base64;

import jakarta.inject.Inject;

import org.easyssf.receiver.event.SsfEventHandler;
import org.easyssf.receiver.transmitter.SsfTransmitters;
import org.easyssf.test.TestTransmitter;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import com.nimbusds.jose.jwk.RSAKey;

import io.quarkus.test.QuarkusUnitTest;

/**
 * {@code oauth2.client-auth-method=private-key-jwt}: the receiver authenticates at the
 * token endpoint with a JWT it signs with the key of
 * {@code oauth2.private-key-jwt.private-key}, a PEM file here. The transmitter verifies
 * the assertion with the public key and takes each assertion only once.
 */
public class PrivateKeyJwtClientAuthTest {

    private static final String KEY_FILE_PROPERTY = "test.ssf.private-key-file";

    @RegisterExtension
    static final QuarkusUnitTest TEST = ClientAuthScenario.configure(new QuarkusUnitTest()
            .setArchiveProducer(
                    () -> TestTransmitters.archive(ClientAuthScenario.class, ClientAuthScenario.RecordingHandler.class))
            .setBeforeAllCustomizer(PrivateKeyJwtClientAuthTest::startTransmitter)
            .setAfterAllCustomizer(() -> {
                TestTransmitters.stop();
                System.clearProperty(KEY_FILE_PROPERTY);
            }))
            .overrideConfigKey("quarkus.openid-ssf.receiver.oauth2.client-id", TestTransmitter.CLIENT_ID)
            .overrideConfigKey("quarkus.openid-ssf.receiver.oauth2.client-auth-method", "private-key-jwt")
            .overrideConfigKey("quarkus.openid-ssf.receiver.oauth2.private-key-jwt.private-key",
                    TestTransmitters.ref(KEY_FILE_PROPERTY))
            .overrideConfigKey("quarkus.openid-ssf.receiver.oauth2.private-key-jwt.key-id", "receiver-key");

    @Inject
    SsfTransmitters transmitters;

    @Inject
    SsfEventHandler handler;

    private static void startTransmitter() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            KeyPair keyPair = generator.generateKeyPair();
            Path keyFile = Files.createTempFile("ssf-receiver", ".key");
            keyFile.toFile().deleteOnExit();
            Files.writeString(keyFile, "-----BEGIN PRIVATE KEY-----\n"
                    + Base64.getMimeEncoder(64, new byte[] { '\n' }).encodeToString(keyPair.getPrivate().getEncoded())
                    + "\n-----END PRIVATE KEY-----\n");
            System.setProperty(KEY_FILE_PROPERTY, keyFile.toString());
            TestTransmitters.start().requirePrivateKeyJwt(
                    new RSAKey.Builder((RSAPublicKey) keyPair.getPublic()).keyID("receiver-key").build());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    @DisplayName("The receiver registers its stream and polls with a token it got for its signed assertion")
    void registersItsStreamAndPolls() {
        var receiver = transmitters.primary().orElseThrow();
        ClientAuthScenario.awaitStream(receiver);
        ClientAuthScenario.deliver(receiver, handler, "session-1");

        // a token that is no longer valid is replaced with one for a new assertion: the
        // transmitter takes an assertion only once
        TestTransmitter transmitter = TestTransmitters.current();
        int tokenRequests = transmitter.tokenRequests();
        transmitter.expireAccessTokens();
        ClientAuthScenario.deliver(receiver, handler, "session-2");
        assertThat(transmitter.tokenRequests(), greaterThan(tokenRequests));
        ClientAuthScenario.assertNoClientAuthenticationFailures();
    }
}
