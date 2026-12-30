package io.quarkiverse.ssf.transmitter.example.multitenant;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasItems;
import static org.hamcrest.Matchers.hasKey;
import static org.hamcrest.Matchers.hasSize;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;
import io.restassured.path.json.JsonPath;

/**
 * The walk through the README: the tenants of the configuration are transmitters of
 * their own, and one that is added while the application runs is served at once and gone
 * when it is removed.
 */
@QuarkusTest
public class ExampleMultiTenantTransmitterTest {

    private static final String BASE = "http://localhost:29002";

    private static final String SESSION_REVOKED = "https://schemas.openid.net/secevent/caep/event-type/session-revoked";

    @Test
    void tenantsOfTheConfigurationAreKeptApart() {
        given().when().get("/admin/tenants").then().statusCode(200).body("name", hasItems("acme", "globex"));
        given().when().get("/.well-known/ssf-configuration/tenants/acme")
                .then().statusCode(200).body("issuer", equalTo(BASE + "/tenants/acme"));
        given().when().get("/.well-known/ssf-configuration/tenants/nobody").then().statusCode(404);

        // the token of a receiver of one tenant is no token at another
        given().auth().oauth2("acme-token").when().get("/tenants/acme/streams").then().statusCode(200);
        given().auth().oauth2("acme-token").when().get("/tenants/globex/streams").then().statusCode(401);
    }

    @Test
    void tenantIsAddedServedAndRemoved() {
        JsonPath added = given().when().post("/admin/tenants/initech")
                .then().statusCode(201).body("issuer", equalTo(BASE + "/tenants/initech")).extract().jsonPath();
        String token = added.getString("receiver_token");
        given().when().post("/admin/tenants/initech").then().statusCode(409);
        given().when().post("/admin/tenants/Not_A_Name").then().statusCode(400);

        JsonPath metadata = given().when().get(URI.create(added.getString("ssf_configuration")).getPath())
                .then().statusCode(200).extract().jsonPath();
        String streams = URI.create(metadata.getString("configuration_endpoint")).getPath();
        String poll = URI.create(given().auth().oauth2(token).contentType(ContentType.JSON)
                .body(Map.of("delivery", Map.of("method", "urn:ietf:rfc:8936"), "events_requested",
                        List.of(SESSION_REVOKED)))
                .when().post(streams)
                .then().statusCode(201).extract().jsonPath().getString("delivery.endpoint_url")).getPath();

        // an event of another tenant is none of this one
        given().when().post("/admin/tenants/acme/users/alice/revoke-sessions")
                .then().statusCode(200).body("sets", hasSize(0));
        String jti = given().when().post("/admin/tenants/initech/users/alice/revoke-sessions")
                .then().statusCode(200).body("sets", hasSize(1)).extract().jsonPath().getString("sets[0]");

        String set = given().auth().oauth2(token).contentType(ContentType.JSON).body("{}")
                .when().post(poll)
                .then().statusCode(200).body("sets", hasKey(jti)).extract().jsonPath().getString("sets.'" + jti + "'");
        String claims = new String(Base64.getUrlDecoder().decode(set.split("\\.")[1]), StandardCharsets.UTF_8);
        assertEquals(BASE + "/tenants/initech", JsonPath.from(claims).getString("iss"));
        assertTrue(claims.contains(BASE + "/tenants/initech/receivers/receiver"), claims);

        given().when().delete("/admin/tenants/initech").then().statusCode(204);
        given().when().get("/.well-known/ssf-configuration/tenants/initech").then().statusCode(404);
        given().when().delete("/admin/tenants/initech").then().statusCode(404);
    }
}
