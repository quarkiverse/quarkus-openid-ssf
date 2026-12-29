package io.quarkiverse.ssf.transmitter.deployment;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import jakarta.enterprise.inject.Produces;
import jakarta.inject.Inject;
import jakarta.inject.Named;
import jakarta.inject.Singleton;

import org.easyssf.transmitter.SsfTransmitter;
import org.easyssf.transmitter.auth.FixedTokenSsfReceiverAuthenticator;
import org.easyssf.transmitter.auth.SsfReceiverAuthenticator;
import org.easyssf.transmitter.outbox.SsfOutboxStore;
import org.easyssf.transmitter.registry.SsfTransmitters;
import org.easyssf.transmitter.set.NimbusSsfSetSigner;
import org.easyssf.transmitter.settings.SsfTransmitterSettings;
import org.easyssf.transmitter.stream.SsfStreamStore;
import org.easyssf.transmitter.stream.SsfStreamSubjectStore;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkus.test.QuarkusUnitTest;

/**
 * An application with a transmitter for each of its tenants: no issuer is configured, the
 * transmitters are beans of the application built with the shared stores of the
 * extension, and the application says which receiver may call which.
 */
public class SsfMultiTenantTransmittersTest {

    static final String TENANTS = "http://localhost:8081/tenants/";

    @RegisterExtension
    static final QuarkusUnitTest TEST = new QuarkusUnitTest()
            .withApplicationRoot(jar -> jar.addClasses(Tenants.class))
            .overrideConfigKey("quarkus.openid-ssf.receiver.enabled", "false")
            .overrideConfigKey("quarkus.keycloak.devservices.enabled", "false")
            .overrideConfigKey("quarkus.oidc.tenant-enabled", "false")
            .overrideConfigKey("quarkus.openid-ssf.transmitter.jdbc.enabled", "false");

    @Inject
    SsfTransmitters transmitters;

    @Test
    @DisplayName("Every transmitter bean is served below its issuer, with its own receivers")
    void transmittersOfTheApplication() {
        assertTrue(transmitters.resolve(TENANTS + "a").isPresent());
        assertEquals(Set.of(TENANTS + "a", TENANTS + "b"),
                transmitters.all().map(SsfTransmitter::getIssuer).collect(Collectors.toSet()));
        given().when().get("/.well-known/ssf-configuration/tenants/a")
                .then().statusCode(200).body("issuer", equalTo(TENANTS + "a"));
        given().when().get("/.well-known/ssf-configuration/tenants/b")
                .then().statusCode(200).body("issuer", equalTo(TENANTS + "b"));
        given().when().get("/.well-known/ssf-configuration/tenants/c").then().statusCode(404);

        given().auth().oauth2("token-a").when().get("/tenants/a/streams").then().statusCode(200);
        given().auth().oauth2("token-a").when().get("/tenants/b/streams").then().statusCode(401);
    }

    @Singleton
    public static class Tenants {

        @Produces
        @Singleton
        @Named("a")
        SsfTransmitter tenantA(SsfStreamStore streams, SsfStreamSubjectStore subjects, SsfOutboxStore outbox) {
            return transmitter("a", streams, subjects, outbox);
        }

        @Produces
        @Singleton
        @Named("b")
        SsfTransmitter tenantB(SsfStreamStore streams, SsfStreamSubjectStore subjects, SsfOutboxStore outbox) {
            return transmitter("b", streams, subjects, outbox);
        }

        @Produces
        @Singleton
        SsfReceiverAuthenticator authenticator() {
            return SsfReceiverAuthenticator.anyOf(List.of(
                    SsfReceiverAuthenticator.forIssuer(TENANTS + "a",
                            new FixedTokenSsfReceiverAuthenticator("receiver", "token-a")),
                    SsfReceiverAuthenticator.forIssuer(TENANTS + "b",
                            new FixedTokenSsfReceiverAuthenticator("receiver", "token-b"))));
        }

        private static SsfTransmitter transmitter(String tenant, SsfStreamStore streams, SsfStreamSubjectStore subjects,
                SsfOutboxStore outbox) {
            return SsfTransmitter.builder(SsfTransmitterSettings.builder(TENANTS + tenant).build(),
                    NimbusSsfSetSigner.generate())
                    .streamStore(streams).subjectStore(subjects).outboxStore(outbox).build();
        }
    }
}
