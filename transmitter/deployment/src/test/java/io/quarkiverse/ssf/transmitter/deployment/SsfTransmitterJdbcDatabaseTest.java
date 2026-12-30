package io.quarkiverse.ssf.transmitter.deployment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import java.util.Map;

import jakarta.inject.Inject;

import org.easyssf.core.jdbc.SsfJdbcDatabase;
import org.easyssf.transmitter.jdbc.JdbcSsfStreamStore;
import org.easyssf.transmitter.stream.SsfStreamStore;
import org.eclipse.microprofile.config.ConfigProvider;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkiverse.ssf.transmitter.runtime.SsfTransmitterConfig;
import io.quarkus.test.QuarkusUnitTest;
import io.smallrye.config.SmallRyeConfig;

/**
 * {@code jdbc.database} says which database the one of the datasource is to be taken for,
 * where its JDBC driver reports a name of its own: here the H2 of the Dev Services is
 * named as what it is, and the stores work as without the property.
 */
public class SsfTransmitterJdbcDatabaseTest {

    @RegisterExtension
    static final QuarkusUnitTest TEST = Transmitters.test()
            .overrideConfigKey("quarkus.openid-ssf.transmitter.jdbc.database", "h2");

    @Inject
    SsfTransmitterConfig config;

    @Inject
    SsfStreamStore streamStore;

    @Test
    @DisplayName("The database of the configuration is the one the stores are made for")
    void databaseOfTheConfiguration() {
        assertEquals(SsfJdbcDatabase.H2, config.jdbc().database().orElseThrow());
        assertInstanceOf(JdbcSsfStreamStore.class, streamStore);
        String streamId = (String) Transmitters.createPollStream().get("stream_id");
        assertEquals(0, Transmitters.poll(streamId).size());
    }

    @Test
    @DisplayName("Every database is named in the configuration as the documentation writes it")
    void namesOfTheDatabases() {
        // as the configuration of the extension converts the value of the property
        SmallRyeConfig converter = ConfigProvider.getConfig().unwrap(SmallRyeConfig.class);
        Map.of("h2", SsfJdbcDatabase.H2, "postgresql", SsfJdbcDatabase.POSTGRESQL, "mysql", SsfJdbcDatabase.MYSQL,
                "mariadb", SsfJdbcDatabase.MARIADB, "oracle", SsfJdbcDatabase.ORACLE, "sqlserver",
                SsfJdbcDatabase.SQLSERVER)
                .forEach((name, database) -> assertEquals(database, converter.convert(name, SsfJdbcDatabase.class), name));
    }
}
