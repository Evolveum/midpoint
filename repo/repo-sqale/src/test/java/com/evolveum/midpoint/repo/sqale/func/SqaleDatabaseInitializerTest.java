/*
 * Copyright (C) 2010-2026 Evolveum and contributors
 *
 * Licensed under the EUPL-1.2 or later.
 */

package com.evolveum.midpoint.repo.sqale.func;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import javax.sql.DataSource;

import org.postgresql.ds.PGSimpleDataSource;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;

import com.evolveum.midpoint.repo.sqale.SqaleDatabaseInitializer;
import com.evolveum.midpoint.repo.sqale.SqaleRepoBaseTest;
import com.evolveum.midpoint.repo.sqale.SqaleUtils.VersionedComponent;

/**
 * Tests {@link SqaleDatabaseInitializer} against a separate, newly created database,
 * the test repository database is used only to create and drop it.
 */
public class SqaleDatabaseInitializerTest extends SqaleRepoBaseTest {

    private static final String TEST_DATABASE = "midtest_db_initializer";

    private DataSource repositoryDataSource;
    private DataSource testDataSource;

    @BeforeMethod
    public void createTestDatabase() throws SQLException {
        repositoryDataSource = createDataSource(null);
        testDataSource = createDataSource(TEST_DATABASE);
        execute(repositoryDataSource, "DROP DATABASE IF EXISTS " + TEST_DATABASE);
        execute(repositoryDataSource, "CREATE DATABASE " + TEST_DATABASE);
    }

    @AfterMethod(alwaysRun = true)
    public void dropTestDatabase() throws SQLException {
        execute(repositoryDataSource, "DROP DATABASE IF EXISTS " + TEST_DATABASE);
    }

    @Test
    public void test100EmptyDatabaseIsInitialized() throws SQLException {
        when("repository and audit are initialized in an empty database");
        initialize(VersionedComponent.REPOSITORY);
        initialize(VersionedComponent.AUDIT);

        then("both components have the expected version (audit shares the database with the repository)");
        assertInitialized(VersionedComponent.REPOSITORY);
        assertInitialized(VersionedComponent.AUDIT);
    }

    @Test
    public void test200InitializedDatabaseIsSkipped() throws SQLException {
        given("initialized repository");
        initialize(VersionedComponent.REPOSITORY);

        when("initialization runs again");
        initialize(VersionedComponent.REPOSITORY);

        then("it is skipped and the version is unchanged");
        assertInitialized(VersionedComponent.REPOSITORY);
    }

    @Test
    public void test300NonEmptyDatabaseIsSkipped() throws SQLException {
        given("database with a table that doesn't belong to midPoint");
        execute(testDataSource, "CREATE TABLE other_table (id INTEGER)");

        when("repository initialization runs");
        initialize(VersionedComponent.REPOSITORY);

        then("it is skipped, no midPoint objects are created");
        assertThat(queryValue("SELECT to_regclass('m_global_metadata')")).isNull();
    }

    private void initialize(VersionedComponent component) {
        new SqaleDatabaseInitializer(testDataSource, component).initializeIfEmpty();
    }

    private void assertInitialized(VersionedComponent component) throws SQLException {
        assertThat(queryValue("SELECT value FROM m_global_metadata WHERE name = '" + component.label + "'"))
                .isEqualTo(String.valueOf(component.expectedVersion));
    }

    private DataSource createDataSource(String database) {
        PGSimpleDataSource dataSource = new PGSimpleDataSource();
        dataSource.setURL(repositoryConfiguration.getJdbcUrl());
        if (database != null) {
            dataSource.setDatabaseName(database);
        }
        dataSource.setUser(repositoryConfiguration.getJdbcUsername());
        dataSource.setPassword(repositoryConfiguration.getJdbcPassword());
        return dataSource;
    }

    private void execute(DataSource dataSource, String sql) throws SQLException {
        try (Connection connection = dataSource.getConnection();
                Statement stmt = connection.createStatement()) {
            stmt.execute(sql);
        }
    }

    /** Returns the first column of the first row of the query result in the test database, or null if there is no row. */
    private String queryValue(String sql) throws SQLException {
        try (Connection connection = testDataSource.getConnection();
                Statement stmt = connection.createStatement();
                ResultSet rs = stmt.executeQuery(sql)) {
            return rs.next() ? rs.getString(1) : null;
        }
    }
}
