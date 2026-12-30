package io.quarkiverse.ssf.transmitter.deployment;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkus.test.QuarkusUnitTest;

/** {@link SsfTransmitterDatabaseScenario} on PostgreSQL, in a container of the Dev Services. */
@Tag(SsfTransmitterDatabaseScenario.TAG)
public class SsfTransmitterPostgresqlTest extends SsfTransmitterDatabaseScenario {

    @RegisterExtension
    static final QuarkusUnitTest TEST = on("postgresql", "postgres:17-alpine");

    @Override
    String productName() {
        return "PostgreSQL";
    }
}
