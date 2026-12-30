package io.quarkiverse.ssf.receiver.deployment;

import static io.restassured.RestAssured.given;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.instanceOf;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;

import org.easyssf.core.event.SsfEvent;
import org.easyssf.core.event.SsfEventTypes;
import org.easyssf.core.event.SsfSubjectIdentifiers;
import org.easyssf.receiver.event.SsfEventAction;
import org.easyssf.receiver.event.SsfEventContext;
import org.easyssf.receiver.event.SsfEventHandler;
import org.easyssf.test.TestTransmitter;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkiverse.ssf.receiver.runtime.event.LoggingSsfEventHandler;
import io.quarkus.test.QuarkusUnitTest;
import io.restassured.RestAssured;
import io.restassured.config.EncoderConfig;
import io.restassured.http.ContentType;

/**
 * {@code event-actions} maps event types to actions by name: an {@link SsfEventAction}
 * bean of the application, the built-in {@code log}, or {@code ignore}. An alias is
 * found whatever its case is and the name of an action is put into lower case with
 * hyphens, as an environment variable keeps neither.
 */
public class EventActionsTest {

    @RegisterExtension
    static final QuarkusUnitTest TEST = new QuarkusUnitTest()
            .setArchiveProducer(() -> TestTransmitters.archive(AuditTrail.class))
            .setBeforeAllCustomizer(() -> TestTransmitters.addPushStream(TestTransmitters.DEFAULT, TestTransmitters.start()))
            .setAfterAllCustomizer(TestTransmitters::stop)
            .overrideConfigKey("quarkus.openid-ssf.receiver.transmitter-issuer",
                    TestTransmitters.ref(TestTransmitters.issuerProperty(TestTransmitters.DEFAULT)))
            .overrideConfigKey("quarkus.openid-ssf.receiver.expected-audience", TestTransmitter.AUDIENCE)
            .overrideConfigKey("quarkus.openid-ssf.receiver.stream-management", "TRANSMITTER")
            .overrideConfigKey("quarkus.openid-ssf.receiver.stream-id",
                    TestTransmitters.ref(TestTransmitters.streamIdProperty(TestTransmitters.DEFAULT)))
            .overrideConfigKey("quarkus.openid-ssf.receiver.delivery-method", "PUSH")
            .overrideConfigKey("quarkus.openid-ssf.receiver.transmitter-access-token", TestTransmitter.ACCESS_TOKEN)
            .overrideConfigKey("quarkus.openid-ssf.receiver.event-actions.CaepSessionRevoked", "audit-trail")
            // as an environment variable would have it
            .overrideConfigKey("quarkus.openid-ssf.receiver.event-actions.RISCACCOUNTDISABLED", "AUDIT_TRAIL")
            .overrideConfigKey("quarkus.openid-ssf.receiver.event-actions.CaepCredentialChange", "log")
            .overrideConfigKey("quarkus.openid-ssf.receiver.event-actions.RiscAccountEnabled", "ignore");

    @Inject
    AuditTrail audit;

    @Inject
    SsfEventHandler handler;

    @BeforeAll
    static void registerSeceventEncoder() {
        RestAssured.config = RestAssured.config().encoderConfig(
                EncoderConfig.encoderConfig().encodeContentTypeAs("application/secevent+jwt", ContentType.TEXT));
    }

    @BeforeEach
    void clear() {
        audit.applied.clear();
    }

    private static void push(String eventType) {
        Map<String, Object> subject = SsfSubjectIdentifiers.issSub("https://idp.example", "alice");
        given().header("Content-Type", "application/secevent+jwt").body(TestTransmitters.current().set(eventType, subject))
                .when().post("/ssf/push").then().statusCode(202);
    }

    @Test
    @DisplayName("An event is given to the action bean its type is mapped to, by alias in any case")
    void actionOfTheApplication() {
        push("CaepSessionRevoked");
        push("RiscAccountDisabled");
        assertEquals(List.of(SsfEventTypes.resolve("CaepSessionRevoked") + " alice",
                SsfEventTypes.resolve("RiscAccountDisabled") + " alice"), audit.applied);
    }

    @Test
    @DisplayName("log and ignore are known without a bean and leave the actions of the application alone")
    void logAndIgnore() {
        push("CaepCredentialChange");
        push("RiscAccountEnabled");
        assertEquals(List.of(), audit.applied);
    }

    @Test
    @DisplayName("The handler of the actions is no SsfEventHandler bean: the default handler stays")
    void defaultHandlerStays() {
        assertThat(handler, instanceOf(LoggingSsfEventHandler.class));
    }

    @Singleton
    public static class AuditTrail implements SsfEventAction {

        final List<String> applied = new CopyOnWriteArrayList<>();

        @Override
        public String name() {
            return "audit-trail";
        }

        @Override
        public void apply(SsfEvent event, SsfEventContext eventContext) {
            applied.add(event.eventType() + " " + eventContext.subjectFor(event.eventType()).userIdentifier().value());
        }
    }
}
