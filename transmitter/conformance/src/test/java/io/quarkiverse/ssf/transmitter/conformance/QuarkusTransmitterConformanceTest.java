package io.quarkiverse.ssf.transmitter.conformance;

import java.util.Set;

import jakarta.inject.Inject;

import org.easyssf.test.conformance.ConformanceApiClient.PlanModule;
import org.easyssf.test.conformance.ConformanceSuite;
import org.easyssf.test.conformance.transmitter.AbstractTransmitterConformanceTest;
import org.easyssf.transmitter.SsfTransmitter;

import io.quarkus.test.common.TestResourceScope;
import io.quarkus.test.common.WithTestResource;

/**
 * The transmitter plans against the Quarkus transmitter under test: the application of
 * this module, which is the extension and its configuration. {@link ConformanceSuiteResource}
 * starts the suite and gives the application its issuer. The subclasses carry
 * {@code @QuarkusTest}: Quarkus registers only the annotated class itself as a bean.
 *
 * <p>
 * The application is started once for all plans, where the Spring Boot counterpart of
 * easyssf starts it anew for every module. A module gets a transmitter without streams
 * all the same: the streams of the module before are deleted.
 */
@WithTestResource(value = ConformanceSuiteResource.class, scope = TestResourceScope.MATCHING_RESOURCES)
abstract class QuarkusTransmitterConformanceTest extends AbstractTransmitterConformanceTest {

    @Inject
    SsfTransmitter transmitter;

    @Override
    protected String issuer(ConformanceSuite suite) {
        return ConformanceSuiteResource.issuer(suite);
    }

    @Override
    protected String accessToken() {
        return ConformanceSuiteResource.ACCESS_TOKEN;
    }

    @Override
    protected Set<String> acceptedResults(PlanModule module) {
        // a receiver has one stream here: the second create is answered with 409
        return POLL_ENDPOINT_PER_STREAM_MODULE.equals(module.name()) ? Set.of("PASSED", "SKIPPED")
                : super.acceptedResults(module);
    }

    @Override
    protected void beforeModule(ConformanceSuite suite, PlanModule module) {
        transmitter.streamManagementService().deleteStreams();
    }
}
