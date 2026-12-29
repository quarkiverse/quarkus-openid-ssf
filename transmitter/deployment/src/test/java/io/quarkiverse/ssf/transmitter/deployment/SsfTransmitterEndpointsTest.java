package io.quarkiverse.ssf.transmitter.deployment;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasItems;
import static org.hamcrest.Matchers.hasSize;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import jakarta.inject.Inject;

import org.easyssf.core.caep.SsfCaepEvent;
import org.easyssf.core.event.SsfSubject;
import org.easyssf.transmitter.SsfTransmitter;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import com.nimbusds.jwt.SignedJWT;

import io.quarkus.test.QuarkusUnitTest;
import io.restassured.http.ContentType;

/**
 * The endpoints of the transmitter of the configuration, with everything in memory:
 * metadata, JWK Set, stream management with the token of a receiver, and poll delivery of
 * an event the application publishes.
 */
public class SsfTransmitterEndpointsTest {

    @RegisterExtension
    static final QuarkusUnitTest TEST = Transmitters.test()
            .overrideConfigKey("quarkus.openid-ssf.transmitter.jdbc.enabled", "false")
            .overrideConfigKey("quarkus.openid-ssf.transmitter.receivers.reader.access-token", "reader-secret")
            .overrideConfigKey("quarkus.openid-ssf.transmitter.receivers.reader.access", "READ");

    @Inject
    SsfTransmitter transmitter;

    @Test
    @DisplayName("The metadata is served at the well-known path before the path of the issuer")
    void metadata() {
        given().when().get("/.well-known/ssf-configuration/ssf")
                .then().statusCode(200)
                .body("issuer", equalTo(Transmitters.ISSUER))
                .body("jwks_uri", equalTo(Transmitters.ISSUER + "/jwks"))
                .body("configuration_endpoint", equalTo(Transmitters.ISSUER + "/streams"))
                .body("delivery_methods_supported", hasItems("urn:ietf:rfc:8935", "urn:ietf:rfc:8936"));
        given().when().get("/ssf/jwks").then().statusCode(200).body("keys", hasSize(1));
    }

    @Test
    @DisplayName("A request that is none for a transmitter goes on to the application")
    void otherRequestsAreLeftAlone() {
        given().when().get("/.well-known/ssf-configuration/another").then().statusCode(404);
        given().when().get("/ssf/nothing").then().statusCode(404);
        given().when().get("/q/health/well").then().statusCode(200)
                .body("checks.find { it.name == 'SSF transmitter' }.status", equalTo("UP"));
    }

    @Test
    @DisplayName("Stream management needs the token of a receiver, and MANAGE access to change a stream")
    void authentication() {
        given().when().get("/ssf/streams").then().statusCode(401);
        given().auth().oauth2("wrong").when().get("/ssf/streams").then().statusCode(401);
        given().auth().oauth2("reader-secret").when().get("/ssf/streams").then().statusCode(200);
        given().auth().oauth2("reader-secret").contentType(ContentType.JSON)
                .body(Map.of("delivery", Map.of("method", "urn:ietf:rfc:8936")))
                .when().post("/ssf/streams")
                .then().statusCode(403);
    }

    @Test
    @DisplayName("A request body above endpoints.max-request-size is refused")
    void requestSize() {
        given().auth().oauth2(Transmitters.TOKEN).contentType(ContentType.JSON)
                .body("{\"description\":\"" + "x".repeat(300_000) + "\"}")
                .when().post("/ssf/streams")
                .then().statusCode(413);
    }

    @Test
    @DisplayName("An event the application publishes is a signed SET the receiver polls")
    void publishAndPoll() throws Exception {
        Map<String, Object> stream = Transmitters.createPollStream();
        String streamId = (String) stream.get("stream_id");
        assertEquals(List.of("https://receiver.example"), stream.get("aud"));
        assertEquals(Transmitters.ISSUER + "/poll/" + streamId, ((Map<?, ?>) stream.get("delivery")).get("endpoint_url"));

        List<String> queued = transmitter.publish(
                SsfCaepEvent.builder(Transmitters.EVENT_TYPE).reasonAdmin("en", "Logged out").build(),
                SsfSubject.issSub("https://idp.example", "user-1"));
        assertEquals(1, queued.size());

        Map<String, String> sets = Transmitters.poll(streamId);
        assertEquals(1, sets.size());
        SignedJWT set = SignedJWT.parse(sets.values().iterator().next());
        assertEquals(Transmitters.ISSUER, set.getJWTClaimsSet().getIssuer());
        assertTrue(set.getJWTClaimsSet().getJSONObjectClaim("events").containsKey(Transmitters.EVENT_TYPE));

        given().auth().oauth2(Transmitters.TOKEN).when().delete("/ssf/streams?stream_id=" + streamId)
                .then().statusCode(204);
    }
}
