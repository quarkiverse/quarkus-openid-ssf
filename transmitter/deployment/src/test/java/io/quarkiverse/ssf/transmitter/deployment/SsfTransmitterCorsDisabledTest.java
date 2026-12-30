package io.quarkiverse.ssf.transmitter.deployment;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkus.test.QuarkusUnitTest;

/**
 * With {@code endpoints.cors.enabled=false} the metadata is served as before and says
 * nothing to a page of another origin.
 */
public class SsfTransmitterCorsDisabledTest {

    @RegisterExtension
    static final QuarkusUnitTest TEST = Transmitters.test()
            .overrideConfigKey("quarkus.openid-ssf.transmitter.jdbc.enabled", "false")
            .overrideConfigKey("quarkus.openid-ssf.transmitter.endpoints.cors.enabled", "false");

    @Test
    @DisplayName("No origin is permitted and a preflight request is not answered")
    void noCrossOrigin() {
        given().header("Origin", SsfTransmitterCorsTest.ORIGIN).when().get(SsfTransmitterCorsTest.METADATA)
                .then().statusCode(200).header("Access-Control-Allow-Origin", nullValue());
        given().header("Origin", SsfTransmitterCorsTest.ORIGIN).header("Access-Control-Request-Method", "GET")
                .when().options(SsfTransmitterCorsTest.METADATA)
                .then().statusCode(not(equalTo(204))).header("Access-Control-Allow-Origin", nullValue());
    }
}
