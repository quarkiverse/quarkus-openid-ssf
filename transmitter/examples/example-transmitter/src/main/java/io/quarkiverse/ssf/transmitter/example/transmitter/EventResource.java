package io.quarkiverse.ssf.transmitter.example.transmitter;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import jakarta.inject.Inject;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;

import org.easyssf.core.caep.SsfCaepEvent;
import org.easyssf.core.event.SsfEventTypes;
import org.easyssf.core.event.SsfInitiatingEntity;
import org.easyssf.core.event.SsfSubject;
import org.easyssf.transmitter.SsfTransmitter;

/**
 * What happens to the users of the application. It is open to everybody: this is a demo,
 * an application would publish from where it ends sessions and changes credentials.
 */
@Path("/users/{user}")
@Produces(MediaType.APPLICATION_JSON)
public class EventResource {

    @Inject
    SsfTransmitter transmitter;

    /**
     * All sessions of a user are ended: every stream that asked for the event and follows
     * the user gets a SET (CAEP 1.0, section 3.1).
     */
    @POST
    @Path("/revoke-sessions")
    public Map<String, Object> revokeSessions(@PathParam("user") String user) {
        return publish(user, SsfCaepEvent.builder(SsfEventTypes.CAEP_SESSION_REVOKED)
                .eventTimestamp(Instant.now())
                .initiatingEntity(SsfInitiatingEntity.ADMIN)
                .reasonAdmin("en", "Sessions ended by an administrator")
                .build());
    }

    /** The password of a user was changed (CAEP 1.0, section 3.3). */
    @POST
    @Path("/change-password")
    public Map<String, Object> changePassword(@PathParam("user") String user) {
        return publish(user, SsfCaepEvent.builder(SsfEventTypes.CAEP_CREDENTIAL_CHANGE)
                .eventTimestamp(Instant.now())
                .credentialType("password")
                .changeType("update")
                .initiatingEntity(SsfInitiatingEntity.USER)
                .build());
    }

    private Map<String, Object> publish(String user, SsfCaepEvent event) {
        // one SET for each stream that gets the event; none if no stream wants it
        List<String> sets = transmitter.publish(event, SsfSubject.issSub(transmitter.getIssuer(), user));
        return Map.of("user", user, "event", event.eventType(), "sets", sets);
    }
}
