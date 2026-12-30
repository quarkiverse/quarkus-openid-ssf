package io.quarkiverse.ssf.transmitter.deployment;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkus.test.QuarkusUnitTest;

/** {@link SsfTransmitterDatabaseScenario} on Microsoft SQL Server, in a container of the Dev Services. */
@Tag(SsfTransmitterDatabaseScenario.TAG)
public class SsfTransmitterSqlServerTest extends SsfTransmitterDatabaseScenario {

    @RegisterExtension
    static final QuarkusUnitTest TEST = on("mssql", "mcr.microsoft.com/mssql/server:2022-latest");

    @Override
    String productName() {
        return "Microsoft SQL Server";
    }
}
