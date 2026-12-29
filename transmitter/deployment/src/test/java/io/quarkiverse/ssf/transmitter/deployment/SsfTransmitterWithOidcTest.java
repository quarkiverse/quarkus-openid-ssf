package io.quarkiverse.ssf.transmitter.deployment;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;

import java.time.Instant;
import java.util.Date;
import java.util.Map;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;

import io.quarkus.security.identity.SecurityIdentity;
import io.quarkus.test.QuarkusUnitTest;
import io.quarkus.vertx.http.runtime.security.QuarkusHttpUser;
import io.restassured.http.ContentType;
import io.vertx.ext.web.Router;

/**
 * The transmitter in an application that {@code quarkus-oidc} protects as a whole: every
 * path needs a bearer token of the OpenID provider. The endpoints of the transmitter are
 * answered ahead of the authentication of Quarkus and know their receivers themselves, so
 * the token of a receiver is none the OpenID provider has to know, and a token of the
 * OpenID provider is no receiver.
 */
public class SsfTransmitterWithOidcTest {

    static final RSAKey KEY = OidcTestKey.KEY;

    @RegisterExtension
    static final QuarkusUnitTest TEST = Transmitters.test(Api.class, OidcTestKey.class)
            .overrideConfigKey("quarkus.openid-ssf.transmitter.jdbc.enabled", "false")
            // a provider that is known by its key only: nothing is read from it at the start
            .overrideConfigKey("quarkus.oidc.tenant-enabled", "true")
            .overrideConfigKey("quarkus.oidc.public-key", OidcTestKey.publicKey())
            .overrideConfigKey("quarkus.http.auth.permission.all.paths", "/*")
            .overrideConfigKey("quarkus.http.auth.permission.all.policy", "authenticated");

    @Test
    @DisplayName("The application is protected by the OpenID provider")
    void applicationIsProtected() throws Exception {
        given().when().get("/api/hello").then().statusCode(401);
        given().auth().oauth2(Transmitters.TOKEN).when().get("/api/hello").then().statusCode(401);
        given().auth().oauth2(userToken()).when().get("/api/hello").then().statusCode(200).body(equalTo("alice"));
    }

    @Test
    @DisplayName("The endpoints of the transmitter answer without the OpenID provider, and to their receivers")
    void transmitterKnowsItsReceivers() throws Exception {
        given().when().get("/.well-known/ssf-configuration/ssf").then().statusCode(200);
        given().when().get("/ssf/jwks").then().statusCode(200);
        given().auth().oauth2(Transmitters.TOKEN).contentType(ContentType.JSON)
                .body(Map.of("delivery", Map.of("method", "urn:ietf:rfc:8936")))
                .when().post("/ssf/streams").then().statusCode(201);
        given().auth().oauth2(Transmitters.TOKEN).when().get("/ssf/streams").then().statusCode(200);
        given().when().get("/ssf/streams").then().statusCode(401);
        // a user of the application is no receiver
        given().auth().oauth2(userToken()).when().get("/ssf/streams").then().statusCode(401);
    }

    @Test
    @DisplayName("A path below the issuer that is no endpoint of the transmitter is the application's, and protected")
    void otherPathsBelowTheIssuer() throws Exception {
        given().auth().oauth2(Transmitters.TOKEN).when().get("/ssf/nothing").then().statusCode(401);
        given().auth().oauth2(userToken()).when().get("/ssf/nothing").then().statusCode(404);
    }

    private static String userToken() throws JOSEException {
        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(KEY.getKeyID()).build(),
                new JWTClaimsSet.Builder().issuer("https://login.example").subject("alice")
                        .claim("preferred_username", "alice")
                        .issueTime(new Date())
                        .expirationTime(Date.from(Instant.now().plusSeconds(300))).build());
        jwt.sign(new RSASSASigner(KEY));
        return jwt.serialize();
    }

    @ApplicationScoped
    public static class Api {

        void routes(@Observes Router router) {
            router.get("/api/hello").handler(ctx -> {
                SecurityIdentity identity = ((QuarkusHttpUser) ctx.user()).getSecurityIdentity();
                ctx.response().end(identity.getPrincipal().getName());
            });
        }
    }
}
