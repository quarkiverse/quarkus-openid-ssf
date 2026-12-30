package io.quarkiverse.ssf.transmitter.example.relay;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import org.awaitility.Awaitility;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.RestAssured;
import io.restassured.config.EncoderConfig;
import io.restassured.http.ContentType;
import io.restassured.path.json.JsonPath;

/**
 * The application between a transmitter and a receiver: easyssf's test transmitter is
 * upstream and its SET is pushed to the application, and the test plays a service behind
 * it, which has a stream at the application and polls it.
 */
@QuarkusTest
@QuarkusTestResource(TestTransmitterResource.class)
public class ExampleRelayTest {

    private static final String SERVICE_TOKEN = "example-service-token";

    private static final String PUSH_SECRET = "Bearer example-relay-push-secret";

    private static final String SESSION_REVOKED = "https://schemas.openid.net/secevent/caep/event-type/session-revoked";

    @BeforeAll
    static void registerSeceventEncoder() {
        RestAssured.config = RestAssured.config().encoderConfig(
                EncoderConfig.encoderConfig().encodeContentTypeAs("application/secevent+jwt", ContentType.TEXT));
    }

    @Test
    void eventOfTheUpstreamTransmitterReachesTheServiceBehindTheApplication() {
        String set = System.getProperty(TestTransmitterResource.PROP_SET);
        String poll = URI.create(given().auth().oauth2(SERVICE_TOKEN).contentType(ContentType.JSON)
                .body(Map.of("delivery", Map.of("method", "urn:ietf:rfc:8936"), "events_requested",
                        List.of(SESSION_REVOKED)))
                .when().post("/streams")
                .then().statusCode(201).extract().jsonPath().getString("delivery.endpoint_url")).getPath();

        // a SET that does not come with what the upstream transmitter was told to send is
        // refused, and nothing of it is passed on
        given().header("Content-Type", "application/secevent+jwt").header("Authorization", "Bearer wrong").body(set)
                .when().post("/ssf/push").then().statusCode(401);
        given().auth().oauth2(SERVICE_TOKEN).contentType(ContentType.JSON).body("{}")
                .when().post(poll).then().statusCode(200).body("sets.size()", equalTo(0));

        // the upstream transmitter pushes a SET
        given().header("Content-Type", "application/secevent+jwt").header("Authorization", PUSH_SECRET).body(set)
                .when().post("/ssf/push").then().statusCode(202);

        // the service fetches one of its own: from the application, about the same user
        AtomicReference<Map<String, String>> polled = new AtomicReference<>();
        Awaitility.await().atMost(Duration.ofSeconds(10)).pollInterval(Duration.ofMillis(200)).until(() -> {
            polled.set(given().auth().oauth2(SERVICE_TOKEN).contentType(ContentType.JSON).body("{}")
                    .when().post(poll).then().statusCode(200).extract().jsonPath().getMap("sets"));
            return !polled.get().isEmpty();
        });
        assertEquals(1, polled.get().size(), "one SET");
        String relayed = polled.get().values().iterator().next();
        String claims = new String(Base64.getUrlDecoder().decode(relayed.split("\\.")[1]), StandardCharsets.UTF_8);
        assertEquals("http://localhost:29004", JsonPath.from(claims).getString("iss"));
        assertTrue(claims.contains(SESSION_REVOKED), claims);
        assertTrue(claims.contains("\"sub\":\"alice\""), claims);
        assertTrue(claims.contains(System.getProperty(TestTransmitterResource.PROP_ISSUER)), claims);
    }

    @Test
    void serviceWithoutItsTokenIsTurnedAway() {
        given().when().get("/streams").then().statusCode(401);
        given().header("Authorization", PUSH_SECRET).when().get("/streams").then().statusCode(401);
    }
}
