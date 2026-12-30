package io.quarkiverse.ssf.transmitter.runtime;

import java.util.List;

import jakarta.annotation.Priority;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;

import org.easyssf.transmitter.SsfTransmitter;
import org.easyssf.transmitter.http.SsfTransmitterEndpoints;
import org.easyssf.transmitter.registry.SsfTransmitters;
import org.easyssf.transmitter.settings.SsfTransmitterSettings;
import org.jboss.logging.Logger;

import io.quarkiverse.ssf.transmitter.runtime.http.SsfTransmitterRoute;
import io.quarkus.runtime.StartupEvent;

/**
 * Builds the transmitters once the application is up, so that a configuration error
 * fails the start instead of the first request, and the outbox of a transmitter is
 * delivered from without waiting for one. A transmitter starts its work when it is built
 * and stops when the container disposes of its bean.
 *
 * <p>
 * Ahead of the receiver extension (priority 200): in an application that is a receiver of
 * its own transmitter the endpoints answer when the receiver looks for the metadata.
 */
@ApplicationScoped
public class SsfTransmitterLifecycle {

    private static final Logger LOG = Logger.getLogger(SsfTransmitterLifecycle.class);

    @Inject
    SsfTransmitterConfig config;

    @Inject
    Instance<SsfTransmitters> transmitters;

    @Inject
    Instance<SsfTransmitterEndpoints> endpoints;

    @Inject
    Instance<SsfTransmitterSettings> settings;

    @Inject
    SsfTransmitterRoute route;

    void onStart(@Observes @Priority(100) StartupEvent event) {
        if (!config.enabled()) {
            LOG.info("quarkus.openid-ssf.transmitter.enabled=false: the SSF transmitter is disabled");
            return;
        }
        if (config.issuer().filter(value -> !value.isBlank()).isPresent()) {
            // also where the application has a store or an authenticator of its own
            SsfTransmitterProducers.validateConfigured(config, settings.get());
        }
        List<String> issuers = transmitters.get().all().map(SsfTransmitter::getIssuer).sorted().toList();
        SsfTransmitterEndpoints served = endpoints.get();
        SsfTransmitterProducers.applyDefaults(served, config);
        route.serve(served);
        LOG.infof("SSF transmitters in service: %s", issuers);
    }
}
