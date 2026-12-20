package io.quarkiverse.ssf.receiver.deployment;

import static io.restassured.RestAssured.given;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.equalTo;

import org.easyssf.core.event.SsfSubjectIdentifiers;
import org.easyssf.receiver.set.NimbusSsfSetVerifier;
import org.easyssf.test.TestTransmitter;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jwt.JWTClaimsSet;

import io.quarkiverse.ssf.receiver.runtime.SsfTransmitterConfig;
import io.quarkus.test.QuarkusUnitTest;
import io.restassured.RestAssured;
import io.restassured.config.EncoderConfig;
import io.restassured.http.ContentType;

/**
 * {@code set-validation.accepted-algorithms=RS256}, the default before 0.9.0: a SET
 * signed with another algorithm of the new default is rejected.
 */
public class AcceptedAlgorithmsTest {

    private static final JOSEObjectType SECEVENT = new JOSEObjectType("secevent+jwt");

    @RegisterExtension
    static final QuarkusUnitTest TEST = new QuarkusUnitTest()
            .setArchiveProducer(() -> TestTransmitters.archive())
            .setBeforeAllCustomizer(() -> {
                TestTransmitter transmitter = TestTransmitters.start();
                TestTransmitters.addPushStream(TestTransmitters.DEFAULT, transmitter);
            })
            .setAfterAllCustomizer(TestTransmitters::stop)
            .overrideConfigKey("quarkus.openid-ssf.receiver.transmitter-issuer",
                    TestTransmitters.ref(TestTransmitters.issuerProperty(TestTransmitters.DEFAULT)))
            .overrideConfigKey("quarkus.openid-ssf.receiver.expected-audience", TestTransmitter.AUDIENCE)
            .overrideConfigKey("quarkus.openid-ssf.receiver.stream-management", "TRANSMITTER")
            .overrideConfigKey("quarkus.openid-ssf.receiver.stream-id",
                    TestTransmitters.ref(TestTransmitters.streamIdProperty(TestTransmitters.DEFAULT)))
            .overrideConfigKey("quarkus.openid-ssf.receiver.set-validation.accepted-algorithms", "RS256")
            .overrideConfigKey("quarkus.openid-ssf.receiver.transmitter-access-token", TestTransmitter.ACCESS_TOKEN);

    @BeforeAll
    static void registerSeceventEncoder() {
        RestAssured.config = RestAssured.config().encoderConfig(
                EncoderConfig.encoderConfig().encodeContentTypeAs("application/secevent+jwt", ContentType.TEXT));
    }

    private static int push(JWSAlgorithm algorithm) {
        TestTransmitter transmitter = TestTransmitters.current();
        JWTClaimsSet claims = transmitter.setClaims("CaepSessionRevoked", SsfSubjectIdentifiers.opaque("user-1234"))
                .build();
        return given().header("Content-Type", "application/secevent+jwt")
                .body(TestTransmitter.sign(transmitter.key(), algorithm, SECEVENT, claims))
                .when().post("/ssf/push")
                .statusCode();
    }

    @Test
    @DisplayName("accepted-algorithms=RS256 -> a SET signed with RS384 is rejected, one with RS256 accepted")
    void onlyTheConfiguredAlgorithm() {
        assertThat(push(JWSAlgorithm.RS384), equalTo(400));
        assertThat(push(JWSAlgorithm.RS256), equalTo(202));
    }

    @Test
    @DisplayName("The default of the property is the default of easyssf")
    void defaultIsTheOneOfEasyssf() {
        assertThat(SsfTransmitterConfig.DEFAULT_ACCEPTED_ALGORITHMS,
                equalTo(String.join(",", NimbusSsfSetVerifier.DEFAULT_ACCEPTED_ALGORITHMS)));
    }
}
