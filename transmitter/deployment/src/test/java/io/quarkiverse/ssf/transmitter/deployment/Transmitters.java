package io.quarkiverse.ssf.transmitter.deployment;

import static io.restassured.RestAssured.given;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import org.easyssf.core.event.SsfEventTypes;
import org.jboss.shrinkwrap.api.spec.JavaArchive;

import io.quarkus.test.QuarkusUnitTest;
import io.restassured.http.ContentType;

/** What the tests of the transmitter share: its configuration and requests of a receiver. */
final class Transmitters {

    /** Below a path, so that the metadata is at the well-known path before it. */
    static final String ISSUER = "http://localhost:8081/ssf";

    static final String TOKEN = "receiver-secret";

    static final String EVENT_TYPE = SsfEventTypes.CAEP_SESSION_REVOKED;

    private Transmitters() {
    }

    /** A transmitter with the receiver {@code demo}; the receiver extension, on the class path too, is off. */
    static QuarkusUnitTest test(Class<?>... classes) {
        return test(jar -> {
        }, classes);
    }

    /** As {@link #test(Class...)}, with more in the archive of the application than classes. */
    static QuarkusUnitTest test(Consumer<JavaArchive> archive, Class<?>... classes) {
        return new QuarkusUnitTest()
                .withApplicationRoot(jar -> archive.accept(jar.addClasses(Transmitters.class).addClasses(classes)))
                .overrideConfigKey("quarkus.openid-ssf.receiver.enabled", "false")
                // quarkus-oidc is on the class path for SsfTransmitterWithOidcTest only
                .overrideConfigKey("quarkus.keycloak.devservices.enabled", "false")
                .overrideConfigKey("quarkus.oidc.tenant-enabled", "false")
                .overrideConfigKey("quarkus.openid-ssf.transmitter.issuer", ISSUER)
                .overrideConfigKey("quarkus.openid-ssf.transmitter.events-supported",
                        "CaepSessionRevoked,CaepCredentialChange")
                .overrideConfigKey("quarkus.openid-ssf.transmitter.receivers.demo.access-token", TOKEN)
                .overrideConfigKey("quarkus.openid-ssf.transmitter.receivers.demo.audience", "https://receiver.example");
    }

    /** Creates a stream that is polled, as the receiver {@code demo}. */
    static Map<String, Object> createPollStream() {
        return given().auth().oauth2(TOKEN).contentType(ContentType.JSON)
                .body(Map.of("delivery", Map.of("method", "urn:ietf:rfc:8936"), "events_requested", List.of(EVENT_TYPE)))
                .when().post("/ssf/streams")
                .then().statusCode(201)
                .extract().jsonPath().getMap("$");
    }

    /** Polls a stream once and acknowledges nothing. */
    static Map<String, String> poll(String streamId) {
        return given().auth().oauth2(TOKEN).contentType(ContentType.JSON)
                .body(Map.of("returnImmediately", true))
                .when().post("/ssf/poll/" + streamId)
                .then().statusCode(200)
                .extract().jsonPath().getMap("sets");
    }
}
