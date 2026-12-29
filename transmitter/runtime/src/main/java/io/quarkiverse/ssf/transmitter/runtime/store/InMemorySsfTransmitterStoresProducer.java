package io.quarkiverse.ssf.transmitter.runtime.store;

import jakarta.enterprise.inject.Instance;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;

import org.easyssf.transmitter.outbox.InMemorySsfOutboxStore;
import org.easyssf.transmitter.outbox.SsfOutboxStore;
import org.easyssf.transmitter.receiver.InMemorySsfReceiverRegistrationStore;
import org.easyssf.transmitter.receiver.SsfReceiverRegistrationStore;
import org.easyssf.transmitter.settings.SsfTransmitterSettings;
import org.easyssf.transmitter.stream.InMemorySsfStreamStore;
import org.easyssf.transmitter.stream.InMemorySsfStreamSubjectStore;
import org.easyssf.transmitter.stream.SsfStreamStore;
import org.easyssf.transmitter.stream.SsfStreamSubjectStore;

import io.quarkiverse.ssf.transmitter.runtime.SsfTransmitterConfig;
import io.quarkiverse.ssf.transmitter.runtime.SsfTransmitterProducers;
import io.quarkus.arc.DefaultBean;

/**
 * The stores of the transmitters in memory, for an application without
 * {@code quarkus-agroal}: streams, their subjects, the outbox and the receiver
 * registrations are gone with the application, and every instance has its own.
 */
@Singleton
public class InMemorySsfTransmitterStoresProducer {

    @Inject
    SsfTransmitterConfig config;

    @Inject
    Instance<SsfTransmitterSettings> settings;

    @Produces
    @Singleton
    @DefaultBean
    public SsfStreamStore streamStore() {
        return new InMemorySsfStreamStore();
    }

    @Produces
    @Singleton
    @DefaultBean
    public SsfStreamSubjectStore subjectStore() {
        return new InMemorySsfStreamSubjectStore();
    }

    @Produces
    @Singleton
    @DefaultBean
    public SsfOutboxStore outboxStore() {
        return new InMemorySsfOutboxStore();
    }

    @Produces
    @Singleton
    @DefaultBean
    public SsfReceiverRegistrationStore receiverRegistrationStore() {
        SsfReceiverRegistrationStore store = new InMemorySsfReceiverRegistrationStore();
        SsfTransmitterProducers.registerConfigured(store, config, settings);
        return store;
    }
}
