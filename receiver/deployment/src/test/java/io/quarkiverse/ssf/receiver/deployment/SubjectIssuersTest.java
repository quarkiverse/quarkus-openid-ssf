package io.quarkiverse.ssf.receiver.deployment;

import static io.restassured.RestAssured.given;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.equalTo;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import jakarta.enterprise.inject.Produces;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;

import org.easyssf.core.event.SsfSubjectIdentifiers;
import org.easyssf.receiver.event.SsfEventContext;
import org.easyssf.receiver.event.SsfEventHandler;
import org.easyssf.receiver.revocation.InMemorySsfTokenRevocationStore;
import org.easyssf.receiver.revocation.SsfTokenRevocationEventHandler;
import org.easyssf.receiver.revocation.SsfTokenRevocationStore;
import org.easyssf.receiver.transmitter.SsfTransmitters;
import org.easyssf.test.TestTransmitter;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkus.test.QuarkusUnitTest;
import io.restassured.RestAssured;
import io.restassured.config.EncoderConfig;
import io.restassured.http.ContentType;

/**
 * {@code subject-issuers}: a transmitter that is not the issuer of the tokens, an SSF
 * service next to the identity provider, is told the issuer it is responsible for. Its
 * events take effect on the tokens of that issuer and of its own only: easyssf's
 * {@link SsfTokenRevocationEventHandler} ignores a subject that names another issuer.
 */
public class SubjectIssuersTest {

    private static final String IDENTITY_PROVIDER = "https://idp.example/realms/users";

    private static final String OTHER_TENANT = "https://idp.example/realms/other";

    @RegisterExtension
    static final QuarkusUnitTest TEST = new QuarkusUnitTest()
            .setArchiveProducer(() -> TestTransmitters.archive(Beans.class, CapturingHandler.class))
            .setBeforeAllCustomizer(() -> TestTransmitters.addPushStream(TestTransmitters.DEFAULT, TestTransmitters.start()))
            .setAfterAllCustomizer(TestTransmitters::stop)
            .overrideConfigKey("quarkus.openid-ssf.receiver.transmitter-issuer",
                    TestTransmitters.ref(TestTransmitters.issuerProperty(TestTransmitters.DEFAULT)))
            .overrideConfigKey("quarkus.openid-ssf.receiver.expected-audience", TestTransmitter.AUDIENCE)
            .overrideConfigKey("quarkus.openid-ssf.receiver.subject-issuers", IDENTITY_PROVIDER)
            .overrideConfigKey("quarkus.openid-ssf.receiver.stream-management", "TRANSMITTER")
            .overrideConfigKey("quarkus.openid-ssf.receiver.stream-id",
                    TestTransmitters.ref(TestTransmitters.streamIdProperty(TestTransmitters.DEFAULT)))
            .overrideConfigKey("quarkus.openid-ssf.receiver.transmitter-access-token", TestTransmitter.ACCESS_TOKEN);

    @Inject
    SsfTransmitters transmitters;

    @Inject
    SsfTokenRevocationStore revocations;

    @Inject
    CapturingHandler handler;

    @BeforeAll
    static void registerSeceventEncoder() {
        RestAssured.config = RestAssured.config().encoderConfig(
                EncoderConfig.encoderConfig().encodeContentTypeAs("application/secevent+jwt", ContentType.TEXT));
    }

    private static void push(String issuer, String subject) {
        String set = TestTransmitters.current().set("CaepSessionRevoked", SsfSubjectIdentifiers.issSub(issuer, subject));
        given().header("Content-Type", "application/secevent+jwt").body(set)
                .when().post("/ssf/push")
                .then().statusCode(202);
    }

    @Test
    @DisplayName("The transmitter and the handlers know the issuers the transmitter is responsible for")
    void issuersOfTheTransmitter() {
        String transmitterIssuer = TestTransmitters.current().issuer();
        assertThat(transmitters.primary().orElseThrow().getSubjectIssuers(),
                containsInAnyOrder(transmitterIssuer, IDENTITY_PROVIDER));
        assertThat(transmitters.subjectIssuers(transmitterIssuer),
                containsInAnyOrder(transmitterIssuer, IDENTITY_PROVIDER));

        push(IDENTITY_PROVIDER, "alice");
        assertThat(handler.subjectIssuers.get(handler.subjectIssuers.size() - 1),
                containsInAnyOrder(transmitterIssuer, IDENTITY_PROVIDER));
    }

    @Test
    @DisplayName("An event revokes the tokens of a configured issuer, not those of another one")
    void eventsOfOtherIssuersAreIgnored() {
        Instant issuedAt = Instant.now().minusSeconds(60);
        push(IDENTITY_PROVIDER, "bob");
        assertThat(revocations.isRevoked(IDENTITY_PROVIDER, null, "bob", issuedAt), equalTo(true));

        push(OTHER_TENANT, "carol");
        assertThat(revocations.isRevoked(OTHER_TENANT, null, "carol", issuedAt), equalTo(false));
    }

    public static class Beans {

        @Produces
        @Singleton
        SsfTokenRevocationStore revocationStore() {
            return new InMemorySsfTokenRevocationStore(Duration.ofMinutes(10));
        }

        @Produces
        @Singleton
        SsfTokenRevocationEventHandler revocationEventHandler(SsfTokenRevocationStore store) {
            return new SsfTokenRevocationEventHandler(store, List.of("CaepSessionRevoked"));
        }
    }

    @Singleton
    public static class CapturingHandler implements SsfEventHandler {
        final List<Set<String>> subjectIssuers = new CopyOnWriteArrayList<>();

        @Override
        public void handle(SsfEventContext eventContext) {
            subjectIssuers.add(eventContext.subjectIssuers());
        }
    }
}
