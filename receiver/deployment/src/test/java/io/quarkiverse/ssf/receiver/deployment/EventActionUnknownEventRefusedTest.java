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
 * A key of {@code event-actions} that is neither an alias nor the URI of an event type
 * fails the start, naming the property.
 */
public class EventActionUnknownEventRefusedTest {

    @RegisterExtension
    static final QuarkusUnitTest TEST = new QuarkusUnitTest()
            .setArchiveProducer(() -> ShrinkWrap.create(JavaArchive.class))
            .overrideConfigKey("quarkus.openid-ssf.receiver.transmitter-issuer", "https://idp.example/realms/test")
            .overrideConfigKey("quarkus.openid-ssf.receiver.expected-audience", "https://receiver.example")
            .overrideConfigKey("quarkus.openid-ssf.receiver.stream-management", "TRANSMITTER")
            .overrideConfigKey("quarkus.openid-ssf.receiver.transmitter-access-token", "token")
            .overrideConfigKey("quarkus.openid-ssf.receiver.event-actions.NoSuchEvent", "log")
            .assertException(failure -> {
                String messages = "";
                for (Throwable t = failure; t != null; t = t.getCause()) {
                    messages += t.getMessage() + "\n";
                }
                assertThat(messages, containsString("quarkus.openid-ssf.receiver.event-actions.NoSuchEvent"));
                assertThat(messages, containsString("is no event type"));
            });

    @Test
    @DisplayName("event-actions for a name that is no event type -> the start fails naming the property")
    void startRefused() {
        fail("the application must not start");
    }
}
