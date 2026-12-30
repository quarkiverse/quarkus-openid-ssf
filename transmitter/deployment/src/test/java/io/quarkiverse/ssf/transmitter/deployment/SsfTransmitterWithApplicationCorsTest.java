package io.quarkiverse.ssf.transmitter.deployment;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.nullValue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkus.test.QuarkusUnitTest;

/**
 * The CORS filter of the application ({@code quarkus.http.cors}) is for the paths of the
 * application: what a page of another origin may ask of the transmitter is said by its
 * endpoints. An origin the application permits gets nothing from the endpoints a receiver
 * authenticates for, and an origin it does not permit still reads the metadata.
 */
public class SsfTransmitterWithApplicationCorsTest {

    static final String PERMITTED = "https://app.example";

    @RegisterExtension
    static final QuarkusUnitTest TEST = Transmitters.test()
            .overrideConfigKey("quarkus.openid-ssf.transmitter.jdbc.enabled", "false")
            .overrideConfigKey("quarkus.http.cors.enabled", "true")
            .overrideConfigKey("quarkus.http.cors.origins", PERMITTED)
            .overrideConfigKey("quarkus.http.cors.access-control-allow-credentials", "true");

    @Test
    @DisplayName("An origin the application permits may not ask the endpoints that need a token")
    void receiverEndpointsStayClosed() {
        given().header("Origin", PERMITTED).header("Access-Control-Request-Method", "POST")
                .header("Access-Control-Request-Headers", "authorization")
                .when().options("/ssf/streams")
                .then().header("Access-Control-Allow-Origin", nullValue())
                .header("Access-Control-Allow-Credentials", nullValue());
        given().header("Origin", PERMITTED).auth().oauth2(Transmitters.TOKEN).when().get("/ssf/streams")
                .then().statusCode(200).header("Access-Control-Allow-Origin", nullValue());
    }

    @Test
    @DisplayName("The metadata is read from any origin, whatever the application permits")
    void metadataStaysPublic() {
        given().header("Origin", "https://console.example").when().get(SsfTransmitterCorsTest.METADATA)
                .then().statusCode(200).header("Access-Control-Allow-Origin", "*");
        given().header("Origin", "https://console.example").header("Access-Control-Request-Method", "GET")
                .when().options(SsfTransmitterCorsTest.METADATA)
                .then().statusCode(204).header("Access-Control-Allow-Origin", "*");
        given().header("Origin", PERMITTED).when().get(SsfTransmitterCorsTest.METADATA)
                .then().statusCode(200).header("Access-Control-Allow-Origin", "*")
                .header("Access-Control-Allow-Credentials", nullValue());
    }
}
