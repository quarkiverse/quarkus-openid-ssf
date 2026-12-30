package io.quarkiverse.ssf.transmitter.example.transmitter;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasKey;
import static org.hamcrest.Matchers.hasSize;

import java.net.URI;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;
import io.restassured.path.json.JsonPath;

/**
 * The walk through the README: a receiver finds the transmitter, creates a stream, and
 * fetches the SET of an event the application publishes.
 */
@QuarkusTest
public class ExampleTransmitterTest {

    private static final String SESSION_REVOKED = "https://schemas.openid.net/secevent/caep/event-type/session-revoked";

    @Test
    void receiverWithoutItsTokenIsTurnedAway() {
        given().when().get("/streams").then().statusCode(401);
        given().auth().oauth2("wrong").when().get("/streams").then().statusCode(401);
        given().auth().oauth2("demo-token").when().get("/streams").then().statusCode(200);
    }

    @Test
    void receiverCreatesAStreamAndFetchesTheEventOfAUser() {
        JsonPath metadata = given().when().get("/.well-known/ssf-configuration")
                .then().statusCode(200).body("issuer", equalTo("http://localhost:29003")).extract().jsonPath();
        String streams = URI.create(metadata.getString("configuration_endpoint")).getPath();

        String poll = URI.create(given().auth().oauth2("demo-token").contentType(ContentType.JSON)
                .body(Map.of("delivery", Map.of("method", "urn:ietf:rfc:8936"), "events_requested",
                        List.of(SESSION_REVOKED)))
                .when().post(streams)
                .then().statusCode(201).extract().jsonPath().getString("delivery.endpoint_url")).getPath();

        // the application ends the sessions of a user; a password change is not asked for
        String jti = given().when().post("/users/alice/revoke-sessions")
                .then().statusCode(200).body("event", equalTo(SESSION_REVOKED)).body("sets", hasSize(1))
                .extract().jsonPath().getString("sets[0]");
        given().when().post("/users/alice/change-password").then().statusCode(200).body("sets", empty());

        given().auth().oauth2("demo-token").contentType(ContentType.JSON).body("{}")
                .when().post(poll)
                .then().statusCode(200).body("sets", hasKey(jti));

        // acknowledged, it is not handed out again
        given().auth().oauth2("demo-token").contentType(ContentType.JSON).body(Map.of("ack", List.of(jti)))
                .when().post(poll)
                .then().statusCode(200).body("sets.size()", equalTo(0));

        // and the application says how its transmitter is doing
        given().when().get("/q/health/well")
                .then().statusCode(200).body("checks.name", hasItem("SSF transmitter"));
        given().when().get("/q/metrics").then().statusCode(200).body(containsString("easyssf_transmitter_events"));
    }
}
