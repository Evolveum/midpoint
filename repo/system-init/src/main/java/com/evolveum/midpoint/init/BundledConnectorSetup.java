/*
 * Copyright (C) 2010-2026 Evolveum and contributors
 *
 * Licensed under the EUPL-1.2 or later.
 */

package com.evolveum.midpoint.init;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.FileSystemException;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.ReadOnlyFileSystemException;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.jar.Attributes;
import java.util.jar.JarInputStream;

import com.evolveum.midpoint.util.exception.SystemException;
import com.evolveum.midpoint.util.logging.Trace;
import com.evolveum.midpoint.util.logging.TraceManager;

import org.apache.commons.io.IOUtils;
import org.apache.commons.io.input.TaggedInputStream;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/** Extracts connector bundles packaged as application resources into the standard local connector directory. */
class BundledConnectorSetup {

    private static final Trace LOGGER = TraceManager.getTrace(BundledConnectorSetup.class);

    private static final String RESOURCE_PATTERN = "classpath*:META-INF/midpoint/bundled-connectors/*.jar";
    private static final String LOCK_FILE_NAME = "bundled-connectors.lock";
    private static final Attributes.Name CONNECTOR_BUNDLE_NAME = new Attributes.Name("ConnectorBundle-Name");
    private static final Attributes.Name CONNECTOR_BUNDLE_VERSION = new Attributes.Name("ConnectorBundle-Version");
    private static final int COPY_BUFFER_SIZE = 16 * 1024;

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
        Resource[] resources;
        try {
            resources = new PathMatchingResourcePatternResolver(classLoader).getResources(RESOURCE_PATTERN);
            for (Resource resource : resources) {
                validateConnector(resource);
            }
        } catch (IOException e) {
            throw new SystemException("Couldn't load bundled connectors", e);
        }
        if (resources.length == 0) {
            LOGGER.debug("No bundled connector resources found. Skipping connector extraction");
            return;
        }
        if (Files.isSymbolicLink(lockFile)) {
            LOGGER.warn("Skipping bundled connector extraction because the lock file {} is a symbolic link. "
                    + "Affected connectors may be unavailable.", lockFile);
            return;
        }

        // Coordinate extraction when multiple midPoint instances use the same home.
        try (FileChannel channel = FileChannel.open(lockFile, StandardOpenOption.CREATE, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
                FileLock ignored = channel.lock()) {
            for (Resource resource : resources) {
                try {
                    extractConnector(resource);
                } catch (IOException | ReadOnlyFileSystemException | SecurityException e) {
                    handleExtractionFailure(connectorDirectory, e);
                }
            }
        } catch (IOException | ReadOnlyFileSystemException | SecurityException e) {
            handleExtractionFailure(lockFile.toAbsolutePath().getParent(), e);
        }
    }

    private void handleExtractionFailure(Path directory, Exception cause) {
        // Read-only mount can throw a plain FileSystemException.
        boolean unavailable = cause instanceof AccessDeniedException
                || cause instanceof ReadOnlyFileSystemException
                || cause instanceof SecurityException
                || (cause instanceof NoSuchFileException && Files.notExists(directory))
                || (cause.getClass() == FileSystemException.class && isReadOnly(directory));
        if (!unavailable) {
            throw new SystemException("Couldn't extract bundled connectors using " + directory, cause);
        }
        LOGGER.warn("Could not complete bundled connector extraction because {} is missing or not writable. "
                + "Startup will continue, but affected connectors may be unavailable.", directory, cause);
    }

    private boolean isReadOnly(Path directory) {
        // Check the actual path as well, since a read-only bind mount can share a writable file store.
        if (Files.isDirectory(directory) && !Files.isWritable(directory)) {
            return true;
        }
        try {
            return Files.getFileStore(directory).isReadOnly();
        } catch (IOException | SecurityException e) {
            return false; // Preserve the original failure if we cannot determine the mount state.
        }
    }

    private void extractConnector(Resource resource) throws IOException {
        String name = resource.getFilename();
        Path targetFile = connectorDirectory.resolve(name);
        var target = targetAttributes(targetFile);
        if (target != null) {
            if (!target.isRegularFile()) {
                LOGGER.warn("Skipping bundled connector {} because the destination is not a regular file", targetFile);
                return;
            }
            if (hasSameContent(resource, targetFile)) {
                LOGGER.debug("Bundled connector {} is up to date", targetFile);
                return;
            }
        }

        Path temporaryFile = Files.createTempFile(connectorDirectory, "." + name + "-", ".tmp");
        try {
            try (var output = Files.newOutputStream(temporaryFile, StandardOpenOption.TRUNCATE_EXISTING, LinkOption.NOFOLLOW_LINKS)) {
                if (!copyConnector(resource, output)) {
                    return;
                }
            }
            publish(temporaryFile, targetFile);
        } finally {
            try {
                Files.deleteIfExists(temporaryFile);
            } catch (IOException | ReadOnlyFileSystemException | SecurityException e) {
                LOGGER.warn("Couldn't remove temporary bundled connector file {}", temporaryFile, e);
            }
        }
    }

    private BasicFileAttributes targetAttributes(Path targetFile) throws IOException {
        try {
            return Files.readAttributes(targetFile, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        } catch (NoSuchFileException ignored) {
            return null;
        }
    }

    private boolean hasSameContent(Resource resource, Path targetFile) throws IOException {
        // Keep destination read errors distinguishable from fatal packaged-resource errors.
        var existing = new TaggedInputStream(Files.newInputStream(targetFile, LinkOption.NOFOLLOW_LINKS));
        try (existing; var bundled = resource.getInputStream()) {
            return IOUtils.contentEquals(bundled, existing);
        } catch (IOException | ReadOnlyFileSystemException | SecurityException e) {
            existing.throwIfCauseOf(e);
            throw new SystemException("Couldn't read bundled connector " + resource, e);
        }
    }

    private boolean copyConnector(Resource resource, OutputStream output) {
        try (var input = resource.getInputStream()) {
            // Only destination failures can be treated as a non-writable midPoint home.
            byte[] buffer = new byte[COPY_BUFFER_SIZE];
            int count;
            while ((count = input.read(buffer)) != -1) {
                try {
                    output.write(buffer, 0, count);
                } catch (IOException | ReadOnlyFileSystemException | SecurityException e) {
                    handleExtractionFailure(connectorDirectory, e);
                    return false;
                }
            }
            return true;
        } catch (IOException | ReadOnlyFileSystemException | SecurityException e) {
            throw new SystemException("Couldn't read bundled connector " + resource, e);
        }
    }

    private void validateConnector(Resource connectorResource) throws IOException {
        String resourceName = connectorResource.getFilename();
        if (resourceName == null) {
            throw new IOException("Bundled connector resource has no filename: " + connectorResource);
        }
        try (var jar = new JarInputStream(connectorResource.getInputStream())) {
            if (jar.getManifest() == null) {
                throw new IOException("Bundled connector has no manifest: " + connectorResource);
            }
            Attributes attributes = jar.getManifest().getMainAttributes();
            if (attributes.getValue(CONNECTOR_BUNDLE_NAME) == null) {
                throw new IOException("Bundled connector has no ConnectorBundle-Name: " + connectorResource);
            }
            String version = attributes.getValue(CONNECTOR_BUNDLE_VERSION);
            if (!isSafeFileNamePart(version)) {
                throw new IOException("Bundled connector has an invalid ConnectorBundle-Version: " + connectorResource);
            }
            if (!resourceName.endsWith("-" + version + ".jar")) {
                throw new IOException("Bundled connector filename does not match ConnectorBundle-Version: " + connectorResource);
            }
        }
    }

    private boolean isSafeFileNamePart(String value) {
        return value != null && value.matches("[a-zA-Z0-9._-]+");
    }

    private void publish(Path temporaryFile, Path targetFile) throws IOException {
        // A link may have appeared while the bundled connector was being copied.
        var target = targetAttributes(targetFile);
        if (Files.isSymbolicLink(temporaryFile) || (target != null && !target.isRegularFile())) {
            LOGGER.warn("Skipping publication of {} because a file changed during extraction", targetFile);
            return;
        }
        Files.move(temporaryFile, targetFile, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        LOGGER.info(target == null ? "Extracted bundled connector {}" : "Replaced bundled connector {}", targetFile);
    }
}
