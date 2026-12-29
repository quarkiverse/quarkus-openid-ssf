package io.quarkiverse.ssf.receiver.deployment;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;

import java.time.Instant;
import java.util.Date;
import java.util.Map;

import jakarta.inject.Singleton;

import org.easyssf.core.event.SsfEventToken;
import org.easyssf.core.event.SsfSubjectIdentifiers;
import org.easyssf.receiver.set.SsfSetPolicy;
import org.easyssf.receiver.set.SsfSetVerificationException;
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
 * What a receiver demands of a SET beyond its validity: {@code set-validation.max-age}
 * and {@code set-validation.event-max-age} say how old a SET may be, for all events, a
 * family or one event type, and a {@link SsfSetPolicy} bean of the application is asked
 * about the SETs of every transmitter. A SET that is refused is answered like one that is
 * not valid.
 */
public class SetPolicyTest {

    private static final String REFUSED_SUBJECT = "mallory";

    @RegisterExtension
    static final QuarkusUnitTest TEST = new QuarkusUnitTest()
            .setArchiveProducer(() -> TestTransmitters.archive(NoMallory.class))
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
            .overrideConfigKey("quarkus.openid-ssf.receiver.set-validation.max-age", "1h")
            .overrideConfigKey("quarkus.openid-ssf.receiver.set-validation.event-max-age.risc", "10m")
            .overrideConfigKey("quarkus.openid-ssf.receiver.set-validation.event-max-age.CaepCredentialChange", "1m");

    @BeforeAll
    static void registerSeceventEncoder() {
        RestAssured.config = RestAssured.config().encoderConfig(
                EncoderConfig.encoderConfig().encodeContentTypeAs("application/secevent+jwt", ContentType.TEXT));
    }

    private static String set(String eventType, String subject, long secondsAgo) {
        Map<String, Object> subjectId = SsfSubjectIdentifiers.issSub("https://idp.example", subject);
        return TestTransmitters.current().signSet(TestTransmitters.current().setClaims(eventType, subjectId)
                .issueTime(Date.from(Instant.now().minusSeconds(secondsAgo))).build());
    }

    private static ValidatableResponse push(String set) {
        return given().header("Content-Type", "application/secevent+jwt").body(set).when().post("/ssf/push").then();
    }

    @Test
    @DisplayName("A SET older than max-age is refused, a younger one is taken")
    void maxAge() {
        push(set("CaepSessionRevoked", "alice", 30 * 60)).statusCode(202);
        push(set("CaepSessionRevoked", "alice", 2 * 60 * 60)).statusCode(400)
                .body("err", equalTo("invalid_request")).body("description", containsString("CaepSessionRevoked"));
    }

    @Test
    @DisplayName("event-max-age says the age by event type and by family, in place of max-age")
    void eventMaxAge() {
        push(set("CaepCredentialChange", "alice", 30)).statusCode(202);
        push(set("CaepCredentialChange", "alice", 5 * 60)).statusCode(400).body("err", equalTo("invalid_request"));
        push(set("RiscAccountDisabled", "alice", 5 * 60)).statusCode(202);
        push(set("RiscAccountDisabled", "alice", 30 * 60)).statusCode(400).body("err", equalTo("invalid_request"));
    }

    @Test
    @DisplayName("A SsfSetPolicy bean of the application is asked about a SET that is valid")
    void policyOfTheApplication() {
        push(set("CaepSessionRevoked", REFUSED_SUBJECT, 0)).statusCode(400)
                .body("err", equalTo("access_denied")).body("description", containsString("Not this subject"));
    }

    @Singleton
    public static class NoMallory implements SsfSetPolicy {

        @Override
        public void check(SsfEventToken eventToken) {
            if (REFUSED_SUBJECT.equals(eventToken.subjectId().get("sub"))) {
                throw new SsfSetVerificationException(SsfSetVerificationException.ACCESS_DENIED, "Not this subject");
            }
        }
    }
}
