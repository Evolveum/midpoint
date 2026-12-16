/*
 * Copyright (C) 2010-2026 Evolveum and contributors
 *
 * Licensed under the EUPL-1.2 or later.
 */

package com.evolveum.midpoint.init;

import java.io.IOException;
import java.io.InputStream;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.jar.Attributes;
import java.util.jar.JarInputStream;

import com.evolveum.midpoint.util.exception.SystemException;
import com.evolveum.midpoint.util.logging.Trace;
import com.evolveum.midpoint.util.logging.TraceManager;

/** Extracts connector bundles packaged as application resources into the standard local connector directory. */
class BundledConnectorSetup {

    private static final Trace LOGGER = TraceManager.getTrace(BundledConnectorSetup.class);

    private static final String RESOURCE_DIRECTORY = "META-INF/midpoint/bundled-connectors/";
    // Keep in sync with bundled.connector.artifactIds in midpoint-jar/pom.xml.
    // Explicit listing ensures partially packaged connector sets are detected.
    private static final List<String> CONNECTOR_RESOURCES = List.of(
            "connector-ldap.jar",
            "connector-databasetable.jar",
            "connector-csv.jar");
    private static final String LOCK_FILE_NAME = "bundled-connectors.lock";
    private static final Attributes.Name CONNECTOR_BUNDLE_NAME = new Attributes.Name("ConnectorBundle-Name");
    private static final Attributes.Name CONNECTOR_BUNDLE_VERSION = new Attributes.Name("ConnectorBundle-Version");

    private final Path connectorDirectory;
    private final Path lockFile;
    private final ClassLoader classLoader;

    BundledConnectorSetup(Path connectorDirectory, Path temporaryDirectory) {
        this(connectorDirectory, temporaryDirectory, BundledConnectorSetup.class.getClassLoader());
    }

    BundledConnectorSetup(Path connectorDirectory, Path temporaryDirectory, ClassLoader classLoader) {
        this.connectorDirectory = connectorDirectory;
        lockFile = temporaryDirectory.resolve(LOCK_FILE_NAME);
        this.classLoader = classLoader;
    }

    void extract() {
        if (CONNECTOR_RESOURCES.stream().noneMatch(resourceName -> classLoader.getResource(RESOURCE_DIRECTORY + resourceName) != null)) {
            LOGGER.debug("No bundled connector resources found Skipping connector extraction");
            return;
        }

        try {
            // Coordinate connector extraction when multiple midPoint instances use the same home
            try (FileChannel lockChannel = FileChannel.open(
                    lockFile, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                    FileLock ignored = lockChannel.lock()) {
                for (String resourceName : CONNECTOR_RESOURCES) {
                    extractConnector(classLoader, resourceName);
                }
            }
        } catch (IOException e) {
            throw new SystemException("Couldn't extract bundled connectors to " + connectorDirectory, e);
        }
    }

    private void extractConnector(ClassLoader classLoader, String resourceName) throws IOException {
        String resourcePath = RESOURCE_DIRECTORY + resourceName;
        String version = readConnectorVersion(classLoader, resourcePath);
        String baseName = resourceName.substring(0, resourceName.length() - ".jar".length());
        Path targetFile = connectorDirectory.resolve(baseName + "-" + version + ".jar");
        if (Files.exists(targetFile, LinkOption.NOFOLLOW_LINKS)) {
            LOGGER.debug("Bundled connector {} already exists, leaving it unchanged", targetFile);
            return;
        }
        if (!Files.notExists(targetFile, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Cannot determine whether bundled connector target exists: " + targetFile);
        }

        Path temporaryFile = Files.createTempFile(connectorDirectory, "." + resourceName + "-", ".tmp");
        try {
            try (InputStream connectorStream = requiredResource(classLoader, resourcePath)) {
                Files.copy(connectorStream, temporaryFile, StandardCopyOption.REPLACE_EXISTING);
            }
            if (publish(temporaryFile, targetFile)) {
                LOGGER.info("Extracted bundled connector {}", targetFile);
            } else {
                LOGGER.debug("Bundled connector {} was created concurrently, leaving it unchanged", targetFile);
            }
        } finally {
            try {
                Files.deleteIfExists(temporaryFile);
            } catch (IOException e) {
                LOGGER.warn("Couldn't remove temporary bundled connector file {}", temporaryFile, e);
            }
        }
    }

    private String readConnectorVersion(ClassLoader classLoader, String resourcePath) throws IOException {
        try (var jar = new JarInputStream(requiredResource(classLoader, resourcePath))) {
            if (jar.getManifest() == null) {
                throw new IOException("Bundled connector has no manifest: " + resourcePath);
            }
            Attributes attributes = jar.getManifest().getMainAttributes();
            if (attributes.getValue(CONNECTOR_BUNDLE_NAME) == null) {
                throw new IOException("Bundled connector has no ConnectorBundle-Name: " + resourcePath);
            }
            String version = attributes.getValue(CONNECTOR_BUNDLE_VERSION);
            if (version == null || version.isBlank() || !isSafeFileNamePart(version)) {
                throw new IOException("Bundled connector has an invalid ConnectorBundle-Version: " + resourcePath);
            }
            return version;
        }
    }

    private InputStream requiredResource(ClassLoader classLoader, String resourcePath) throws IOException {
        InputStream stream = classLoader.getResourceAsStream(resourcePath);
        if (stream == null) {
            throw new IOException("Required bundled connector resource is missing: " + resourcePath);
        }
        return stream;
    }

    private boolean isSafeFileNamePart(String value) {
        return value != null && value.matches("[a-zA-Z0-9._-]+");
    }

    private boolean publish(Path temporaryFile, Path targetFile) throws IOException {
        try {
            Files.move(temporaryFile, targetFile, StandardCopyOption.ATOMIC_MOVE);
            return true;
        } catch (FileAlreadyExistsException e) {
            return false;
        }
    }
}
