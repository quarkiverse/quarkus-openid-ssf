package io.quarkiverse.ssf.receiver.deployment;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkus.test.QuarkusUnitTest;

/** {@link JdbcStoresDatabaseScenario} on Oracle Database, in a container of the Dev Services. */
@Tag(JdbcStoresDatabaseScenario.TAG)
public class JdbcStoresOracleTest extends JdbcStoresDatabaseScenario {

    @RegisterExtension
    static final QuarkusUnitTest TEST = on("oracle", "gvenzl/oracle-free:23-slim-faststart");

    @Override
    String productName() {
        return "Oracle";
    }
}
