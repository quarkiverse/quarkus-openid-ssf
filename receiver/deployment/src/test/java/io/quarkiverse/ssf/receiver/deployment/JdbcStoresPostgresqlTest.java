package io.quarkiverse.ssf.receiver.deployment;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkus.test.QuarkusUnitTest;

/** {@link JdbcStoresDatabaseScenario} on PostgreSQL, in a container of the Dev Services. */
@Tag(JdbcStoresDatabaseScenario.TAG)
public class JdbcStoresPostgresqlTest extends JdbcStoresDatabaseScenario {

    @RegisterExtension
    static final QuarkusUnitTest TEST = on("postgresql", "postgres:17-alpine");

    @Override
    String productName() {
        return "PostgreSQL";
    }
}
