package io.quarkiverse.ssf.transmitter.deployment;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.hasItem;

import java.time.Instant;
import java.util.Date;
import java.util.Map;

import jakarta.enterprise.inject.Produces;
import jakarta.inject.Singleton;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;

import io.quarkiverse.ssf.transmitter.runtime.oidc.SsfOidcTenant;
import io.quarkus.oidc.Tenant;
import io.quarkus.oidc.TenantIdentityProvider;
import io.quarkus.test.QuarkusUnitTest;
import io.restassured.http.ContentType;

/**
 * Receivers that are clients of the OpenID provider of the application
 * ({@code receivers.<name>.oidc-tenant}): their access tokens are verified by
 * {@code quarkus-oidc}, with the tenant the users of the application are verified with or
 * with one of its own, and easyssf decides from the claims which receiver it is and what
 * it may do. Both providers are known by their key only, so nothing is read from them.
 */
public class SsfOidcTenantReceiversTest {

    static final String ISSUER = "https://login.example";

    static final String PARTNER_ISSUER = "https://partners.example";

    static final String RECEIVERS = "quarkus.openid-ssf.transmitter.receivers.";

    @RegisterExtension
    static final QuarkusUnitTest TEST = Transmitters.test(OidcTestKey.class, Tenants.class)
            .overrideConfigKey("quarkus.openid-ssf.transmitter.jdbc.enabled", "false")
            .overrideConfigKey("quarkus.oidc.tenant-enabled", "true")
            .overrideConfigKey("quarkus.oidc.public-key", OidcTestKey.publicKey())
            .overrideConfigKey("quarkus.oidc.token.issuer", ISSUER)
            .overrideConfigKey("quarkus.oidc.partners.public-key", OidcTestKey.publicKey())
            .overrideConfigKey("quarkus.oidc.partners.token.issuer", PARTNER_ISSUER)
            .overrideConfigKey(RECEIVERS + "acme.oidc-tenant", "default")
            .overrideConfigKey(RECEIVERS + "acme.client-id", "acme-client")
            .overrideConfigKey(RECEIVERS + "acme.audience", "https://acme.example")
            .overrideConfigKey(RECEIVERS + "reader.oidc-tenant", "partners")
            .overrideConfigKey(RECEIVERS + "reader.access", "READ");

    @Test
    @DisplayName("A token of the default tenant for a client that is a receiver is the receiver, with its registration")
    void defaultTenant() throws Exception {
        String token = token(ISSUER, "acme-client", "acme-client", Transmitters.ISSUER, "ssf.manage", OidcTestKey.KEY);
        given().auth().oauth2(token).contentType(ContentType.JSON)
                .body(Map.of("delivery", Map.of("method", "urn:ietf:rfc:8936")))
                .when().post("/ssf/streams")
                .then().statusCode(201).body("aud", hasItem("https://acme.example"));
        // the receiver with a fixed token next to it
        given().auth().oauth2(Transmitters.TOKEN).when().get("/ssf/streams").then().statusCode(200);
    }

    @Test
    @DisplayName("A tenant the application declares has receivers too, by the name of the receiver as client")
    void namedTenant() throws Exception {
        String token = token(PARTNER_ISSUER, "reader", "reader", Transmitters.ISSUER, "ssf.manage", OidcTestKey.KEY);
        given().auth().oauth2(token).when().get("/ssf/streams").then().statusCode(200);
        // the registration of the receiver allows less than the token
        given().auth().oauth2(token).contentType(ContentType.JSON)
                .body(Map.of("delivery", Map.of("method", "urn:ietf:rfc:8936")))
                .when().post("/ssf/streams")
                .then().statusCode(403);
    }

    @Test
    @DisplayName("What the tenant refuses is no receiver: another key, expired, the issuer of another tenant")
    void refusedByTheTenant() throws Exception {
        RSAKey other = new RSAKeyGenerator(2048).keyID(OidcTestKey.KEY.getKeyID()).generate();
        given().auth().oauth2(token(ISSUER, "acme-client", "acme-client", Transmitters.ISSUER, "ssf.manage", other))
                .when().get("/ssf/streams").then().statusCode(401);
        given().auth().oauth2(token(ISSUER, "acme-client", "acme-client", Transmitters.ISSUER, "ssf.manage",
                OidcTestKey.KEY, Instant.now().minusSeconds(600)))
                .when().get("/ssf/streams").then().statusCode(401);
        // a client of the default tenant with a token of the other one, and the other way round
        given().auth().oauth2(token(PARTNER_ISSUER, "acme-client", "acme-client", Transmitters.ISSUER, "ssf.manage",
                OidcTestKey.KEY)).when().get("/ssf/streams").then().statusCode(401);
        given().auth().oauth2(token(ISSUER, "reader", "reader", Transmitters.ISSUER, "ssf.manage", OidcTestKey.KEY))
                .when().get("/ssf/streams").then().statusCode(401);
    }

    @Test
    @DisplayName("A good token of the tenant that is not one of a receiver for the transmitter is refused")
    void refusedByTheTransmitter() throws Exception {
        // of a user, of a client that is no receiver, for another API
        given().auth().oauth2(token(ISSUER, "acme-client", "alice", Transmitters.ISSUER, "ssf.manage", OidcTestKey.KEY))
                .when().get("/ssf/streams").then().statusCode(401);
        given().auth().oauth2(token(ISSUER, "other-client", "other-client", Transmitters.ISSUER, "ssf.manage",
                OidcTestKey.KEY)).when().get("/ssf/streams").then().statusCode(401);
        given().auth().oauth2(token(ISSUER, "acme-client", "acme-client", "https://api.example", "ssf.manage",
                OidcTestKey.KEY)).when().get("/ssf/streams").then().statusCode(401);
        // without a scope of the transmitter
        given().auth().oauth2(token(ISSUER, "acme-client", "acme-client", Transmitters.ISSUER, "profile",
                OidcTestKey.KEY)).when().get("/ssf/streams").then().statusCode(403);
    }

    private static String token(String issuer, String clientId, String subject, String audience, String scope,
            RSAKey key) throws JOSEException {
        return token(issuer, clientId, subject, audience, scope, key, Instant.now().plusSeconds(300));
    }

    private static String token(String issuer, String clientId, String subject, String audience, String scope,
            RSAKey key, Instant expiresAt) throws JOSEException {
        SignedJWT jwt = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).type(new JOSEObjectType("at+jwt"))
                        .build(),
                new JWTClaimsSet.Builder().issuer(issuer).subject(subject).audience(audience)
                        .claim("client_id", clientId).claim("scope", scope)
                        .issueTime(Date.from(expiresAt.minusSeconds(300)))
                        .expirationTime(Date.from(expiresAt)).build());
        jwt.sign(new RSASSASigner(key));
        return jwt.serialize();
    }

    /** The tenant next to the default one, which quarkus-oidc makes for an injection point only. */
    public static class Tenants {

        @Produces
        @Singleton
        SsfOidcTenant partners(@Tenant("partners") TenantIdentityProvider provider) {
            return new SsfOidcTenant("partners", provider);
        }
    }
}
