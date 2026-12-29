package io.quarkiverse.ssf.transmitter.deployment;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Map;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;

import org.easyssf.core.caep.SsfCaepEvent;
import org.easyssf.core.event.SsfSubject;
import org.easyssf.transmitter.SsfTransmitter;
import org.easyssf.transmitter.stream.SsfSubjectMatcher;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkus.test.QuarkusUnitTest;
import io.restassured.http.ContentType;

/**
 * Subjects that stand for another: with {@code match-subjects-by-origin} a receiver that
 * added a trust domain gets the events of its workloads, and a {@link SsfSubjectMatcher}
 * bean of the application adds its own rule to that.
 */
public class SsfSubjectMatcherTest {

    @RegisterExtension
    static final QuarkusUnitTest TEST = Transmitters.test(Team.class)
            .overrideConfigKey("quarkus.openid-ssf.transmitter.jdbc.enabled", "false")
            .overrideConfigKey("quarkus.openid-ssf.transmitter.default-subjects", "NONE")
            .overrideConfigKey("quarkus.openid-ssf.transmitter.match-subjects-by-origin", "true");

    @Inject
    SsfTransmitter transmitter;

    @Test
    @DisplayName("The subject of a trust domain stands for its workloads, and for no other subject")
    void origin() {
        String streamId = streamWith(Map.of("format", "uri", "uri", "wimse://trust.example.com"));
        assertEquals(1, publish(SsfSubject.uri("wimse://trust.example.com/workload/payment")));
        assertEquals(0, publish(SsfSubject.uri("wimse://other.example.com/workload/payment")));
        assertEquals(0, publish(SsfSubject.email("alice@trust.example.com")));
        assertEquals(1, Transmitters.poll(streamId).size());
        delete(streamId);
    }

    @Test
    @DisplayName("A SsfSubjectMatcher bean of the application is asked besides the one of the property")
    void matcherOfTheApplication() {
        String streamId = streamWith(Team.SUBJECT);
        assertEquals(1, publish(SsfSubject.email("alice@team.example")));
        assertEquals(0, publish(SsfSubject.email("bob@other.example")));
        assertEquals(1, Transmitters.poll(streamId).size());
        delete(streamId);
    }

    private int publish(SsfSubject subject) {
        return transmitter.publish(SsfCaepEvent.builder(Transmitters.EVENT_TYPE).build(), subject).size();
    }

    private static String streamWith(Map<String, Object> subject) {
        String streamId = (String) Transmitters.createPollStream().get("stream_id");
        // REST Assured sends the colon percent-encoded, which is the same endpoint
        given().auth().oauth2(Transmitters.TOKEN).contentType(ContentType.JSON)
                .body(Map.of("stream_id", streamId, "subject", subject))
                .when().post("/ssf/subjects:add")
                .then().statusCode(200);
        return streamId;
    }

    private static void delete(String streamId) {
        given().auth().oauth2(Transmitters.TOKEN).when().delete("/ssf/streams?stream_id=" + streamId)
                .then().statusCode(204);
    }

    /** Everybody with an address of the team is a member of it. */
    @Singleton
    public static class Team implements SsfSubjectMatcher {

        static final Map<String, Object> SUBJECT = Map.of("format", "opaque", "id", "team");

        @Override
        public List<Map<String, Object>> standingFor(SsfSubject subject) {
            return (subject.raw().get("email") instanceof String email && email.endsWith("@team.example"))
                    ? List.of(SUBJECT)
                    : List.of();
        }
    }
}
