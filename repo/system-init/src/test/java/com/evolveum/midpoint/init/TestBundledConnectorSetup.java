/*
 * Copyright (C) 2010-2026 Evolveum and contributors
 *
 * Licensed under the EUPL-1.2 or later.
 */

package com.evolveum.midpoint.init;

import static org.testng.Assert.*;

import java.io.IOException;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.Comparator;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;

import com.evolveum.midpoint.util.exception.SystemException;

import org.testng.annotations.AfterMethod;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;

/**
 * Tests extraction of bundled ConnId connectors into midPoint home,
 * including replacement of changed bundles and handling of invalid or missing resources.
 */
public class TestBundledConnectorSetup {

    private static final String RESOURCE_DIRECTORY = "META-INF/midpoint/bundled-connectors";
    private static final String LDAP_RESOURCE = "connector-ldap-4.0.0.jar";
    private static final String DATABASE_TABLE_RESOURCE = "connector-databasetable-1.5.3.0.jar";
    private static final String CSV_RESOURCE = "connector-csv-2.10.jar";

    private Path testDirectory;
    private Path resourceDirectory;
    private Path connectorDirectory;
    private Path temporaryDirectory;
    private URLClassLoader classLoader;

    @BeforeMethod
    public void setUp() throws IOException {
        testDirectory = Files.createTempDirectory("bundled-connector-setup-test-");
        resourceDirectory = Files.createDirectories(testDirectory.resolve("resources").resolve(RESOURCE_DIRECTORY));
        connectorDirectory = Files.createDirectories(testDirectory.resolve("connid-connectors"));
        temporaryDirectory = Files.createDirectories(testDirectory.resolve("tmp"));
    }

    @AfterMethod(alwaysRun = true)
    public void tearDown() throws IOException {
        if (classLoader != null) {
            classLoader.close();
        }
        if (testDirectory != null) {
            try (var paths = Files.walk(testDirectory)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                    Files.deleteIfExists(path);
                }
            }
        }
    }

    @Test
    public void testExtractionLifecycle() throws Exception {
        Path ldapResource = createConnectorResource(LDAP_RESOURCE, "4.0.0");
        Path databaseTableResource = createConnectorResource(DATABASE_TABLE_RESOURCE, "1.5.3.0");
        Path csvResource = createConnectorResource(CSV_RESOURCE, "2.10");
        BundledConnectorSetup setup = createSetup();

        setup.extract();

        Path ldapTarget = connectorDirectory.resolve("connector-ldap-4.0.0.jar");
        Path databaseTableTarget = connectorDirectory.resolve("connector-databasetable-1.5.3.0.jar");
        Path csvTarget = connectorDirectory.resolve("connector-csv-2.10.jar");
        assertTrue(Files.isRegularFile(ldapTarget));
        assertTrue(Files.isRegularFile(databaseTableTarget));
        assertTrue(Files.isRegularFile(csvTarget));
        assertEquals(Files.readAllBytes(ldapTarget), Files.readAllBytes(ldapResource));
        assertEquals(Files.readAllBytes(databaseTableTarget), Files.readAllBytes(databaseTableResource));
        assertEquals(Files.readAllBytes(csvTarget), Files.readAllBytes(csvResource));
        assertTrue(Files.isRegularFile(temporaryDirectory.resolve("bundled-connectors.lock")));
        assertFalse(Files.exists(connectorDirectory.resolve("bundled-connectors.lock")));

        Files.writeString(ldapTarget, "different contents with the same version");
        Files.setLastModifiedTime(databaseTableTarget, FileTime.fromMillis(0));
        FileTime databaseTableTimestamp = Files.getLastModifiedTime(databaseTableTarget);
        Path olderLdapTarget = connectorDirectory.resolve("connector-ldap-3.0.0.jar");
        Files.writeString(olderLdapTarget, "older LDAP connector");
        Files.delete(csvTarget);

        setup.extract();

        assertEquals(Files.readAllBytes(ldapTarget), Files.readAllBytes(ldapResource));
        assertEquals(Files.getLastModifiedTime(databaseTableTarget), databaseTableTimestamp);
        assertEquals(Files.readString(olderLdapTarget), "older LDAP connector");
        assertEquals(Files.readAllBytes(csvTarget), Files.readAllBytes(csvResource));
        try (var connectorFiles = Files.list(connectorDirectory)) {
            assertTrue(connectorFiles.noneMatch(path -> path.getFileName().toString().endsWith(".tmp")));
        }
    }

    @Test
    public void testMissingTemporaryDirectory() throws Exception {
        createConnectorResource(LDAP_RESOURCE, "4.0.0");
        BundledConnectorSetup setup = createSetup();
        Files.delete(temporaryDirectory);

        setup.extract();

        try (var connectorFiles = Files.list(connectorDirectory)) {
            assertEquals(connectorFiles.count(), 0);
        }
    }

    @Test
    public void testMissingConnectorDirectory() throws Exception {
        createConnectorResource(LDAP_RESOURCE, "4.0.0");
        BundledConnectorSetup setup = createSetup();
        Files.delete(connectorDirectory);

        setup.extract();

        assertTrue(Files.notExists(connectorDirectory));
    }

    // During IDE execution, connectors are available via the classpath, so extraction should be skipped.
    @Test
    public void testNoPackagedResourcesDoesNothing() throws Exception {
        BundledConnectorSetup setup = createSetup();

        setup.extract();

        try (var connectorFiles = Files.list(connectorDirectory)) {
            assertEquals(connectorFiles.count(), 0);
        }
        assertFalse(Files.exists(temporaryDirectory.resolve("bundled-connectors.lock")));
    }

    @Test
    public void testInvalidConnectorVersionFails() throws Exception {
        createConnectorResource(LDAP_RESOURCE, "../invalid");
        createConnectorResource(DATABASE_TABLE_RESOURCE, "1.5.3.0");
        createConnectorResource(CSV_RESOURCE, "2.10");
        BundledConnectorSetup setup = createSetup();

        SystemException exception = expectThrows(SystemException.class, setup::extract);

        assertTrue(exception.getCause() instanceof IOException);
        assertTrue(exception.getCause().getMessage().contains("invalid ConnectorBundle-Version"));
        try (var connectorFiles = Files.list(connectorDirectory)) {
            assertEquals(connectorFiles.filter(path -> path.getFileName().toString().endsWith(".jar")).count(), 0);
        }
    }

    @Test
    public void testConnectorVersionMismatchFails() throws Exception {
        createConnectorResource(LDAP_RESOURCE, "4.0.1");
        BundledConnectorSetup setup = createSetup();

        SystemException exception = expectThrows(SystemException.class, setup::extract);

        assertTrue(exception.getCause() instanceof IOException);
        String message = exception.getCause().getMessage();
        assertTrue(message.contains("filename does not match ConnectorBundle-Version"));
        assertTrue(message.contains(LDAP_RESOURCE));
        try (var connectorFiles = Files.list(connectorDirectory)) {
            assertEquals(connectorFiles.filter(path -> path.getFileName().toString().endsWith(".jar")).count(), 0);
        }
    }

    private BundledConnectorSetup createSetup() throws IOException {
        classLoader = new URLClassLoader(
                new java.net.URL[] { testDirectory.resolve("resources").toUri().toURL() }, null);
        return new BundledConnectorSetup(connectorDirectory, temporaryDirectory, classLoader);
    }

    private Path createConnectorResource(String resourceName, String version) throws IOException {
        Manifest manifest = new Manifest();
        Attributes attributes = manifest.getMainAttributes();
        attributes.put(Attributes.Name.MANIFEST_VERSION, "1.0");
        attributes.putValue("ConnectorBundle-Name", "com.evolveum.test." + resourceName.replace(".jar", ""));
        attributes.putValue("ConnectorBundle-Version", version);

        Path resource = resourceDirectory.resolve(resourceName);
        try (var jar = new JarOutputStream(Files.newOutputStream(resource), manifest)) {
            jar.putNextEntry(new JarEntry("fixture.txt"));
            jar.write(resourceName.getBytes(StandardCharsets.UTF_8));
            jar.closeEntry();
        }
        return resource;
    }
}
