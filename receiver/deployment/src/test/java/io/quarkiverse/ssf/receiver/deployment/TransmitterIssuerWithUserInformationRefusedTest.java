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
 * Nothing of SSF logs in with a password in a URL: a {@code transmitter-issuer} with user
 * information fails the start, naming the property and not the issuer.
 */
public class TransmitterIssuerWithUserInformationRefusedTest {

    @RegisterExtension
    static final QuarkusUnitTest TEST = new QuarkusUnitTest()
            .setArchiveProducer(() -> ShrinkWrap.create(JavaArchive.class))
            .overrideConfigKey("quarkus.openid-ssf.receiver.transmitter-issuer", "https://user:s3cret@idp.example/realms/test")
            .overrideConfigKey("quarkus.openid-ssf.receiver.expected-audience", "https://receiver.example")
            .assertException(failure -> {
                String messages = "";
                for (Throwable t = failure; t != null; t = t.getCause()) {
                    messages += t.getMessage() + "\n";
                }
                assertThat(messages, containsString("quarkus.openid-ssf.receiver.transmitter-issuer"));
                assertThat(messages, containsString("must not have user information"));
                assertThat(messages, not(containsString("s3cret")));
            });

    @Test
    @DisplayName("transmitter-issuer with user information -> the start fails without showing it")
    void startRefused() {
        fail("the application must not start");
    }
}
