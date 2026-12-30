package io.quarkiverse.ssf.transmitter.runtime.jdbc;

import java.time.InstantSource;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.locks.ReentrantLock;

import javax.sql.DataSource;

import jakarta.enterprise.inject.Instance;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import jakarta.transaction.Status;
import jakarta.transaction.Synchronization;
import jakarta.transaction.TransactionSynchronizationRegistry;

import org.easyssf.core.jdbc.DataSourceSsfJdbcOperations;
import org.easyssf.core.jdbc.SsfJdbcMigrator;
import org.easyssf.core.jdbc.SsfJdbcOperations;
import org.easyssf.transmitter.SsfTransmitterCustomizer;
import org.easyssf.transmitter.jdbc.JdbcSsfOutboxStore;
import org.easyssf.transmitter.jdbc.JdbcSsfReceiverRegistrationStore;
import org.easyssf.transmitter.jdbc.JdbcSsfStreamStore;
import org.easyssf.transmitter.jdbc.JdbcSsfStreamSubjectStore;
import org.easyssf.transmitter.jdbc.JdbcSsfTransmitterLock;
import org.easyssf.transmitter.jdbc.JdbcSsfTransmitterSchema;
import org.easyssf.transmitter.jdbc.SsfJdbcDialect;
import org.easyssf.transmitter.jdbc.SsfTransmitterJdbcStatements;
import org.easyssf.transmitter.lock.SsfTransmitterLock;
import org.easyssf.transmitter.outbox.InMemorySsfOutboxStore;
import org.easyssf.transmitter.outbox.SsfOutboxStore;
import org.easyssf.transmitter.receiver.InMemorySsfReceiverRegistrationStore;
import org.easyssf.transmitter.receiver.SsfReceiverRegistrationStore;
import org.easyssf.transmitter.settings.SsfTransmitterSettings;
import org.easyssf.transmitter.stream.InMemorySsfStreamStore;
import org.easyssf.transmitter.stream.InMemorySsfStreamSubjectStore;
import org.easyssf.transmitter.stream.SsfStreamStore;
import org.easyssf.transmitter.stream.SsfStreamSubjectStore;
import org.jboss.logging.Logger;

import io.quarkiverse.ssf.transmitter.runtime.SsfTransmitterConfig;
import io.quarkiverse.ssf.transmitter.runtime.SsfTransmitterProducers;
import io.quarkus.arc.DefaultBean;
import io.quarkus.arc.InjectableInstance;

/**
 * The stores of the transmitters with {@code quarkus-agroal}: streams, their subjects
 * and the outbox are kept in the default datasource of the application, so that a
 * transmitter survives a restart and runs on several instances, which deliver from one
 * outbox. Falls back to the stores in memory when {@code jdbc.enabled=false} or no
 * default datasource is configured. Registered by the deployment processor instead of
 * the in-memory producer when Agroal is present. The counterpart of easyssf's
 * {@code SsfTransmitterJdbcAutoConfiguration} for Spring Boot.
 *
 * <p>
 * The connections of Agroal take part in the JTA transaction of the calling thread: an
 * event published in a {@code @Transactional} method is queued with what caused it, and
 * pushed right after the commit.
 */
@Singleton
public class JdbcSsfTransmitterStoresProducer {

    private static final Logger LOG = Logger.getLogger(JdbcSsfTransmitterStoresProducer.class);

    private static final String PREFIX = "quarkus.openid-ssf.transmitter.jdbc.";

    @Inject
    SsfTransmitterConfig config;

    @Inject
    Instance<SsfTransmitterSettings> settings;

    @Inject
    InjectableInstance<DataSource> dataSource;

    @Inject
    Instance<SsfJdbcDialect> dialect;

    @Inject
    Instance<SsfTransmitterJdbcStatements> statements;

    @Inject
    Instance<SsfTransmitterLock> lock;

    @Inject
    Instance<TransactionSynchronizationRegistry> transactions;

    private final ReentrantLock opening = new ReentrantLock();

    private boolean opened;

    private Database database;

    @Produces
    @Singleton
    @DefaultBean
    public SsfStreamStore streamStore() {
        Database database = database();
        return (database != null) ? new JdbcSsfStreamStore(database.operations(), database.statements())
                : new InMemorySsfStreamStore();
    }

    @Produces
    @Singleton
    @DefaultBean
    public SsfStreamSubjectStore subjectStore() {
        Database database = database();
        return (database != null) ? new JdbcSsfStreamSubjectStore(database.operations(), database.statements())
                : new InMemorySsfStreamSubjectStore();
    }

    @Produces
    @Singleton
    @DefaultBean
    public SsfOutboxStore outboxStore() {
        Database database = database();
        return (database != null)
                ? new JdbcSsfOutboxStore(database.operations(), database.statements(), InstantSource.system())
                : new InMemorySsfOutboxStore();
    }

    /** The receivers in the database with {@code jdbc.store-receivers}, in memory otherwise. */
    @Produces
    @Singleton
    @DefaultBean
    public SsfReceiverRegistrationStore receiverRegistrationStore() {
        Database database = config.jdbc().storeReceivers() ? database() : null;
        SsfReceiverRegistrationStore store = (database != null)
                ? new JdbcSsfReceiverRegistrationStore(database.operations(), database.statements())
                : new InMemorySsfReceiverRegistrationStore();
        SsfTransmitterProducers.registerConfigured(store, config, settings);
        return store;
    }

    /**
     * Gives the transmitter of the configuration what only a database has: the lock the
     * instances of the application share, so that one of them at a time claims what is
     * due, and the push after the commit of the transaction an event was published in.
     */
    @Produces
    @Singleton
    public SsfTransmitterCustomizer jdbcCustomizer() {
        return builder -> {
            Database database = database();
            if (database == null) {
                return;
            }
            if (!lock.isResolvable()) {
                builder.lock(new JdbcSsfTransmitterLock(database.operations(), database.statements(),
                        InstantSource.system()));
            }
            if (transactions.isResolvable()) {
                builder.afterCommit(new AfterCommit(transactions.get()));
            }
        };
    }

    /** @return the database with its tables in place, {@code null} if the state is kept in memory */
    private Database database() {
        opening.lock();
        try {
            if (!opened) {
                database = open();
                opened = true;
            }
            return database;
        } finally {
            opening.unlock();
        }
    }

    private Database open() {
        SsfTransmitterConfig.Jdbc jdbc = config.jdbc();
        if (!jdbc.enabled()) {
            LOG.debugf("The state of the SSF transmitter is kept in memory, %senabled=false", PREFIX);
            return null;
        }
        if (!dataSource.isResolvable() || !dataSource.getHandle().getBean().isActive()) {
            LOG.debug("The state of the SSF transmitter is kept in memory, no default datasource is configured");
            return null;
        }
        // under the name jdbc.database gives the database, where it is to be taken for another one
        SsfJdbcOperations operations = new DataSourceSsfJdbcOperations(dataSource.get())
                .withDatabase(jdbc.database().orElse(null));
        String tablePrefix = jdbc.tablePrefix();
        List<SsfJdbcMigrator.Migration> applied;
        try {
            applied = JdbcSsfTransmitterSchema.prepare(operations, tablePrefix, jdbc.initializeSchema());
        } catch (IllegalStateException e) {
            // what is wrong and which script puts it right is easyssf's, the settings that do are the extension's
            throw new IllegalStateException(e.getMessage() + ", or set " + PREFIX + "initialize-schema=true to have "
                    + "that done on startup, or " + PREFIX + "enabled=false to keep the state of the transmitter in "
                    + "memory", e);
        }
        if (!applied.isEmpty()) {
            LOG.infof("Brought the tables of the SSF transmitter to schema version %s: %s",
                    applied.get(applied.size() - 1).version(),
                    applied.stream().map(migration -> migration.version() + " " + migration.description()).toList());
        }
        LOG.infof("Streams and undelivered SETs of the SSF transmitter are kept in the tables %s*", tablePrefix);
        SsfJdbcDialect sql = dialect.isResolvable() ? dialect.get() : SsfJdbcDialect.of(operations.databaseProductName());
        return new Database(operations, statements.isResolvable() ? statements.get() : sql.statements(tablePrefix));
    }

    private record Database(SsfJdbcOperations operations, SsfTransmitterJdbcStatements statements) {
    }

    /**
     * Runs a task when the JTA transaction of the calling thread has committed, and at
     * once if there is none; not at all after a rollback.
     */
    private record AfterCommit(TransactionSynchronizationRegistry transactions) implements Executor {

        @Override
        public void execute(Runnable task) {
            if (transactions.getTransactionStatus() != Status.STATUS_ACTIVE) {
                task.run();
                return;
            }
            transactions.registerInterposedSynchronization(new Synchronization() {
                @Override
                public void beforeCompletion() {
                }

                @Override
                public void afterCompletion(int status) {
                    if (status == Status.STATUS_COMMITTED) {
                        task.run();
                    }
                }
            });
        }
    }
}
