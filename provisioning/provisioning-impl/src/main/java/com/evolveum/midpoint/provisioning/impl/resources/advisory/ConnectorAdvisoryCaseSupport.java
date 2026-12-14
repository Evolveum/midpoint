/*
 * Copyright (C) 2010-2026 Evolveum and contributors
 *
 * Licensed under the EUPL-1.2 or later.
 */

package com.evolveum.midpoint.provisioning.impl.resources.advisory;

import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import javax.xml.datatype.XMLGregorianCalendar;

import org.apache.commons.lang3.StringUtils;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import com.evolveum.midpoint.prism.util.CloneUtil;
import com.evolveum.midpoint.provisioning.impl.resources.ResourceManager;
import com.evolveum.midpoint.schema.constants.ObjectTypes;
import com.evolveum.midpoint.schema.constants.SchemaConstants;
import com.evolveum.midpoint.schema.util.ObjectTypeUtil;
import com.evolveum.midpoint.schema.util.cases.ConnectorAdvisoryCaseUtil;
import com.evolveum.midpoint.schema.util.cases.ConnectorAdvisoryCaseUtil.AdvisoryIdentity;
import com.evolveum.midpoint.xml.ns._public.common.common_3.AssignmentType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.CaseType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ConnectorAdvisoryCaseContextType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ConnectorAdvisoryKindType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ConnectorType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.MetadataType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ObjectReferenceType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ResourceConnectorAdvisoryType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ResourceType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.SystemObjectsType;

/** Identity, immutable-context, and construction support for connector advisory cases. */
final class ConnectorAdvisoryCaseSupport {

    private ConnectorAdvisoryCaseSupport() {
    }

    static @Nullable AdvisoryIdentity identity(@NotNull String resourceOid, @NotNull ResourceConnectorAdvisoryType advisory) {
        return ConnectorAdvisoryCaseUtil.identity(resourceOid, advisory);
    }

    static AdvisoryIdentity identity(@NotNull String resourceOid, @NotNull ResourceManager.ResolvedConnectorReference reference,
            @NotNull ConnectorAdvisoryKindType kind, @Nullable String proposedVersion) {
        return new AdvisoryIdentity(
                resourceOid,
                getOid(reference.holderRef()),
                reference.path(),
                kind,
                proposedVersion);
    }

    static ResourceConnectorAdvisoryType createContextSnapshot(@NotNull ResourceConnectorAdvisoryType advisory) {
        ResourceConnectorAdvisoryType snapshot = advisory.clone();
        snapshot.setCaseRef(null);
        return snapshot;
    }

    static boolean hasSameMaterialDetails(@NotNull ResourceConnectorAdvisoryType first, @NotNull ResourceConnectorAdvisoryType second) {
        return ConnectorAdvisoryCaseUtil.hasSameMaterialDetails(first, second);
    }

    static CaseType createCase(@NotNull String caseOid, @NotNull ResourceType resource, @NotNull ResourceConnectorAdvisoryType advisory,
            @NotNull Map<String, ConnectorType> connectorsByOid, @Nullable ObjectReferenceType requestorRef, @NotNull XMLGregorianCalendar creationTimestamp) {
        String resourceOid = Objects.requireNonNull(resource.getOid(), "No resource OID");
        String resourceName = getName(resource.getName() != null ? resource.getName().getOrig() : null, resourceOid);
        String caseText = createCaseText(resourceName, advisory, connectorsByOid);

        ObjectReferenceType archetypeRef = ObjectTypeUtil.createObjectRef(SystemObjectsType.ARCHETYPE_CONNECTOR_ADVISORY_CASE.value(), ObjectTypes.ARCHETYPE);
        ObjectReferenceType targetRef = Objects.requireNonNull(createTargetRef(advisory), "Connector advisory has no current or proposed connector reference");

        CaseType aCase = new CaseType()
                .name(caseText)
                .description(caseText)
                .state(SchemaConstants.CASE_STATE_CREATED)
                .objectRef(resourceOid, ResourceType.COMPLEX_TYPE)
                .targetRef(targetRef)
                .requestorRef(CloneUtil.clone(requestorRef))
                .archetypeRef(archetypeRef.clone())
                .assignment(new AssignmentType().targetRef(archetypeRef))
                .connectorAdvisoryContext(new ConnectorAdvisoryCaseContextType()
                        .advisory(createContextSnapshot(advisory)))
                .metadata(new MetadataType()
                        .createTimestamp(CloneUtil.clone(creationTimestamp)));
        aCase.setOid(caseOid);
        return aCase;
    }

    private static String createCaseText(String resourceName, ResourceConnectorAdvisoryType advisory, Map<String, ConnectorType> connectorsByOid) {
        String affectedReference = getAffectedReference(advisory);
        String current = advisory.getCurrent() != null
                ? formatConnector(advisory.getCurrent().getConnectorRef(), advisory.getCurrent().getVersion(), connectorsByOid)
                : "unknown connector";
        if (advisory.getKind() == ConnectorAdvisoryKindType.UPGRADEAVAILABLE) {
            String proposed = advisory.getProposed() != null
                    ? formatConnector(
                            advisory.getProposed().getConnectorRef(),
                            advisory.getProposed().getVersion(),
                            connectorsByOid)
                    : "unknown connector";
            return "Upgrade " + resourceName + ": " + current + " → " + proposed + " (" + affectedReference + ")";
        } else if (advisory.getKind() == ConnectorAdvisoryKindType.DOWNGRADEAVAILABLE) {
            String proposed = advisory.getProposed() != null
                    ? formatConnector(
                            advisory.getProposed().getConnectorRef(),
                            advisory.getProposed().getVersion(),
                            connectorsByOid)
                    : "unknown connector";
            String upgradedOn = advisory.getTimestamp() != null
                    ? String.format(
                            Locale.ROOT,
                            "%04d-%02d-%02d",
                            advisory.getTimestamp().getYear(),
                            advisory.getTimestamp().getMonth(),
                            advisory.getTimestamp().getDay())
                    : "unknown date";
            return "Downgrade " + resourceName + ": " + current + " → " + proposed + " (upgraded on " + upgradedOn + ", " + affectedReference + ")";
        } else if (advisory.getKind() == ConnectorAdvisoryKindType.CONNECTORUNAVAILABLE) {
            return "Connector unavailable on " + resourceName + ": " + current + " (" + affectedReference + ")";
        } else if (advisory.getKind() == ConnectorAdvisoryKindType.CONNECTORPARTIALLYAVAILABLE) {
            return "Connector partially unavailable on " + resourceName + ": " + current + " (" + affectedReference + ")";
        } else {
            String kind = advisory.getKind() != null ? advisory.getKind().value() : "connector";
            return "Connector advisory " + kind + " for " + resourceName + ": " + current + " (" + affectedReference + ")";
        }
    }

    private static String formatConnector(@Nullable ObjectReferenceType connectorRef, @Nullable String version, Map<String, ConnectorType> connectorsByOid) {
        String oid = getOid(connectorRef);
        ConnectorType connector = oid != null ? connectorsByOid.get(oid) : null;
        String name = connector != null && connector.getName() != null
                ? connector.getName().getOrig()
                : connectorRef != null && connectorRef.getTargetName() != null
                        ? connectorRef.getTargetName().getOrig()
                        : null;
        String displayName = getName(name, oid != null ? oid : "unknown connector");
        if (version == null || version.isBlank()) {
            return displayName;
        }

        String normalizedName = displayName.strip().toLowerCase(Locale.ROOT);
        String normalizedVersion = version.strip().toLowerCase(Locale.ROOT);

        boolean hasVersion = normalizedName.endsWith(" v" + normalizedVersion) || normalizedName.endsWith(" " + normalizedVersion);

        return hasVersion ? displayName : displayName + " v" + version;
    }

    private static String getAffectedReference(ResourceConnectorAdvisoryType advisory) {
        if (advisory.getPath() == null) {
            return "unknown connector reference";
        }
        var path = advisory.getPath().getItemPath();
        if (path.equivalent(ResourceType.F_CONNECTOR_REF)) {
            return "main connector";
        }
        Long additionalConnectorId = ConnectorAdvisoryCaseUtil.getDirectAdditionalConnectorId(path);
        return additionalConnectorId != null
                ? "additional connector " + additionalConnectorId
                : path.toString();
    }

    private static String getName(@Nullable String name, @NotNull String fallback) {
        return name != null && !name.isBlank() ? name : fallback;
    }

    private static ObjectReferenceType createTargetRef(ResourceConnectorAdvisoryType advisory) {
        ObjectReferenceType proposedConnectorRef = advisory.getProposed() != null
                ? advisory.getProposed().getConnectorRef()
                : null;
        ObjectReferenceType connectorRef = proposedConnectorRef != null
                ? proposedConnectorRef
                : advisory.getCurrent() != null ? advisory.getCurrent().getConnectorRef() : null;
        return CloneUtil.clone(connectorRef);
    }

    private static @Nullable String getOid(@Nullable ObjectReferenceType reference) {
        return reference != null ? reference.getOid() : null;
    }

}
