package io.quarkiverse.ssf.receiver.deployment;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.fail;

import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.spec.JavaArchive;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkus.test.QuarkusUnitTest;

/**
 * An age limit for a name that is no event type, family or namespace would be a limit for
 * nothing: the start fails, naming the property.
 */
public class SetMaxAgeUnknownEventRefusedTest {

    @RegisterExtension
    static final QuarkusUnitTest TEST = new QuarkusUnitTest()
            .setArchiveProducer(() -> ShrinkWrap.create(JavaArchive.class))
            .overrideConfigKey("quarkus.openid-ssf.receiver.transmitter-issuer", "https://idp.example/realms/test")
            .overrideConfigKey("quarkus.openid-ssf.receiver.expected-audience", "https://receiver.example")
            .overrideConfigKey("quarkus.openid-ssf.receiver.stream-management", "TRANSMITTER")
            .overrideConfigKey("quarkus.openid-ssf.receiver.set-validation.event-max-age.CaepSesionRevoked", "5m")
            .assertException(failure -> {
                String messages = "";
                for (Throwable t = failure; t != null; t = t.getCause()) {
                    messages += t.getMessage() + "\n";
                }
                assertThat(messages,
                        containsString("quarkus.openid-ssf.receiver.set-validation.event-max-age.\"CaepSesionRevoked\""));
                assertThat(messages, containsString("is no event type"));
            });

    @Test
    @DisplayName("event-max-age for a name that is no event type -> the start fails naming the property")
    void startRefused() {
        fail("the application must not start");
    }
}
