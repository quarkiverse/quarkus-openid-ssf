package io.quarkiverse.ssf.transmitter.runtime.health;

import java.util.Optional;

import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;

import org.easyssf.core.support.SsfUris;
import org.easyssf.transmitter.outbox.SsfOutboxHealth;
import org.easyssf.transmitter.outbox.SsfOutboxStore;
import org.eclipse.microprofile.health.HealthCheck;
import org.eclipse.microprofile.health.HealthCheckResponse;
import org.eclipse.microprofile.health.HealthCheckResponseBuilder;

import io.quarkiverse.ssf.transmitter.runtime.SsfTransmitterConfig;
import io.smallrye.health.api.Wellness;

/**
 * Health of the SSF transmitter: whether its outbox can be read. Without it nothing can
 * be queued or delivered. A wellness check ({@code /q/health/well}), like the one of the
 * receiver. Registered when {@code quarkus-smallrye-health} is present.
 *
 * <p>
 * How many SETs wait or were given up is not health, that is what the metrics are for.
 * The check is easyssf's {@link SsfOutboxHealth}: it looks one entry up by its identifier,
 * and its answer is kept for ten seconds.
 */
@Wellness
@Singleton
public class SsfTransmitterHealthCheck implements HealthCheck {

    @Inject
    SsfTransmitterConfig config;

    @Inject
    Instance<SsfOutboxStore> outbox;

    private volatile SsfOutboxHealth health;

    @Override
    public HealthCheckResponse call() {
        if (!config.enabled()) {
            return HealthCheckResponse.named("SSF transmitter").up().withData("status", "disabled").build();
        }
        SsfOutboxHealth health = this.health;
        if (health == null) {
            // the outbox is asked for when the transmitter is; two of these at once do no harm
            health = new SsfOutboxHealth(outbox.get());
            this.health = health;
        }
        Optional<RuntimeException> failure = health.failure();
        HealthCheckResponseBuilder response = HealthCheckResponse.named("SSF transmitter").status(failure.isEmpty());
        config.issuer().ifPresent(issuer -> response.withData("issuer", SsfUris.forMessage(issuer)));
        // by its type, whatever it is: a store quotes what the database said, and the store may be one of
        // the application, with words of its own
        failure.ifPresent(error -> response.withData("outboxError", error.getClass().getName()));
        return response.build();
    }
}
