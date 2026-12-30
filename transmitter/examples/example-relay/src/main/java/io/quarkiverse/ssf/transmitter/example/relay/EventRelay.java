package io.quarkiverse.ssf.transmitter.example.relay;

import java.util.List;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import org.easyssf.core.event.SsfEventTypes;
import org.easyssf.core.event.SsfSubject;
import org.easyssf.receiver.event.SsfEventContext;
import org.easyssf.receiver.event.SsfEventHandler;
import org.easyssf.transmitter.SsfTransmitter;
import org.jboss.logging.Logger;

/**
 * Passes on what the application hears from the transmitter it is a receiver of: every
 * event of a SET that was verified is published again by the transmitter of the
 * application, for the streams of the services behind it, if it is of a type that
 * transmitter supports.
 *
 * <p>
 * The SET a service gets is a new one. Its issuer is this application, it is signed with
 * the key of this application and has a {@code jti} of its own; the service trusts the
 * application, and need not know the upstream transmitter. The event and its subject are
 * the ones that came in. An application whose services know users in another way maps
 * the subject here.
 *
 * <p>
 * Like every handler it may be called twice for one SET, when another handler failed and
 * the SET was delivered again. So it publishes under the idempotency key of the SET it
 * received, its issuer and {@code jti}: the transmitter makes the same SET of it for a
 * service both times, and the service gets it once.
 *
 * <p>
 * {@code SsfTransmitter} here is the one of easyssf-transmitter, the transmitter the
 * application is; the receiver side has a class of the same simple name for the
 * transmitter it listens to.
 */
@ApplicationScoped
public class EventRelay implements SsfEventHandler {

    private static final Logger LOG = Logger.getLogger(EventRelay.class);

    @Inject
    SsfTransmitter transmitter;

    @Override
    public void handle(SsfEventContext eventContext) {
        for (String eventType : eventContext.eventTypes()) {
            if (!transmitter.getSettings().eventsSupported().contains(eventType)) {
                continue;
            }
            SsfSubject subject = eventContext.subjectFor(eventType);
            // one SET for each stream that wants the event; none if no service asked for it
            List<String> sets = transmitter.publish(eventType, subject, eventContext.eventFor(eventType),
                    eventContext.idempotencyKey());
            LOG.infof("%s of SET %s passed on as %d SET(s) %s", SsfEventTypes.aliasOf(eventType),
                    eventContext.eventToken().jti(), sets.size(), sets);
        }
    }
}
