package io.quarkiverse.ssf.transmitter.deployment;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasItem;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.Date;
import java.util.Map;
import java.util.UUID;

import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.ECDSASigner;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;

import io.quarkus.test.QuarkusUnitTest;
import io.restassured.http.ContentType;
import io.restassured.path.json.JsonPath;

/**
 * Receivers that are clients of a real OpenID provider, the Keycloak of the Dev Services
 * of {@code quarkus-oidc}: the default tenant is configured by its
 * {@code auth-server-url} and reads the keys of the realm, the receivers get their
 * access tokens with the client credentials grant, and one of them a token bound to a
 * key (DPoP, RFC 9449), which the tenant verifies and easyssf holds to its proof.
 *
 * <p>
 * Needs Docker and the image of Keycloak: tagged {@code keycloak}, run with
 * {@code -Pkeycloak} only.
 */
@Tag("keycloak")
public class SsfKeycloakReceiversTest {

    static final String IMAGE = "quay.io/keycloak/keycloak:26.8.4";

    static final String RECEIVERS = "quarkus.openid-ssf.transmitter.receivers.";

    static final String STREAMS = Transmitters.ISSUER + "/streams";

    @RegisterExtension
    static final QuarkusUnitTest TEST = Transmitters.test()
            .overrideConfigKey("quarkus.openid-ssf.transmitter.jdbc.enabled", "false")
            .overrideConfigKey("quarkus.keycloak.devservices.enabled", "true")
            .overrideConfigKey("quarkus.keycloak.devservices.image-name", IMAGE)
            .overrideConfigKey("quarkus.keycloak.devservices.realm-path", "src/test/resources/keycloak/ssf-realm.json")
            // by its auth-server-url, which the Dev Services set to the realm
            .overrideConfigKey("quarkus.oidc.tenant-enabled", "true")
            // Keycloak has the service account of a client as the subject of its token, and
            // names it after the client
            .overrideConfigKey("quarkus.openid-ssf.transmitter.oauth2.client-token-claims.preferred_username",
                    "service-account-{client_id:lowercase}")
            .overrideConfigKey(RECEIVERS + "acme.oidc-tenant", "default")
            .overrideConfigKey(RECEIVERS + "acme.client-id", "acme-client")
            .overrideConfigKey(RECEIVERS + "acme.audience", "https://acme.example")
            .overrideConfigKey(RECEIVERS + "reader.oidc-tenant", "default")
            .overrideConfigKey(RECEIVERS + "reader.client-id", "reader-client")
            .overrideConfigKey(RECEIVERS + "bound.oidc-tenant", "default")
            .overrideConfigKey(RECEIVERS + "bound.client-id", "dpop-client")
            .overrideConfigKey(RECEIVERS + "unscoped.oidc-tenant", "default")
            .overrideConfigKey(RECEIVERS + "unscoped.client-id", "unscoped-client");

    @ConfigProperty(name = "quarkus.oidc.auth-server-url")
    String realm;

    private String tokenEndpoint() {
        return realm + "/protocol/openid-connect/token";
    }

    private JsonPath clientCredentials(String clientId) {
        return given().auth().preemptive().basic(clientId, clientId + "-secret")
                .formParam("grant_type", "client_credentials")
                .when().post(tokenEndpoint())
                .then().statusCode(200).extract().jsonPath();
    }

    private static Map<String, Object> claims(String token) throws Exception {
        return SignedJWT.parse(token).getJWTClaimsSet().getClaims();
    }

    @Test
    @DisplayName("A client of the realm that is a receiver manages its stream with a token of its own")
    void clientCredentials() throws Exception {
        String token = clientCredentials("acme-client").getString("access_token");
        // what the transmitter goes by: the issuer of the realm, the client, its service account
        assertEquals(realm, claims(token).get("iss"));
        assertEquals("acme-client", claims(token).get("azp"));
        assertEquals("service-account-acme-client", claims(token).get("preferred_username"));

        given().auth().oauth2(token).contentType(ContentType.JSON)
                .body(Map.of("delivery", Map.of("method", "urn:ietf:rfc:8936")))
                .when().post("/ssf/streams")
                .then().statusCode(201).body("aud", hasItem("https://acme.example"));
        given().auth().oauth2(token).when().get("/ssf/streams").then().statusCode(200).body("size()", equalTo(1));
        // the receiver with a fixed token next to it
        given().auth().oauth2(Transmitters.TOKEN).when().get("/ssf/streams").then().statusCode(200);
    }

    @Test
    @DisplayName("The scope of the token says what the receiver may do")
    void scopes() {
        String reader = clientCredentials("reader-client").getString("access_token");
        given().auth().oauth2(reader).when().get("/ssf/streams").then().statusCode(200);
        given().auth().oauth2(reader).contentType(ContentType.JSON)
                .body(Map.of("delivery", Map.of("method", "urn:ietf:rfc:8936")))
                .when().post("/ssf/streams").then().statusCode(403);
        // a good token of the realm without a scope of the transmitter, and so without its audience
        String unscoped = clientCredentials("unscoped-client").getString("access_token");
        given().auth().oauth2(unscoped).when().get("/ssf/streams").then().statusCode(401);
    }

    @Test
    @DisplayName("A token of the realm that is not one of a receiver for itself is refused")
    void refused() {
        // a client of the realm that is no receiver
        given().auth().oauth2(clientCredentials("other-client").getString("access_token"))
                .when().get("/ssf/streams").then().statusCode(401);
        // a user who got a token for the client that is a receiver
        String ofAlice = given().auth().preemptive().basic("acme-client", "acme-client-secret")
                .formParam("grant_type", "password").formParam("username", "alice").formParam("password", "alice")
                .when().post(tokenEndpoint())
                .then().statusCode(200).extract().jsonPath().getString("access_token");
        given().auth().oauth2(ofAlice).when().get("/ssf/streams").then().statusCode(401);
        // what the tenant refuses: not a token of the realm
        String token = clientCredentials("acme-client").getString("access_token");
        given().auth().oauth2(token.substring(0, token.length() - 4) + "AAAA")
                .when().get("/ssf/streams").then().statusCode(401);
    }

    /** A token of the client whose tokens Keycloak binds to the key of the proof it is asked with. */
    private String boundToken(ECKey key) throws Exception {
        JsonPath response = given().auth().preemptive().basic("dpop-client", "dpop-client-secret")
                .header("DPoP", proof(key, "POST", tokenEndpoint(), null))
                .formParam("grant_type", "client_credentials")
                .when().post(tokenEndpoint())
                .then().statusCode(200).extract().jsonPath();
        assertEquals("DPoP", response.getString("token_type"));
        String token = response.getString("access_token");
        @SuppressWarnings("unchecked")
        Map<String, Object> confirmation = (Map<String, Object>) claims(token).get("cnf");
        assertNotNull(confirmation, "the token is bound");
        assertEquals(key.computeThumbprint().toString(), confirmation.get("jkt"));
        return token;
    }

    @Test
    @DisplayName("A token bound to a key is no bearer token, and nothing without a proof")
    void boundTokenIsNoBearerToken() throws Exception {
        String token = boundToken(new ECKeyGenerator(Curve.P_256).generate());
        given().auth().oauth2(token).when().get("/ssf/streams").then().statusCode(401);
        given().header("Authorization", "DPoP " + token).when().get("/ssf/streams").then().statusCode(401);
    }

    /**
     * The {@code cnf} of Keycloak has {@code kc-jkt-type} next to {@code jkt}: no
     * confirmation method, and left aside by easyssf.
     */
    @Test
    @DisplayName("A token bound to a key is accepted with the DPoP scheme and a proof of that key only")
    void dpop() throws Exception {
        ECKey key = new ECKeyGenerator(Curve.P_256).generate();
        String token = boundToken(key);

        given().header("Authorization", "DPoP " + token).header("DPoP", proof(key, "GET", STREAMS, token))
                .when().get("/ssf/streams").then().statusCode(200);

        // as a bearer token, without a proof, with the proof of another key, for another request
        given().auth().oauth2(token).when().get("/ssf/streams").then().statusCode(401);
        given().header("Authorization", "DPoP " + token).when().get("/ssf/streams").then().statusCode(401);
        ECKey other = new ECKeyGenerator(Curve.P_256).generate();
        given().header("Authorization", "DPoP " + token).header("DPoP", proof(other, "GET", STREAMS, token))
                .when().get("/ssf/streams").then().statusCode(401);
        given().header("Authorization", "DPoP " + token).header("DPoP", proof(key, "POST", STREAMS, token))
                .when().get("/ssf/streams").then().statusCode(401);
        // and a proof is good once
        String once = proof(key, "GET", STREAMS, token);
        given().header("Authorization", "DPoP " + token).header("DPoP", once)
                .when().get("/ssf/streams").then().statusCode(200);
        given().header("Authorization", "DPoP " + token).header("DPoP", once)
                .when().get("/ssf/streams").then().statusCode(401);
    }

    /** A DPoP proof (RFC 9449, section 4.2) for a request, with the hash of the access token it goes with. */
    private static String proof(ECKey key, String method, String uri, String accessToken) throws Exception {
        JWTClaimsSet.Builder claims = new JWTClaimsSet.Builder().jwtID(UUID.randomUUID().toString())
                .claim("htm", method).claim("htu", uri).issueTime(new Date());
        if (accessToken != null) {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(accessToken.getBytes(StandardCharsets.US_ASCII));
            claims.claim("ath", Base64.getUrlEncoder().withoutPadding().encodeToString(hash));
        }
        SignedJWT proof = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.ES256).type(new JOSEObjectType("dpop+jwt"))
                .jwk(key.toPublicJWK()).build(), claims.build());
        proof.sign(new ECDSASigner(key));
        return proof.serialize();
    }
}
