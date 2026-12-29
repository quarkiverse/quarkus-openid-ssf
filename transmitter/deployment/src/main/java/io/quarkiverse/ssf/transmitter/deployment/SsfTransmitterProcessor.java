package io.quarkiverse.ssf.transmitter.deployment;

import org.jboss.logging.Logger;

import io.quarkiverse.ssf.transmitter.runtime.SsfTransmitterLifecycle;
import io.quarkiverse.ssf.transmitter.runtime.SsfTransmitterProducers;
import io.quarkiverse.ssf.transmitter.runtime.http.SsfTransmitterRoute;
import io.quarkiverse.ssf.transmitter.runtime.store.InMemorySsfTransmitterStoresProducer;
import io.quarkus.arc.deployment.AdditionalBeanBuildItem;
import io.quarkus.deployment.Capabilities;
import io.quarkus.deployment.Capability;
import io.quarkus.deployment.annotations.BuildProducer;
import io.quarkus.deployment.annotations.BuildStep;
import io.quarkus.deployment.builditem.FeatureBuildItem;
import io.quarkus.deployment.builditem.IndexDependencyBuildItem;

class SsfTransmitterProcessor {

    private static final Logger LOG = Logger.getLogger(SsfTransmitterProcessor.class);

    private static final String FEATURE = "ssf-transmitter";

    /** The optional integrations; named by string so that their classes are only loaded when wanted. */
    private static final String MICROMETER_METRICS_CLASS = "io.quarkiverse.ssf.transmitter.runtime.metrics.MicrometerSsfTransmitterMetricsProducer";
    private static final String JDBC_STORES_PRODUCER_CLASS = "io.quarkiverse.ssf.transmitter.runtime.jdbc.JdbcSsfTransmitterStoresProducer";
    private static final String OIDC_TENANTS_CLASS = "io.quarkiverse.ssf.transmitter.runtime.oidc.OidcSsfTenantVerifiers";
    private static final String HEALTH_CHECK_CLASS = "io.quarkiverse.ssf.transmitter.runtime.health.SsfTransmitterHealthCheck";

    @BuildStep
    FeatureBuildItem feature() {
        return new FeatureBuildItem(FEATURE);
    }

    /** easyssf's types in Jandex, so that application code can use them in bean and resource signatures. */
    @BuildStep
    void indexEasyssf(BuildProducer<IndexDependencyBuildItem> index) {
        index.produce(new IndexDependencyBuildItem("org.easyssf", "easyssf-core"));
        index.produce(new IndexDependencyBuildItem("org.easyssf", "easyssf-transmitter"));
        index.produce(new IndexDependencyBuildItem("org.easyssf", "easyssf-transmitter-jdbc"));
    }

    @BuildStep
    AdditionalBeanBuildItem registerBeans() {
        return AdditionalBeanBuildItem.builder()
                .setUnremovable()
                .addBeanClasses(
                        SsfTransmitterProducers.class,
                        SsfTransmitterLifecycle.class,
                        SsfTransmitterRoute.class)
                .build();
    }

    /**
     * The stores of the transmitters: streams, subjects and the outbox are kept in the
     * default datasource when {@code quarkus-agroal} is present, in memory otherwise.
     */
    @BuildStep
    AdditionalBeanBuildItem registerStores(Capabilities capabilities) {
        if (capabilities.isPresent(Capability.AGROAL)) {
            LOG.debug("quarkus-agroal detected, the state of the SSF transmitter can be kept in the default datasource");
            return AdditionalBeanBuildItem.builder().setUnremovable().addBeanClass(JDBC_STORES_PRODUCER_CLASS).build();
        }
        return AdditionalBeanBuildItem.builder().setUnremovable()
                .addBeanClass(InMemorySsfTransmitterStoresProducer.class).build();
    }

    @BuildStep
    AdditionalBeanBuildItem registerMicrometerMetrics(Capabilities capabilities) {
        if (!capabilities.isPresent(Capability.METRICS)) {
            return null;
        }
        return AdditionalBeanBuildItem.builder().setUnremovable().addBeanClass(MICROMETER_METRICS_CLASS).build();
    }

    /**
     * With {@code quarkus-oidc} a receiver can be a client of the OpenID provider of a
     * tenant of the application, and its tokens are verified by that tenant.
     */
    @BuildStep
    AdditionalBeanBuildItem registerOidcTenants(Capabilities capabilities) {
        if (!capabilities.isPresent(Capability.OIDC)) {
            return null;
        }
        return AdditionalBeanBuildItem.builder().setUnremovable().addBeanClass(OIDC_TENANTS_CLASS).build();
    }

    @BuildStep
    AdditionalBeanBuildItem registerHealthCheck(Capabilities capabilities) {
        if (!capabilities.isPresent(Capability.SMALLRYE_HEALTH)) {
            return null;
        }
        return AdditionalBeanBuildItem.builder().setUnremovable().addBeanClass(HEALTH_CHECK_CLASS).build();
    }
}
