package io.quarkiverse.ssf.transmitter.deployment;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;

import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkus.test.QuarkusUnitTest;
import io.restassured.http.ContentType;

/**
 * With {@code subject-management-enabled=false} the transmitter has no Add Subject and no
 * Remove Subject Endpoint: its metadata names none, and they are not there, for a receiver
 * with a token and for a caller without one.
 */
public class SsfSubjectManagementDisabledTest {

    @RegisterExtension
    static final QuarkusUnitTest TEST = Transmitters.test()
            .overrideConfigKey("quarkus.openid-ssf.transmitter.jdbc.enabled", "false")
            .overrideConfigKey("quarkus.openid-ssf.transmitter.subject-management-enabled", "false");

    @Test
    @DisplayName("The metadata names no subject endpoints and they answer 404")
    void noSubjectEndpoints() {
        given().when().get("/.well-known/ssf-configuration/ssf")
                .then().statusCode(200)
                .body("configuration_endpoint", notNullValue())
                .body("add_subject_endpoint", nullValue())
                .body("remove_subject_endpoint", nullValue());
        String streamId = (String) Transmitters.createPollStream().get("stream_id");
        Map<String, Object> body = Map.of("stream_id", streamId, "subject",
                Map.of("format", "email", "email", "alice@example.com"));
        given().auth().oauth2(Transmitters.TOKEN).contentType(ContentType.JSON).body(body)
                .when().post("/ssf/subjects/add").then().statusCode(404);
        given().auth().oauth2(Transmitters.TOKEN).contentType(ContentType.JSON).body(body)
                .when().post("/ssf/subjects/remove").then().statusCode(404);
        // whoever asks: not 401 for a caller without a token, as for any path that is no endpoint
        given().contentType(ContentType.JSON).body(body).when().post("/ssf/subjects/add").then().statusCode(404);
        given().when().get("/ssf/subjects/add").then().statusCode(404);
    }
}
