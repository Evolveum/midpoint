/*
 * Copyright (C) 2010-2026 Evolveum and contributors
 *
 * Licensed under the EUPL-1.2 or later.
 */

package com.evolveum.midpoint.model.api;

import java.io.Serializable;
import java.util.List;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import com.evolveum.midpoint.repo.common.subscription.SubscriptionState;
import com.evolveum.midpoint.schema.RepositoryDiag;
import com.evolveum.midpoint.schema.result.OperationResult;
import com.evolveum.midpoint.task.api.Task;
import com.evolveum.midpoint.xml.ns._public.common.common_3.DeploymentInformationType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.NodeType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ObjectReferenceType;

/**
 * Identification of the server (version, cluster nodes, deployment, ...) and of the logged-in user, collected from
 * multiple sources.
 *
 * Each section has its own {@link Availability}, so a section that the caller is not authorized to see (or that could not
 * be obtained) does not affect the others.
 *
 * @param build Version and build of midPoint. Available to any caller.
 * @param cluster Nodes visible to the caller, according to the authorizations for {@link NodeType} objects.
 * @param deployment Deployment information from the system configuration, reduced to the items the caller can read.
 * The value is null if there is none in the system configuration.
 * @param subscription State of the subscription (active, demo, in the grace period, ...), evaluated from the subscription
 * identifier. Available if the caller can read the identifier. The identifier itself is in the deployment information.
 * @param repository Repository implementation, JDBC driver, URL and other technical details. Provided mainly for the About
 * page, so it is available to callers authorized for that page.
 * @param currentUser The logged-in user who makes the call. Users always see their own identity, so no authorization
 * is needed. The value is null if nobody is logged in.
 *
 * @see ActionService#getServerInformation(Task, OperationResult)
 */
public record ServerInformation(
        @NotNull Section<BuildInformation> build,
        @NotNull Section<ClusterInformation> cluster,
        @NotNull Section<DeploymentInformationType> deployment,
        @NotNull Section<SubscriptionState> subscription,
        @NotNull Section<RepositoryDiag> repository,
        @NotNull Section<ObjectReferenceType> currentUser)
        implements Serializable {

    /** Tells whether the information in a section could be provided. */
    public enum Availability {

        /** The information was obtained. The value can still be null, if there is nothing to be provided. */
        AVAILABLE,

        /** The caller is not authorized to see the information. */
        NOT_AUTHORIZED,

        /** The information could not be obtained because of an error. */
        ERROR
    }

    /**
     * A part of the server information.
     *
     * @param value The information. Always null if the section is not available.
     */
    public record Section<T>(@NotNull Availability availability, @Nullable T value) implements Serializable {

        public static <T> @NotNull Section<T> available(@Nullable T value) {
            return new Section<>(Availability.AVAILABLE, value);
        }

        public static <T> @NotNull Section<T> notAuthorized() {
            return new Section<>(Availability.NOT_AUTHORIZED, null);
        }

        public static <T> @NotNull Section<T> error() {
            return new Section<>(Availability.ERROR, null);
        }

        public boolean isAvailable() {
            return availability == Availability.AVAILABLE;
        }
    }

    /**
     * Version and build of midPoint.
     *
     * @param revision Output of `git describe` for the build.
     */
    public record BuildInformation(
            @Nullable String version,
            @Nullable String revision,
            @Nullable String branch,
            @Nullable String timestamp)
            implements Serializable {
    }

    /**
     * Cluster nodes visible to the caller.
     *
     * @param localNode The node that provided the information. Null if the caller can see only other nodes.
     * @param nodes All visible nodes, including the local one.
     */
    public record ClusterInformation(
            @Nullable NodeType localNode,
            @NotNull List<NodeType> nodes)
            implements Serializable {
    }
}
