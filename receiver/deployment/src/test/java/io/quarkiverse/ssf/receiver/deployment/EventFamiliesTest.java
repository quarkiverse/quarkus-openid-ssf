package io.quarkiverse.ssf.receiver.deployment;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;

import org.easyssf.core.event.SsfEventFamily;
import org.easyssf.core.event.SsfEventTypes;
import org.easyssf.core.event.SsfSubjectIdentifiers;
import org.easyssf.test.TestTransmitter;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkus.test.QuarkusUnitTest;
import io.restassured.RestAssured;
import io.restassured.config.EncoderConfig;
import io.restassured.http.ContentType;
import io.restassured.response.ValidatableResponse;

/**
 * {@code quarkus.openid-ssf.event-families} names the event types of an application together, by what their
 * URIs start with: such a family is registered with easyssf and can be named where
 * {@code caep} or {@code risc} can, here in {@code set-validation.event-max-age}.
 */
public class EventFamiliesTest {

    private static final String NAMESPACE = "https://events.acme.example/";

    @RegisterExtension
    static final QuarkusUnitTest TEST = new QuarkusUnitTest()
            .setArchiveProducer(() -> TestTransmitters.archive())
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
            .overrideConfigKey("quarkus.openid-ssf.event-families.acme", NAMESPACE)
            .overrideConfigKey("quarkus.openid-ssf.event-aliases.AcmeLogin", NAMESPACE + "login")
            // a family that names its event types: each gets an alias, and the family stands for them
            .overrideConfigKey("quarkus.openid-ssf.event-families.shop.namespace", "https://events.shop.example/")
            .overrideConfigKey("quarkus.openid-ssf.event-families.shop.event-types", "order-placed,order-cancelled")
            // the place of the aliases until 0.10.0, which still holds
            .overrideConfigKey("quarkus.openid-ssf.receiver.event-aliases.AcmeLogout", NAMESPACE + "logout")
            .overrideConfigKey("quarkus.openid-ssf.receiver.set-validation.max-age", "1h")
            .overrideConfigKey("quarkus.openid-ssf.receiver.set-validation.event-max-age.acme", "1m");

    @BeforeAll
    static void registerSeceventEncoder() {
        RestAssured.config = RestAssured.config().encoderConfig(
                EncoderConfig.encoderConfig().encodeContentTypeAs("application/secevent+jwt", ContentType.TEXT));
    }

    private static ValidatableResponse push(String eventType, long secondsAgo) {
        Map<String, Object> subject = SsfSubjectIdentifiers.issSub("https://idp.example", "alice");
        String set = TestTransmitters.current().signSet(TestTransmitters.current().setClaims(eventType, subject)
                .issueTime(Date.from(Instant.now().minusSeconds(secondsAgo))).build());
        return given().header("Content-Type", "application/secevent+jwt").body(set).when().post("/ssf/push").then();
    }

    @Test
    @DisplayName("The family of the configuration is registered, with the event types an alias names")
    void registered() {
        SsfEventFamily acme = SsfEventFamily.named("ACME");
        assertEquals(NAMESPACE, acme.namespace());
        assertFalse(acme.isBuiltIn());
        assertEquals(acme, SsfEventFamily.of(NAMESPACE + "login"));
        assertEquals(List.of(NAMESPACE + "login", NAMESPACE + "logout"), SsfEventTypes.eventTypes(acme));
        assertEquals(NAMESPACE + "logout", SsfEventTypes.resolve("AcmeLogout"));
    }

    @Test
    @DisplayName("A family with event-types gives each an alias and stands for all of them in a list")
    void eventTypesOfTheFamily() {
        assertEquals("https://events.shop.example/order-placed", SsfEventTypes.resolve("ShopOrderPlaced"));
        // the event types of a registered family come sorted
        assertEquals(List.of("https://events.shop.example/order-cancelled", "https://events.shop.example/order-placed",
                SsfEventTypes.resolve("CaepSessionRevoked")),
                SsfEventTypes.resolveAll(List.of("shop", "CaepSessionRevoked")));
    }

    @Test
    @DisplayName("event-max-age by the name of the family holds for its event types and no others")
    void maxAgeOfTheFamily() {
        push("AcmeLogin", 30).statusCode(202);
        push("AcmeLogin", 5 * 60).statusCode(400).body("err", equalTo("invalid_request"));
        push("CaepSessionRevoked", 5 * 60).statusCode(202);
    }
}
