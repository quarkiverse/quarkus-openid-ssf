package io.quarkiverse.ssf.transmitter.conformance;

import java.time.Instant;
import java.util.Map;

import jakarta.enterprise.inject.Instance;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Singleton;

import org.easyssf.core.caep.SsfCaepEvent;
import org.easyssf.core.event.SsfSubject;
import org.easyssf.core.event.SsfSubjectIdentifiers;
import org.easyssf.transmitter.SsfTransmitter;
import org.easyssf.transmitter.SsfTransmitterCustomizer;
import org.jboss.logging.Logger;

/**
 * What the transmitter under test has that an application would not: the module of the
 * CAEP Interoperability Profile asks for a verification and then waits for CAEP events.
 * Nobody is there to trigger them, so the verification request does.
 */
@Singleton
public class CaepEventsOnVerification {

    private static final Logger LOG = Logger.getLogger(CaepEventsOnVerification.class);

    private static final SsfSubject USER = SsfSubject
            .from(SsfSubjectIdentifiers.issSub("https://idp.example.com", "user-1234"));

    @Produces
    @Singleton
    SsfTransmitterCustomizer caepEventsOnVerification(Instance<SsfTransmitter> transmitter) {
        // looked up when a verification is asked for: the transmitter is built with this customizer
        return builder -> builder.verificationListener(stream -> {
            publish(transmitter.get());
            LOG.infof("Published the CAEP events for stream %s", stream.streamId());
        });
    }

    private static void publish(SsfTransmitter transmitter) {
        long now = Instant.now().getEpochSecond();
        Map<String, Object> reason = Map.of("en", "Triggered for the conformance test");
        transmitter.publish(SsfCaepEvent.of("CaepSessionRevoked",
                Map.of("event_timestamp", now, "initiating_entity", "admin", "reason_admin", reason)), USER);
        transmitter.publish(SsfCaepEvent.of("CaepCredentialChange", Map.of("event_timestamp", now, "credential_type",
                "password", "change_type", "update", "initiating_entity", "user", "reason_admin", reason)), USER);
        transmitter.publish(SsfCaepEvent.of("CaepDeviceComplianceChange",
                Map.of("event_timestamp", now, "previous_status", "compliant", "current_status", "not-compliant",
                        "initiating_entity", "policy", "reason_admin", reason)),
                USER);
        transmitter.publish(SsfCaepEvent.of("CaepRiskLevelChange",
                Map.of("event_timestamp", now, "principal", "USER", "previous_level", "LOW", "current_level", "HIGH",
                        "risk_reason", "PASSWORD_FOUND_IN_DATA_BREACH", "initiating_entity", "system")),
                USER);
    }
}
