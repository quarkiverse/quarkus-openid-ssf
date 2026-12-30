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
 * An event type mapped to an action nobody has fails the start, naming the property and
 * the actions there are. The actions for sessions of the Spring Boot starter of easyssf
 * are none of the extension: an application has them as beans or not at all.
 */
public class EventActionUnknownRefusedTest {

    @RegisterExtension
    static final QuarkusUnitTest TEST = new QuarkusUnitTest()
            .setArchiveProducer(() -> ShrinkWrap.create(JavaArchive.class))
            .overrideConfigKey("quarkus.openid-ssf.receiver.transmitter-issuer", "https://idp.example/realms/test")
            .overrideConfigKey("quarkus.openid-ssf.receiver.expected-audience", "https://receiver.example")
            .overrideConfigKey("quarkus.openid-ssf.receiver.stream-management", "TRANSMITTER")
            .overrideConfigKey("quarkus.openid-ssf.receiver.transmitter-access-token", "token")
            .overrideConfigKey("quarkus.openid-ssf.receiver.event-actions.CaepSessionRevoked", "terminate-session")
            .assertException(failure -> {
                String messages = "";
                for (Throwable t = failure; t != null; t = t.getCause()) {
                    messages += t.getMessage() + "\n";
                }
                assertThat(messages, containsString(
                        "quarkus.openid-ssf.receiver.event-actions.CaepSessionRevoked=terminate-session"));
                assertThat(messages, containsString("Known are [ignore, log]"));
                assertThat(messages, containsString("SsfEventAction bean"));
            });

    @Test
    @DisplayName("event-actions with the name of no action -> the start fails naming the property and the known actions")
    void startRefused() {
        fail("the application must not start");
    }
}
