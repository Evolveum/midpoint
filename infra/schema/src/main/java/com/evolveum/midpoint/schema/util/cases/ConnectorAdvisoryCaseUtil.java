/*
 * Copyright (C) 2010-2026 Evolveum and contributors
 *
 * Licensed under the EUPL-1.2 or later.
 */

package com.evolveum.midpoint.schema.util.cases;

import static com.evolveum.midpoint.util.QNameUtil.qNameToUri;

import java.util.Objects;
import javax.xml.namespace.QName;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import com.evolveum.midpoint.prism.equivalence.ParameterizedEquivalenceStrategy;
import com.evolveum.midpoint.prism.path.ItemPath;
import com.evolveum.midpoint.schema.constants.SchemaConstants;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ConnectorAdvisoryKindType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ConnectorAdvisoryProposalType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ConnectorAdvisorySourceType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ConnectorInstanceSpecificationType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ObjectReferenceType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ResourceConnectorAdvisoryType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ResourceType;

/** Shared identity, comparison, and outcome definitions for connector advisory cases. */
public final class ConnectorAdvisoryCaseUtil {

    public static final String OUTCOME_RESOLVED = outcome("resolved");
    public static final String OUTCOME_SUPERSEDED = outcome("superseded");
    public static final String OUTCOME_ACKNOWLEDGE = outcome("acknowledge");

    private ConnectorAdvisoryCaseUtil() {
    }

    public static @Nullable AdvisoryIdentity identity(
            @NotNull String resourceOid, @NotNull ResourceConnectorAdvisoryType advisory) {
        if (advisory.getPath() == null || advisory.getKind() == null) {
            return null;
        }
        return new AdvisoryIdentity(
                resourceOid,
                getOid(advisory.getHolderRef()),
                advisory.getPath().getItemPath(),
                advisory.getKind(),
                getProposedVersion(advisory));
    }

    public static boolean hasSameMaterialDetails(
            @NotNull ResourceConnectorAdvisoryType first, @NotNull ResourceConnectorAdvisoryType second) {
        ResourceConnectorAdvisoryType normalizedFirst = normalizedForMaterialComparison(first);
        ResourceConnectorAdvisoryType normalizedSecond = normalizedForMaterialComparison(second);
        return normalizedFirst.asPrismContainerValue().equals(
                normalizedSecond.asPrismContainerValue(), ParameterizedEquivalenceStrategy.DATA);
    }

    public static boolean hasActionableReplacement(@NotNull ResourceConnectorAdvisoryType advisory) {
        return supportsLocalReplacement(advisory.getKind())
                && advisory.getCurrent() != null
                && getOid(advisory.getCurrent().getConnectorRef()) != null
                && advisory.getCurrent().getVersion() != null
                && advisory.getProposed() != null
                && advisory.getProposed().getSource() == ConnectorAdvisorySourceType.LOCAL
                && getOid(advisory.getProposed().getConnectorRef()) != null
                && advisory.getProposed().getVersion() != null
                && !Objects.equals(
                        getOid(advisory.getCurrent().getConnectorRef()),
                        getOid(advisory.getProposed().getConnectorRef()));
    }

    public static boolean supportsLocalReplacement(@Nullable ConnectorAdvisoryKindType kind) {
        return kind == ConnectorAdvisoryKindType.UPGRADEAVAILABLE
                || kind == ConnectorAdvisoryKindType.DOWNGRADEAVAILABLE
                || kind == ConnectorAdvisoryKindType.CONNECTORUNAVAILABLE
                || kind == ConnectorAdvisoryKindType.CONNECTORPARTIALLYAVAILABLE;
    }

    /** Returns true for connector references that can be replaced without changing a resource inheritance holder. */
    public static boolean hasSupportedDirectConnectorReference(@NotNull ResourceConnectorAdvisoryType advisory) {
        if (getOid(advisory.getHolderRef()) != null || advisory.getPath() == null) {
            return false;
        }
        ItemPath path = advisory.getPath().getItemPath();
        return path.equivalent(ResourceType.F_CONNECTOR_REF)
                || getDirectAdditionalConnectorId(path) != null;
    }

    public static @Nullable Long getDirectAdditionalConnectorId(@NotNull ItemPath path) {
        ItemPath expectedSuffix = ConnectorInstanceSpecificationType.F_CONNECTOR_REF;
        if (path.size() != 3
                || !path.startsWithName(ResourceType.F_ADDITIONAL_CONNECTOR)
                || !ItemPath.isId(path.getSegment(1))) {
            return null;
        }
        Long id = ItemPath.toId(path.getSegment(1));
        return path.equivalent(ItemPath.create(ResourceType.F_ADDITIONAL_CONNECTOR, id, expectedSuffix))
                ? id
                : null;
    }

    private static ResourceConnectorAdvisoryType normalizedForMaterialComparison(
            ResourceConnectorAdvisoryType advisory) {
        ResourceConnectorAdvisoryType normalized = advisory.clone();
        normalized.setId(null);
        normalized.setCaseRef(null);
        normalized.setIgnored(null);
        normalized.setTimestamp(null);
        if (normalized.getCurrent() != null) {
            normalized.getCurrent().setId(null);
        }
        if (normalized.getProposed() != null) {
            normalized.getProposed().setId(null);
        }
        return normalized;
    }

    private static String outcome(String localPart) {
        return qNameToUri(new QName(SchemaConstants.NS_MODEL_CASES_OUTCOME, localPart));
    }

    private static @Nullable String getProposedVersion(ResourceConnectorAdvisoryType advisory) {
        ConnectorAdvisoryProposalType proposed = advisory.getProposed();
        return proposed != null ? proposed.getVersion() : null;
    }

    private static @Nullable String getOid(@Nullable ObjectReferenceType reference) {
        return reference != null ? reference.getOid() : null;
    }

    public static final class AdvisoryIdentity {

        private final @NotNull String resourceOid;
        private final @Nullable String holderOid;
        private final @NotNull ItemPath path;
        private final @NotNull ConnectorAdvisoryKindType kind;
        private final @Nullable String proposedVersion;

        public AdvisoryIdentity(
                @NotNull String resourceOid,
                @Nullable String holderOid,
                @NotNull ItemPath path,
                @NotNull ConnectorAdvisoryKindType kind,
                @Nullable String proposedVersion) {
            this.resourceOid = Objects.requireNonNull(resourceOid, "resourceOid");
            this.holderOid = holderOid;
            this.path = Objects.requireNonNull(path, "path");
            this.kind = Objects.requireNonNull(kind, "kind");
            this.proposedVersion = proposedVersion;
        }

        public boolean matches(@Nullable AdvisoryIdentity other) {
            return other != null
                    && Objects.equals(resourceOid, other.resourceOid)
                    && Objects.equals(holderOid, other.holderOid)
                    && path.equivalent(other.path)
                    && kind == other.kind
                    && Objects.equals(proposedVersion, other.proposedVersion);
        }
    }
}
