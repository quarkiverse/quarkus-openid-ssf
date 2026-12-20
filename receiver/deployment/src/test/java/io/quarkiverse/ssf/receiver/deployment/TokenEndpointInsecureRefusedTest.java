package io.quarkiverse.ssf.receiver.deployment;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.fail;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkus.test.QuarkusUnitTest;

/**
 * {@code oauth2.token-endpoint} is held to the URI policy of the transmitter, as the
 * client secret or assertion is sent there: plain {@code http} on a host other than a
 * loopback address fails the start unless {@code allow-insecure-http} is set.
 */
public class TokenEndpointInsecureRefusedTest {

    @RegisterExtension
    static final QuarkusUnitTest TEST = new QuarkusUnitTest()
            .setArchiveProducer(() -> TestTransmitters.archive())
            .overrideConfigKey("quarkus.openid-ssf.receiver.transmitter-issuer", "https://idp.example/realms/test")
            .overrideConfigKey("quarkus.openid-ssf.receiver.expected-audience", "https://receiver.example")
            .overrideConfigKey("quarkus.openid-ssf.receiver.stream-management", "TRANSMITTER")
            .overrideConfigKey("quarkus.openid-ssf.receiver.oauth2.token-endpoint", "http://idp.example/realms/test/token")
            .overrideConfigKey("quarkus.openid-ssf.receiver.oauth2.client-id", "receiver")
            .overrideConfigKey("quarkus.openid-ssf.receiver.oauth2.client-secret", "secret")
            .assertException(failure -> {
                String messages = "";
                for (Throwable t = failure; t != null; t = t.getCause()) {
                    messages += t.getMessage() + "\n";
                }
                assertThat(messages, containsString("quarkus.openid-ssf.receiver.oauth2.token-endpoint"));
                assertThat(messages, containsString("http://idp.example/realms/test/token"));
            });

    @Test
    @DisplayName("oauth2.token-endpoint with plain http on a remote host -> the start fails naming the property")
    void startRefused() {
        fail("the application must not start");
    }
}
