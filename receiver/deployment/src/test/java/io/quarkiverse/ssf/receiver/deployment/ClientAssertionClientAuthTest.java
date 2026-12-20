package io.quarkiverse.ssf.receiver.deployment;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.greaterThan;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;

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
 * {@code oauth2.client-auth-method=client-assertion}: the receiver authenticates at the
 * token endpoint with a JWT of the platform it runs on (RFC 7523, section 2.2), here the
 * projected service account token of a Kubernetes pod in
 * {@code oauth2.client-assertion.file}, without a client id. The file is read with every
 * token request, so a token the platform replaced is picked up.
 */
public class ClientAssertionClientAuthTest {

    private static final String CLUSTER = "https://kubernetes.default.svc.cluster.local";

    private static final String SERVICE_ACCOUNT = "system:serviceaccount:apps:ssf-receiver";

    private static final String TOKEN_FILE_PROPERTY = "test.ssf.client-assertion-file";

    @RegisterExtension
    static final QuarkusUnitTest TEST = ClientAuthScenario.configure(new QuarkusUnitTest()
            .setArchiveProducer(
                    () -> TestTransmitters.archive(ClientAuthScenario.class, ClientAuthScenario.RecordingHandler.class))
            .setBeforeAllCustomizer(() -> {
                try {
                    Path directory = Files.createTempDirectory("ssf-client-assertion");
                    System.setProperty(TOKEN_FILE_PROPERTY, directory.resolve("token").toString());
                    TestTransmitters.start();
                    projectToken(TestTransmitter.generateKey(2048, "cluster-key-1"));
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            })
            .setAfterAllCustomizer(() -> {
                TestTransmitters.stop();
                System.clearProperty(TOKEN_FILE_PROPERTY);
            }))
            .overrideConfigKey("quarkus.openid-ssf.receiver.oauth2.client-auth-method", "client-assertion")
            .overrideConfigKey("quarkus.openid-ssf.receiver.oauth2.client-assertion.file",
                    TestTransmitters.ref(TOKEN_FILE_PROPERTY));

    @Inject
    SsfTransmitters transmitters;

    @Inject
    SsfEventHandler handler;

    /**
     * What the cluster and the kubelet do: the transmitter trusts the key of the cluster,
     * and the token of the service account is in the file.
     */
    private static void projectToken(RSAKey clusterKey) throws IOException {
        TestTransmitter transmitter = TestTransmitters.current();
        transmitter.requireClientAssertion(CLUSTER, SERVICE_ACCOUNT, clusterKey.toPublicJWK());
        Path tokenFile = Path.of(System.getProperty(TOKEN_FILE_PROPERTY));
        // written beside the file and moved over it, as the receiver may read meanwhile
        Path written = Files.writeString(tokenFile.resolveSibling("token.new"),
                transmitter.signClientAssertion(clusterKey, CLUSTER, SERVICE_ACCOUNT, Instant.now().plusSeconds(600)));
        Files.move(written, tokenFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    @Test
    @DisplayName("The receiver registers its stream and polls with a token it got for the token of the platform")
    void registersItsStreamAndPolls() throws IOException {
        var receiver = transmitters.primary().orElseThrow();
        ClientAuthScenario.awaitStream(receiver);
        ClientAuthScenario.deliver(receiver, handler, "session-1");
        ClientAuthScenario.assertNoClientAuthenticationFailures();

        // the cluster signs with a new key and the kubelet replaces the token in the file:
        // the next token request reads it from there, the one read before would be refused
        TestTransmitter transmitter = TestTransmitters.current();
        int tokenRequests = transmitter.tokenRequests();
        projectToken(TestTransmitter.generateKey(2048, "cluster-key-2"));
        transmitter.expireAccessTokens();
        ClientAuthScenario.deliver(receiver, handler, "session-2");
        assertThat(transmitter.tokenRequests(), greaterThan(tokenRequests));
        ClientAuthScenario.assertNoClientAuthenticationFailures();
    }
}
