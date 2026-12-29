package io.quarkiverse.ssf.transmitter.deployment;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.hasItem;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.ECDSASigner;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jose.util.Base64URL;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;

import io.quarkus.test.QuarkusUnitTest;
import io.restassured.http.ContentType;
import io.vertx.core.json.JsonObject;
import io.vertx.ext.web.Router;

/**
 * Receivers that are clients of authorization servers, with easyssf's authenticators for
 * OAuth 2.0 access tokens: one whose tokens are JWTs, verified with the keys its metadata
 * names, and one whose tokens are opaque and asked about at its introspection endpoint.
 * The application plays both authorization servers.
 */
public class SsfOAuth2ReceiversTest {

    static final String JWT_ISSUER = "http://localhost:8081/as";

    static final String OPAQUE_ISSUER = "http://localhost:8081/as2";

    static final String RECEIVERS = "quarkus.openid-ssf.transmitter.receivers.";

    @RegisterExtension
    static final QuarkusUnitTest TEST = Transmitters.test(AuthorizationServers.class)
            .overrideConfigKey("quarkus.openid-ssf.transmitter.jdbc.enabled", "false")
            .overrideConfigKey(RECEIVERS + "acme.issuer-uri", JWT_ISSUER)
            .overrideConfigKey(RECEIVERS + "acme.client-id", "acme-client")
            .overrideConfigKey(RECEIVERS + "acme.audience", "https://acme.example")
            .overrideConfigKey(RECEIVERS + "reader.issuer-uri", OPAQUE_ISSUER)
            .overrideConfigKey(RECEIVERS + "reader.introspection.uri", OPAQUE_ISSUER + "/introspect")
            .overrideConfigKey(RECEIVERS + "reader.introspection.client-id", "transmitter")
            .overrideConfigKey(RECEIVERS + "reader.introspection.client-secret", "transmitter-secret");

    @Test
    @DisplayName("A JWT of the authorization server of a receiver is the receiver, with its registration")
    void jwt() throws Exception {
        String token = AuthorizationServers.token("acme-client", "acme-client", Transmitters.ISSUER, "ssf.manage",
                AuthorizationServers.KEY);
        given().auth().oauth2(token).contentType(ContentType.JSON)
                .body(Map.of("delivery", Map.of("method", "urn:ietf:rfc:8936")))
                .when().post("/ssf/streams")
                .then().statusCode(201).body("aud", hasItem("https://acme.example"));
        // the receiver demo has a fixed token next to it
        given().auth().oauth2(Transmitters.TOKEN).when().get("/ssf/streams").then().statusCode(200);
    }

    @Test
    @DisplayName("A JWT that is not for the transmitter, of another client, of a user or of another key is refused")
    void jwtRefused() throws Exception {
        RSAKey other = new RSAKeyGenerator(2048).keyID(AuthorizationServers.KEY.getKeyID()).generate();
        for (String token : List.of(
                AuthorizationServers.token("acme-client", "acme-client", "https://api.example", "ssf.manage",
                        AuthorizationServers.KEY),
                AuthorizationServers.token("other-client", "other-client", Transmitters.ISSUER, "ssf.manage",
                        AuthorizationServers.KEY),
                AuthorizationServers.token("acme-client", "alice", Transmitters.ISSUER, "ssf.manage",
                        AuthorizationServers.KEY),
                AuthorizationServers.token("acme-client", "acme-client", Transmitters.ISSUER, "ssf.manage", other))) {
            given().auth().oauth2(token).when().get("/ssf/streams").then().statusCode(401);
        }
        String noScope = AuthorizationServers.token("acme-client", "acme-client", Transmitters.ISSUER, "profile",
                AuthorizationServers.KEY);
        given().auth().oauth2(noScope).when().get("/ssf/streams").then().statusCode(403);
    }

    @Test
    @DisplayName("Tokens that name a key the authorization server does not have do not keep its receivers out")
    void unknownKey() throws Exception {
        // the second one meets the rate limit of the key source, which is no failure of the authorization server
        for (String keyId : List.of("unknown-1", "unknown-2", "unknown-3")) {
            RSAKey unknown = new RSAKeyGenerator(2048).keyID(keyId).generate();
            String token = AuthorizationServers.token("acme-client", "acme-client", Transmitters.ISSUER, "ssf.read",
                    unknown);
            given().auth().oauth2(token).when().get("/ssf/streams").then().statusCode(401);
        }
        String token = AuthorizationServers.token("acme-client", "acme-client", Transmitters.ISSUER, "ssf.read",
                AuthorizationServers.KEY);
        given().auth().oauth2(token).when().get("/ssf/streams").then().statusCode(200);
    }

    @Test
    @DisplayName("An opaque token is asked about at the introspection endpoint, and its scope is its access")
    void introspection() {
        given().auth().oauth2("opaque-read").when().get("/ssf/streams").then().statusCode(200);
        given().auth().oauth2("opaque-read").contentType(ContentType.JSON)
                .body(Map.of("delivery", Map.of("method", "urn:ietf:rfc:8936")))
                .when().post("/ssf/streams")
                .then().statusCode(403);
        given().auth().oauth2("opaque-unknown").when().get("/ssf/streams").then().statusCode(401);
    }

    @Test
    @DisplayName("A token bound to a key is the receiver with a DPoP proof of that key, once")
    void dpop() throws Exception {
        ECKey key = new ECKeyGenerator(Curve.P_256).generate();
        String token = AuthorizationServers.token("acme-client", "acme-client", Transmitters.ISSUER, "ssf.read",
                AuthorizationServers.KEY, Map.of("jkt", key.computeThumbprint().toString()));
        String proof = proof(key, token, "GET", Transmitters.ISSUER + "/streams");
        given().header("Authorization", "DPoP " + token).header("DPoP", proof)
                .when().get("/ssf/streams").then().statusCode(200);
        // the same proof again
        given().header("Authorization", "DPoP " + token).header("DPoP", proof)
                .when().get("/ssf/streams").then().statusCode(401);
        // as a bearer token, without a proof, and with the proof of another key or request
        given().auth().oauth2(token).when().get("/ssf/streams").then().statusCode(401);
        given().header("Authorization", "DPoP " + token).when().get("/ssf/streams").then().statusCode(401);
        for (String other : List.of(
                proof(new ECKeyGenerator(Curve.P_256).generate(), token, "GET", Transmitters.ISSUER + "/streams"),
                proof(key, token, "POST", Transmitters.ISSUER + "/streams"),
                proof(key, token, "GET", Transmitters.ISSUER + "/streams/status"))) {
            given().header("Authorization", "DPoP " + token).header("DPoP", other)
                    .when().get("/ssf/streams").then().statusCode(401);
        }
        // a query is not part of what a proof is made for
        given().header("Authorization", "DPoP " + token)
                .header("DPoP", proof(key, token, "GET", Transmitters.ISSUER + "/streams"))
                .when().get("/ssf/streams?stream_id=none").then().statusCode(404);
    }

    private static String proof(ECKey key, String token, String method, String url) throws Exception {
        SignedJWT jwt = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.ES256).type(new JOSEObjectType("dpop+jwt")).jwk(key.toPublicJWK())
                        .build(),
                new JWTClaimsSet.Builder().jwtID(UUID.randomUUID().toString()).claim("htm", method).claim("htu", url)
                        .issueTime(new Date())
                        .claim("ath", Base64URL.encode(MessageDigest.getInstance("SHA-256")
                                .digest(token.getBytes(StandardCharsets.US_ASCII))).toString())
                        .build());
        jwt.sign(new ECDSASigner(key));
        return jwt.serialize();
    }

    /** Two authorization servers: one with metadata and keys, one with an introspection endpoint. */
    @ApplicationScoped
    public static class AuthorizationServers {

        static final RSAKey KEY = key();

        void routes(@Observes Router router) {
            router.get("/as/.well-known/openid-configuration").handler(ctx -> ctx.json(
                    new JsonObject().put("issuer", JWT_ISSUER).put("jwks_uri", JWT_ISSUER + "/keys")));
            router.get("/as/keys").handler(ctx -> ctx.response().putHeader("Content-Type", "application/json")
                    .end(new JWKSet(KEY).toString()));
            router.post("/as2/introspect").handler(ctx -> {
                ctx.request().body().onSuccess(body -> {
                    boolean known = body.toString().contains("token=opaque-read")
                            && ctx.request().getHeader("Authorization") != null;
                    ctx.json(known
                            ? new JsonObject().put("active", true).put("iss", OPAQUE_ISSUER).put("client_id", "reader")
                                    .put("sub", "reader").put("aud", Transmitters.ISSUER).put("scope", "ssf.read")
                            : new JsonObject().put("active", false));
                });
                ctx.request().resume();
            });
        }

        static String token(String clientId, String subject, String audience, String scope, RSAKey key)
                throws JOSEException {
            return token(clientId, subject, audience, scope, key, null);
        }

        /** @param confirmation the {@code cnf} of a token that is bound to a key, {@code null} for none */
        static String token(String clientId, String subject, String audience, String scope, RSAKey key,
                Map<String, Object> confirmation) throws JOSEException {
            SignedJWT jwt = new SignedJWT(
                    new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).type(new JOSEObjectType("at+jwt"))
                            .build(),
                    new JWTClaimsSet.Builder().issuer(JWT_ISSUER).subject(subject).audience(audience)
                            .claim("client_id", clientId).claim("scope", scope).claim("cnf", confirmation)
                            .expirationTime(Date.from(Instant.now().plusSeconds(300))).build());
            jwt.sign(new RSASSASigner(key));
            return jwt.serialize();
        }

        private static RSAKey key() {
            try {
                return new RSAKeyGenerator(2048).keyID("as-1").generate();
            } catch (JOSEException e) {
                throw new IllegalStateException(e);
            }
        }
    }
}
