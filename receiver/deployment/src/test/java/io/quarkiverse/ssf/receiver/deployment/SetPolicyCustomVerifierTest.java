package io.quarkiverse.ssf.receiver.deployment;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Instant;
import java.util.Date;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import jakarta.inject.Singleton;

import org.easyssf.core.event.SsfEventToken;
import org.easyssf.core.event.SsfSubjectIdentifiers;
import org.easyssf.receiver.set.SsfSetPolicy;
import org.easyssf.receiver.set.SsfSetVerificationException;
import org.easyssf.receiver.set.SsfSetVerifier;
import org.easyssf.receiver.transmitter.SsfTransmitter;
import org.easyssf.test.TestTransmitter;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkiverse.ssf.receiver.runtime.SsfTransmitterCustomizer;
import io.quarkus.test.QuarkusUnitTest;
import io.restassured.RestAssured;
import io.restassured.config.EncoderConfig;
import io.restassured.http.ContentType;
import io.restassured.response.ValidatableResponse;

/**
 * The age the configuration says and the {@link SsfSetPolicy} beans hold for the verifier
 * a transmitter ends up with: a {@link SsfTransmitterCustomizer} that puts its own
 * verifier around the one of the extension does not take them away, and each is asked
 * once about a SET.
 */
public class SetPolicyCustomVerifierTest {

    private static final String REFUSED_SUBJECT = "mallory";

    @RegisterExtension
    static final QuarkusUnitTest TEST = new QuarkusUnitTest()
            .setArchiveProducer(() -> TestTransmitters.archive(NoMallory.class, Wrapping.class))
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
            .overrideConfigKey("quarkus.openid-ssf.receiver.set-validation.max-age", "1h");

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
    @DisplayName("A verifier of a customizer is held to max-age and to the policies, each asked once")
    void policiesAroundTheVerifierOfACustomizer() {
        int verified = Wrapping.VERIFIED.get();
        int checked = NoMallory.CHECKED.get();
        push(set("CaepSessionRevoked", "alice", 30 * 60)).statusCode(202);
        assertEquals(verified + 1, Wrapping.VERIFIED.get());
        assertEquals(checked + 1, NoMallory.CHECKED.get());
        push(set("CaepSessionRevoked", "alice", 2 * 60 * 60)).statusCode(400)
                .body("err", equalTo("invalid_request")).body("description", containsString("CaepSessionRevoked"));
        push(set("CaepSessionRevoked", REFUSED_SUBJECT, 0)).statusCode(400).body("err", equalTo("access_denied"));
    }

    /** Puts a verifier that is none of easyssf around the one of the extension. */
    @Singleton
    public static class Wrapping implements SsfTransmitterCustomizer {

        static final AtomicInteger VERIFIED = new AtomicInteger();

        @Override
        public void customize(SsfTransmitter.Builder builder) {
            SsfSetVerifier made = builder.verifier();
            builder.verifier(new SsfSetVerifier() {
                @Override
                public SsfEventToken verify(String encodedSet) {
                    VERIFIED.incrementAndGet();
                    return made.verify(encodedSet);
                }

                @Override
                public boolean knowsIssuer(String issuer) {
                    return made.knowsIssuer(issuer);
                }
            });
        }
    }

    @Singleton
    public static class NoMallory implements SsfSetPolicy {

        static final AtomicInteger CHECKED = new AtomicInteger();

        @Override
        public void check(SsfEventToken eventToken) {
            CHECKED.incrementAndGet();
            if (REFUSED_SUBJECT.equals(eventToken.subjectId().get("sub"))) {
                throw new SsfSetVerificationException(SsfSetVerificationException.ACCESS_DENIED, "Not this subject");
            }
        }
    }
}
