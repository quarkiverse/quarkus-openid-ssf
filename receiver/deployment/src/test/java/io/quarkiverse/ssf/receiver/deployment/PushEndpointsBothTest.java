package io.quarkiverse.ssf.receiver.deployment;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;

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

/**
 * {@code push.endpoints=both}: the shared endpoint and the one of the transmitter accept
 * its SETs. With one transmitter the shared endpoint checks the {@code Authorization}
 * header before it reads the body as well.
 */
public class PushEndpointsBothTest {

    @RegisterExtension
    static final QuarkusUnitTest TEST = new QuarkusUnitTest()
            .setArchiveProducer(() -> TestTransmitters.archive())
            .setBeforeAllCustomizer(() -> TestTransmitters.addPushStream(TestTransmitters.DEFAULT, TestTransmitters.start()))
            .setAfterAllCustomizer(TestTransmitters::stop)
            .overrideConfigKey("quarkus.openid-ssf.receiver.push.endpoints", "both")
            .overrideConfigKey("quarkus.openid-ssf.receiver.push.endpoint-path", "/events")
            .overrideConfigKey("quarkus.openid-ssf.receiver.push.expected-auth-header", "Bearer push-secret")
            .overrideConfigKey("quarkus.openid-ssf.receiver.transmitter-issuer",
                    TestTransmitters.ref(TestTransmitters.issuerProperty(TestTransmitters.DEFAULT)))
            .overrideConfigKey("quarkus.openid-ssf.receiver.expected-audience", TestTransmitter.AUDIENCE)
            .overrideConfigKey("quarkus.openid-ssf.receiver.stream-management", "TRANSMITTER")
            .overrideConfigKey("quarkus.openid-ssf.receiver.stream-id",
                    TestTransmitters.ref(TestTransmitters.streamIdProperty(TestTransmitters.DEFAULT)))
            .overrideConfigKey("quarkus.openid-ssf.receiver.transmitter-access-token", TestTransmitter.ACCESS_TOKEN)
            .overrideConfigKey("quarkus.openid-ssf.receiver.dedup.enabled", "false");

    @BeforeAll
    static void registerSeceventEncoder() {
        RestAssured.config = RestAssured.config().encoderConfig(
                EncoderConfig.encoderConfig().encodeContentTypeAs("application/secevent+jwt", ContentType.TEXT));
    }

    private static String set() {
        return TestTransmitters.current().set("CaepSessionRevoked", SsfSubjectIdentifiers.opaque("user-1234"));
    }

    @Test
    @DisplayName("The SET is accepted at the shared endpoint and at the endpoint of the transmitter")
    void bothEndpoints() {
        for (String path : new String[] { "/events", "/events/default" }) {
            given().header("Content-Type", "application/secevent+jwt").header("Authorization", "Bearer push-secret")
                    .body(set())
                    .when().post(path)
                    .then().statusCode(202);
        }
    }

    @Test
    @DisplayName("Without the Authorization header -> 401 at both, whatever the body")
    void headerIsCheckedFirst() {
        for (String path : new String[] { "/events", "/events/default" }) {
            given().header("Content-Type", "application/secevent+jwt").body("not a SET")
                    .when().post(path)
                    .then().statusCode(401)
                    .body("err", equalTo("authentication_failed"));
        }
    }
}
