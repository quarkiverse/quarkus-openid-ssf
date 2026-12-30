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
 * The metadata and the JWK Set are public documents a page of another origin may read:
 * they are answered with {@code Access-Control-Allow-Origin: *}, and a preflight request
 * for them is answered. The endpoints a receiver authenticates for permit nothing of the
 * kind.
 */
public class SsfTransmitterCorsTest {

    static final String ORIGIN = "https://console.example";

    static final String METADATA = "/.well-known/ssf-configuration/ssf";

    @RegisterExtension
    static final QuarkusUnitTest TEST = Transmitters.test()
            .overrideConfigKey("quarkus.openid-ssf.transmitter.jdbc.enabled", "false");

    @Test
    @DisplayName("The metadata and the JWK Set permit every origin")
    void publicDocuments() {
        String jwks = given().header("Origin", ORIGIN).when().get(METADATA)
                .then().statusCode(200).header("Access-Control-Allow-Origin", "*")
                .extract().jsonPath().getString("jwks_uri");
        given().header("Origin", ORIGIN).when().get(java.net.URI.create(jwks).getPath())
                .then().statusCode(200).header("Access-Control-Allow-Origin", "*");
    }

    @Test
    @DisplayName("A preflight request for the metadata is answered for GET, with the headers it asks for")
    void preflight() {
        given().header("Origin", ORIGIN).header("Access-Control-Request-Method", "GET")
                .header("Access-Control-Request-Headers", "x-requested-with")
                .when().options(METADATA)
                .then().statusCode(204)
                .header("Access-Control-Allow-Origin", "*")
                .header("Access-Control-Allow-Methods", "GET")
                .header("Access-Control-Allow-Headers", "x-requested-with");
    }

    @Test
    @DisplayName("The endpoints of a receiver permit no other origin, with a token or without")
    void receiverEndpoints() {
        given().header("Origin", ORIGIN).auth().oauth2(Transmitters.TOKEN).when().get("/ssf/streams")
                .then().statusCode(200).header("Access-Control-Allow-Origin", nullValue());
        given().header("Origin", ORIGIN).header("Access-Control-Request-Method", "POST")
                .when().options("/ssf/streams")
                .then().statusCode(not(equalTo(204))).header("Access-Control-Allow-Origin", nullValue());
    }
}
