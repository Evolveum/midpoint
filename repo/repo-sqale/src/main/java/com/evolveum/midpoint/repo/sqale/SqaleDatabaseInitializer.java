/*
 * Copyright (C) 2010-2026 Evolveum and contributors
 *
 * Licensed under the EUPL-1.2 or later.
 */

package com.evolveum.midpoint.repo.sqale;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import javax.sql.DataSource;

import org.jetbrains.annotations.NotNull;

import com.evolveum.midpoint.repo.sqale.qmodel.common.QGlobalMetadata;
import com.evolveum.midpoint.util.exception.SystemException;
import com.evolveum.midpoint.util.logging.Trace;
import com.evolveum.midpoint.util.logging.TraceManager;

/**
 * Creates the native PostgreSQL schema (repository or audit) when midPoint starts against an empty database.
 *
 * Initialization is enabled by `midpoint.repository.initialize` and `midpoint.audit.initialize`
 * (in `config.xml` or as system properties).
 * Scripts are the same ones that are distributed in `doc/config/sql/native` and run by Ninja `run-sql --create`,
 * see {@link SqaleUtils.VersionedComponent#createScripts}.
 *
 * Whether the creation scripts are run depends only on the version records in `m_global_metadata`
 * and on the emptiness of the database:
 *
 * * If the version record of the component exists, the component is already initialized
 * and the scripts are not run.
 * * If the database does not contain any tables (in the schemas on the search path), it is empty
 * and the scripts are run.
 * * If audit shares the database with the initialized repository, the audit scripts are run.
 * * Otherwise the database is not empty (e.g. partially initialized or used by something else),
 * the scripts are not run and a warning is logged.
 *
 * The check and the scripts run under a PostgreSQL advisory lock, so only one process initializes the database
 * when more processes start at the same time; the others wait and then find the database initialized.
 */
public class SqaleDatabaseInitializer {

    private static final Trace LOGGER = TraceManager.getTrace(SqaleDatabaseInitializer.class);

    private static final String SCRIPTS_RESOURCE_DIRECTORY = "sql/native/";

    /**
     * Key of the session-level advisory lock held during the initialization ("mpdbinit" in ASCII).
     * Advisory locks are per database, so the same key is used for both repository and audit.
     */
    private static final long INITIALIZATION_LOCK_KEY = 0x6D706462696E6974L;

    /**
     * Maximum time to wait for the lock held by another process.
     * TODO review: the value of the timeout (5 minutes); is it necessary at all?
     */
    private static final int INITIALIZATION_LOCK_TIMEOUT_SECONDS = 300;

    private final DataSource dataSource;
    private final SqaleUtils.VersionedComponent component;

    public SqaleDatabaseInitializer(
            @NotNull DataSource dataSource, @NotNull SqaleUtils.VersionedComponent component) {
        this.dataSource = dataSource;
        this.component = component;
    }

    /** Runs the creation scripts for the component if the database is empty, otherwise skips initialization. */
    public void initializeIfEmpty() {
        LOGGER.info("Checking whether the database for {} needs initialization.", component.humanReadableName);
        try (Connection connection = dataSource.getConnection()) {
            // The scripts call procedures (apply_change, apply_audit_change) that COMMIT inside,
            // which PostgreSQL doesn't allow in an explicit transaction, so auto-commit is required.
            boolean autoCommit = connection.getAutoCommit();
            connection.setAutoCommit(true);
            try {
                lock(connection);
                try {
                    if (shouldInitialize(connection)) {
                        executeScripts(connection);
                    }
                } finally {
                    unlock(connection);
                }
            } finally {
                connection.setAutoCommit(autoCommit);
            }
        } catch (SQLException | IOException e) {
            throw new SystemException("Couldn't initialize the database for " + component.humanReadableName
                    + ": " + e.getMessage() + ". If the database was partially initialized,"
                    + " it must be cleaned up (e.g. by dropping the schema) before the next start.", e);
        }
    }

    /**
     * Logs a warning if the component is not initialized in the database, used when the initialization is not enabled.
     * A failure of the check is only logged, so it never stops the startup.
     */
    public void warnIfNotInitialized() {
        try (Connection connection = dataSource.getConnection()) {
            if (!isInitialized(connection, component)) {
                LOGGER.warn("Database for {} is not initialized (version record '{}' is missing) and its initialization"
                                + " is not enabled. Run the creation scripts manually"
                                + " or enable the 'initialize' option.",
                        component.humanReadableName, component.label);
            }
        } catch (SQLException e) {
            LOGGER.warn("Couldn't check whether the database for {} is initialized: {}",
                    component.humanReadableName, e.getMessage(), e);
        }
    }

    /**
     * Acquires the lock, fails if it is not possible, because the initialization must not run without it.
     */
    private void lock(Connection connection) {
        LOGGER.debug("Acquiring database initialization lock, waiting if it is held by another process.");
        try (PreparedStatement stmt = connection.prepareStatement("SELECT pg_advisory_lock(?)")) {
            stmt.setLong(1, INITIALIZATION_LOCK_KEY);
            stmt.setQueryTimeout(INITIALIZATION_LOCK_TIMEOUT_SECONDS);
            stmt.execute();
        } catch (SQLException e) {
            throw new SystemException("Couldn't acquire database initialization lock for "
                    + component.humanReadableName + " (another process may still be initializing the database): "
                    + e.getMessage(), e);
        }
    }

    /** Releases the lock. */
    private void unlock(Connection connection) {
        try (PreparedStatement stmt = connection.prepareStatement("SELECT pg_advisory_unlock(?)")) {
            stmt.setLong(1, INITIALIZATION_LOCK_KEY);
            stmt.execute();
        } catch (SQLException e) {
            LOGGER.warn("Couldn't release database initialization lock for {}: {}",
                    component.humanReadableName, e.getMessage(), e);
        }
    }

    private void executeScripts(Connection connection) throws IOException, SQLException {
        LOGGER.info("Initializing the database for {}.", component.humanReadableName);
        for (String script : component.createScripts) {
            executeScript(connection, script);
        }
        LOGGER.info("Database for {} initialized.", component.humanReadableName);
    }

    /** Returns true if the creation scripts should be run. */
    private boolean shouldInitialize(Connection connection) throws SQLException {
        if (isInitialized(connection, component)) {
            LOGGER.info("Database for {} is already initialized, skipping initialization.",
                    component.humanReadableName);
            return false;
        }

        if (!hasAnyTable(connection)) {
            return true;
        }

        if (component == SqaleUtils.VersionedComponent.AUDIT
                && isInitialized(connection, SqaleUtils.VersionedComponent.REPOSITORY)) {
            // Audit shares the database with the repository, audit tables are added to it.
            return true;
        }

        LOGGER.warn("Database initialization for {} was requested, but the database is not empty"
                        + " and doesn't contain initialized {}. Skipping initialization,"
                        + " the database must be cleaned up (e.g. by dropping the schema) or re-initialized.",
                component.humanReadableName, component.humanReadableName);
        return false;
    }

    /** Returns true if the global metadata contain the version record of the specified component. */
    private boolean isInitialized(Connection connection, SqaleUtils.VersionedComponent versionedComponent)
            throws SQLException {
        return tableExists(connection, QGlobalMetadata.TABLE_NAME)
                && readGlobalMetadata(connection, versionedComponent.label) != null;
    }

    /** Returns true if any table or view exists in the schemas on the current search path. */
    private boolean hasAnyTable(Connection connection) throws SQLException {
        try (Statement stmt = connection.createStatement();
                ResultSet rs = stmt.executeQuery("SELECT EXISTS (SELECT 1 FROM pg_catalog.pg_class c"
                        + " JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace"
                        + " WHERE n.nspname = ANY (current_schemas(false))"
                        + " AND c.relkind IN ('r', 'p', 'v', 'm', 'f'))")) {
            return rs.next() && rs.getBoolean(1);
        }
    }

    private boolean tableExists(Connection connection, String table) throws SQLException {
        try (PreparedStatement stmt = connection.prepareStatement("SELECT to_regclass(?) IS NOT NULL")) {
            stmt.setString(1, table);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next() && rs.getBoolean(1);
            }
        }
    }

    private String readGlobalMetadata(Connection connection, String name) throws SQLException {
        try (PreparedStatement stmt = connection.prepareStatement(
                "SELECT value FROM " + QGlobalMetadata.TABLE_NAME + " WHERE name = ?")) {
            stmt.setString(1, name);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next() ? rs.getString(1) : null;
            }
        }
    }

    private void executeScript(Connection connection, String script) throws IOException, SQLException {
        String resource = SCRIPTS_RESOURCE_DIRECTORY + script;
        LOGGER.info("Executing SQL script {}", resource);
        String sql;
        try (InputStream is = SqaleDatabaseInitializer.class.getClassLoader().getResourceAsStream(resource)) {
            if (is == null) {
                throw new IOException("SQL script " + resource + " not found on the classpath");
            }
            sql = new String(is.readAllBytes(), StandardCharsets.UTF_8);
        }
        try (Statement stmt = connection.createStatement()) {
            stmt.execute(sql);
        }
    }
}
