package io.quarkiverse.ssf.receiver.deployment;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkus.test.QuarkusUnitTest;

/** {@link JdbcStoresDatabaseScenario} on Microsoft SQL Server, in a container of the Dev Services. */
@Tag(JdbcStoresDatabaseScenario.TAG)
public class JdbcStoresSqlServerTest extends JdbcStoresDatabaseScenario {

    @RegisterExtension
    static final QuarkusUnitTest TEST = on("mssql", "mcr.microsoft.com/mssql/server:2022-latest");

    /**
     * SQL Server compares text without its trailing spaces, so easyssf ends an identifier
     * with {@code |} there: whoever reads the tables by other means has to know.
     */
    @Override
    String stored(String identifier) {
        return identifier + "|";
    }

    @Override
    String productName() {
        return "Microsoft SQL Server";
    }
}
