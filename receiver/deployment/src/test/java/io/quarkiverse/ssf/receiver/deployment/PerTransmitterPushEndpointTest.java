package io.quarkiverse.ssf.receiver.deployment;

import static io.restassured.RestAssured.given;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;

import org.easyssf.core.event.SsfEventToken;
import org.easyssf.core.event.SsfSubjectIdentifiers;
import org.easyssf.receiver.event.SsfEventContext;
import org.easyssf.receiver.event.SsfEventHandler;
import org.easyssf.test.TestTransmitter;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkus.test.QuarkusUnitTest;
import io.restassured.RestAssured;
import io.restassured.config.EncoderConfig;
import io.restassured.http.ContentType;

/**
 * {@code push.endpoints=per-transmitter}: every transmitter that pushes has an endpoint
 * at the endpoint path followed by its name, which checks the
 * {@code push.expected-auth-header} of that transmitter before the body is read and only
 * accepts its SETs. The shared endpoint is not there.
 */
public class PerTransmitterPushEndpointTest {

    private static final String SECOND = "second";

    private static final String POLLING = "polling";

    @RegisterExtension
    static final QuarkusUnitTest TEST = new QuarkusUnitTest()
            .setArchiveProducer(() -> TestTransmitters.archive(CapturingHandler.class))
            .setBeforeAllCustomizer(() -> {
                TestTransmitters.addPushStream(TestTransmitters.DEFAULT, TestTransmitters.start());
                TestTransmitters.addPushStream(SECOND, TestTransmitters.start(SECOND));
                TestTransmitters.addPollStream(POLLING, TestTransmitters.start(POLLING));
            })
            .setAfterAllCustomizer(() -> {
                TestTransmitters.stop();
                TestTransmitters.stop(SECOND);
                TestTransmitters.stop(POLLING);
            })
            .overrideConfigKey("quarkus.openid-ssf.receiver.push.endpoints", "per-transmitter")
            .overrideConfigKey("quarkus.openid-ssf.receiver.transmitter-issuer",
                    TestTransmitters.ref(TestTransmitters.issuerProperty(TestTransmitters.DEFAULT)))
            .overrideConfigKey("quarkus.openid-ssf.receiver.expected-audience", TestTransmitter.AUDIENCE)
            .overrideConfigKey("quarkus.openid-ssf.receiver.stream-management", "TRANSMITTER")
            .overrideConfigKey("quarkus.openid-ssf.receiver.stream-id",
                    TestTransmitters.ref(TestTransmitters.streamIdProperty(TestTransmitters.DEFAULT)))
            .overrideConfigKey("quarkus.openid-ssf.receiver.transmitter-access-token", TestTransmitter.ACCESS_TOKEN)
            .overrideConfigKey("quarkus.openid-ssf.receiver.second.transmitter-issuer",
                    TestTransmitters.ref(TestTransmitters.issuerProperty(SECOND)))
            .overrideConfigKey("quarkus.openid-ssf.receiver.second.expected-audience", TestTransmitter.AUDIENCE)
            .overrideConfigKey("quarkus.openid-ssf.receiver.second.stream-management", "TRANSMITTER")
            .overrideConfigKey("quarkus.openid-ssf.receiver.second.stream-id",
                    TestTransmitters.ref(TestTransmitters.streamIdProperty(SECOND)))
            .overrideConfigKey("quarkus.openid-ssf.receiver.second.push.expected-auth-header", "Bearer second-secret")
            .overrideConfigKey("quarkus.openid-ssf.receiver.second.transmitter-access-token", TestTransmitter.ACCESS_TOKEN)
            .overrideConfigKey("quarkus.openid-ssf.receiver.polling.transmitter-issuer",
                    TestTransmitters.ref(TestTransmitters.issuerProperty(POLLING)))
            .overrideConfigKey("quarkus.openid-ssf.receiver.polling.expected-audience", TestTransmitter.AUDIENCE)
            .overrideConfigKey("quarkus.openid-ssf.receiver.polling.stream-management", "TRANSMITTER")
            .overrideConfigKey("quarkus.openid-ssf.receiver.polling.stream-id",
                    TestTransmitters.ref(TestTransmitters.streamIdProperty(POLLING)))
            .overrideConfigKey("quarkus.openid-ssf.receiver.polling.delivery-method", "POLL")
            .overrideConfigKey("quarkus.openid-ssf.receiver.polling.poll.auto-start", "false")
            .overrideConfigKey("quarkus.openid-ssf.receiver.polling.transmitter-access-token", TestTransmitter.ACCESS_TOKEN)
            // the same subject is pushed several times
            .overrideConfigKey("quarkus.openid-ssf.receiver.dedup.enabled", "false");

    @Inject
    SsfEventHandler handler;

    @BeforeAll
    static void registerSeceventEncoder() {
        RestAssured.config = RestAssured.config().encoderConfig(
                EncoderConfig.encoderConfig().encodeContentTypeAs("application/secevent+jwt", ContentType.TEXT));
    }

    @BeforeEach
    void reset() {
        captured().clear();
    }

    private List<SsfEventToken> captured() {
        return ((CapturingHandler) handler).captured;
    }

    private static String set(String transmitter) {
        return TestTransmitters.current(transmitter).set("CaepSessionRevoked", SsfSubjectIdentifiers.opaque("user-1234"));
    }

    @Test
    @DisplayName("A SET of a transmitter is accepted at its endpoint, with its Authorization header")
    void endpointOfTheTransmitter() {
        given().header("Content-Type", "application/secevent+jwt").body(set(TestTransmitters.DEFAULT))
                .when().post("/ssf/push/default")
                .then().statusCode(202);
        given().header("Content-Type", "application/secevent+jwt").header("Authorization", "Bearer second-secret")
                .body(set(SECOND))
                .when().post("/ssf/push/second")
                .then().statusCode(202);
        assertEquals(2, captured().size());
        assertThat(captured().get(1).iss(), equalTo(TestTransmitters.current(SECOND).issuer()));
    }

    @Test
    @DisplayName("Without the Authorization header of the transmitter -> 401, whatever the body")
    void headerOfTheTransmitterIsRequired() {
        given().header("Content-Type", "application/secevent+jwt").body("not a SET")
                .when().post("/ssf/push/second")
                .then().statusCode(401)
                .body("err", equalTo("authentication_failed"));
        // the header of another transmitter does not help: the default one expects none
        given().header("Content-Type", "application/secevent+jwt").header("Authorization", "Bearer wrong")
                .body(set(SECOND))
                .when().post("/ssf/push/second")
                .then().statusCode(401);
        assertEquals(0, captured().size());
    }

    @Test
    @DisplayName("A valid SET of another transmitter -> 400 invalid_issuer")
    void setOfAnotherTransmitter() {
        given().header("Content-Type", "application/secevent+jwt").header("Authorization", "Bearer second-secret")
                .body(set(TestTransmitters.DEFAULT))
                .when().post("/ssf/push/second")
                .then().statusCode(400)
                .body("err", equalTo("invalid_issuer"));
        assertEquals(0, captured().size());
    }

    @Test
    @DisplayName("A name that is not the one of a transmitter that pushes -> 404")
    void unknownTransmitter() {
        given().header("Content-Type", "application/secevent+jwt").body(set(TestTransmitters.DEFAULT))
                .when().post("/ssf/push/unknown")
                .then().statusCode(404);
        given().header("Content-Type", "application/secevent+jwt").body(set(POLLING))
                .when().post("/ssf/push/polling")
                .then().statusCode(404);
    }

    @Test
    @DisplayName("The shared endpoint is not registered")
    void noSharedEndpoint() {
        given().header("Content-Type", "application/secevent+jwt").body(set(TestTransmitters.DEFAULT))
                .when().post("/ssf/push")
                .then().statusCode(not(equalTo(202)));
        assertEquals(0, captured().size());
    }

    @Singleton
    public static class CapturingHandler implements SsfEventHandler {
        final List<SsfEventToken> captured = new CopyOnWriteArrayList<>();

        @Override
        public void handle(SsfEventContext eventContext) {
            captured.add(eventContext.eventToken());
        }
    }
}
