package io.quarkiverse.ssf.transmitter.runtime.metrics;

import jakarta.enterprise.inject.Produces;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;

import org.easyssf.transmitter.metrics.MicrometerSsfTransmitterMetrics;
import org.easyssf.transmitter.metrics.SsfTransmitterMetrics;

import io.micrometer.core.instrument.MeterRegistry;
import io.quarkiverse.ssf.transmitter.runtime.SsfTransmitterConfig;

/**
 * Records what the transmitters do with Micrometer ({@code easyssf.transmitter.*}), when
 * {@code quarkus-micrometer} is present (registered by the deployment processor): the
 * SETs they make and the streams that get none, pushes and how long receivers take,
 * polls, SETs that were given up, and what waits in the outbox.
 */
@Singleton
public class MicrometerSsfTransmitterMetricsProducer {

    @Inject
    SsfTransmitterConfig config;

    @Produces
    @Singleton
    public SsfTransmitterMetrics metrics(MeterRegistry meterRegistry) {
        if (!config.metrics().enabled()) {
            return SsfTransmitterMetrics.NOOP;
        }
        MicrometerSsfTransmitterMetrics metrics = new MicrometerSsfTransmitterMetrics(meterRegistry);
        metrics.setOutboxCountsMaxAge(config.metrics().outboxCountsMaxAge());
        return metrics;
    }
}
