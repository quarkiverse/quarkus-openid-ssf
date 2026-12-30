package io.quarkiverse.ssf.transmitter.conformance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Set;

import javax.sql.DataSource;

import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;

import org.easyssf.test.conformance.ConformanceApiClient.PlanModule;
import org.easyssf.test.conformance.ConformanceSuite;
import org.easyssf.test.conformance.transmitter.AbstractTransmitterConformanceTest;
import org.easyssf.transmitter.SsfTransmitter;
import org.easyssf.transmitter.jdbc.JdbcSsfStreamStore;
import org.easyssf.transmitter.stream.SsfStreamStore;
import org.junit.jupiter.api.BeforeAll;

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

    @Inject
    SsfStreamStore streamStore;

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

    @Inject
    Instance<DataSource> dataSource;

    /**
     * With one of the profiles {@code store-*} the transmitter keeps its streams and its
     * outbox in the database the profile names: said here, so that a run that was meant
     * for a database and ran in memory fails.
     */
    @BeforeAll
    void storeIsTheOneOfTheRun() throws SQLException {
        String store = System.getProperty("cts.store");
        if (store == null || store.isBlank()) {
            return;
        }
        assertInstanceOf(JdbcSsfStreamStore.class, streamStore);
        try (Connection connection = dataSource.get().getConnection()) {
            assertEquals(store, connection.getMetaData().getDatabaseProductName());
        }
    }

    @Override
    protected void beforeModule(ConformanceSuite suite, PlanModule module) {
        transmitter.streamManagementService().deleteStreams();
    }
}
