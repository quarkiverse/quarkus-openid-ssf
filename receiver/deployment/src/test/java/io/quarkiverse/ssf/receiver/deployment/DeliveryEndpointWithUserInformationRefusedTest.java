package io.quarkiverse.ssf.receiver.deployment;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.fail;

import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.spec.JavaArchive;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkus.test.QuarkusUnitTest;

/**
 * A push is authorized with the {@code authorization_header} of the stream, not with a
 * password in the URL: a {@code push.delivery-endpoint-url} with user information fails
 * the start, naming the property and not the URL.
 */
public class DeliveryEndpointWithUserInformationRefusedTest {

    @RegisterExtension
    static final QuarkusUnitTest TEST = new QuarkusUnitTest()
            .setArchiveProducer(() -> ShrinkWrap.create(JavaArchive.class))
            .overrideConfigKey("quarkus.openid-ssf.receiver.transmitter-issuer", "https://idp.example/realms/test")
            .overrideConfigKey("quarkus.openid-ssf.receiver.expected-audience", "https://receiver.example")
            .overrideConfigKey("quarkus.openid-ssf.receiver.stream-management", "RECEIVER")
            .overrideConfigKey("quarkus.openid-ssf.receiver.events-requested", "CaepSessionRevoked")
            .overrideConfigKey("quarkus.openid-ssf.receiver.transmitter-access-token", "token")
            .overrideConfigKey("quarkus.openid-ssf.receiver.push.delivery-endpoint-url",
                    "https://user:s3cret@receiver.example/ssf/push")
            .assertException(failure -> {
                String messages = "";
                for (Throwable t = failure; t != null; t = t.getCause()) {
                    messages += t.getMessage() + "\n";
                }
                assertThat(messages, containsString("quarkus.openid-ssf.receiver.push.delivery-endpoint-url"));
                assertThat(messages, containsString("must not have user information"));
                assertThat(messages, not(containsString("s3cret")));
            });

    @Test
    @DisplayName("push.delivery-endpoint-url with user information -> the start fails without showing it")
    void startRefused() {
        fail("the application must not start");
    }
}
