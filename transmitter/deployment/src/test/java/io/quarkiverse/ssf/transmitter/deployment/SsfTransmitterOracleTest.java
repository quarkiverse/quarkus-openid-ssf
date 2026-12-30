package io.quarkiverse.ssf.transmitter.deployment;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkus.test.QuarkusUnitTest;

/** {@link SsfTransmitterDatabaseScenario} on Oracle Database, in a container of the Dev Services. */
@Tag(SsfTransmitterDatabaseScenario.TAG)
public class SsfTransmitterOracleTest extends SsfTransmitterDatabaseScenario {

    @RegisterExtension
    static final QuarkusUnitTest TEST = on("oracle", "gvenzl/oracle-free:23-slim-faststart");

    @Override
    String productName() {
        return "Oracle";
    }
}
