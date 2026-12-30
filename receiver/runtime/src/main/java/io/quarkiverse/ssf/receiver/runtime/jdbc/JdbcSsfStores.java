package io.quarkiverse.ssf.receiver.runtime.jdbc;

import java.util.List;

import javax.sql.DataSource;

import org.easyssf.core.jdbc.DataSourceSsfJdbcOperations;
import org.easyssf.core.jdbc.SsfJdbcMigrator;
import org.easyssf.core.jdbc.SsfJdbcOperations;
import org.easyssf.receiver.jdbc.JdbcSsfSchema;
import org.jboss.logging.Logger;

import io.quarkiverse.ssf.receiver.runtime.SsfReceiverConfig;
import io.quarkus.arc.InjectableInstance;

/**
 * What the JDBC store producers share: whether the state of the receiver goes to the
 * default datasource, and the hint of the schema errors.
 */
final class JdbcSsfStores {

    static final String SCHEMA_HINT = "set quarkus.openid-ssf.receiver.jdbc.initialize-schema=true to have "
            + "it created or upgraded on startup, or quarkus.openid-ssf.receiver.jdbc.enabled=false to keep the state "
            + "of the receiver in memory";

    private static final Logger LOG = Logger.getLogger(JdbcSsfStores.class);

    private JdbcSsfStores() {
    }

    /**
     * @return why the state is kept in memory, {@code null} if the default datasource is
     *         to be used
     */
    static String inMemoryReason(SsfReceiverConfig.Jdbc jdbc, InjectableInstance<DataSource> dataSource) {
        if (!jdbc.enabled()) {
            return "quarkus.openid-ssf.receiver.jdbc.enabled=false";
        }
        if (!dataSource.isResolvable() || !dataSource.getHandle().getBean().isActive()) {
            return "no default datasource is configured";
        }
        return null;
    }

    /** The default datasource, under the name {@code jdbc.database} gives its database, if any. */
    static SsfJdbcOperations operations(InjectableInstance<DataSource> dataSource, SsfReceiverConfig.Jdbc jdbc) {
        return new DataSourceSsfJdbcOperations(dataSource.get()).withDatabase(jdbc.database().orElse(null));
    }

    /**
     * Brings the tables of the receiver to the schema of the release with
     * {@code jdbc.initialize-schema=true}: all tables of the stores, by the numbered
     * migrations of easyssf, each applied once (also by one of several instances that
     * start together). With {@code false} tables the library versioned have to be at the
     * version of the release; an installation with a migration tool of its own has no
     * rows of the receiver in the version table and is taken at its word.
     *
     * @return whether the tables may be created and changed
     */
    static boolean prepareSchema(SsfJdbcOperations operations, SsfReceiverConfig.Jdbc jdbc) {
        String tablePrefix = jdbc.tablePrefix();
        if (jdbc.initializeSchema()) {
            List<SsfJdbcMigrator.Migration> applied = JdbcSsfSchema.migrate(operations, tablePrefix);
            if (!applied.isEmpty()) {
                LOG.infof("Brought the tables of the SSF receiver to schema version %s: %s",
                        applied.get(applied.size() - 1).version(),
                        applied.stream().map(migration -> migration.version() + " " + migration.description()).toList());
            }
            return true;
        }
        String mismatch = JdbcSsfSchema.mismatch(operations, tablePrefix);
        if (mismatch != null) {
            throw new IllegalStateException("The tables of the SSF receiver are not at the schema of this release: "
                    + mismatch + ". Apply the scripts in " + JdbcSsfSchema.MIGRATION_LOCATION
                    + ", or set quarkus.openid-ssf.receiver.jdbc.initialize-schema=true to have them applied on startup");
        }
        return false;
    }
}
