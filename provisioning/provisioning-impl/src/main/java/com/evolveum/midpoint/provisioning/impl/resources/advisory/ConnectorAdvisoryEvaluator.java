/*
 * Copyright (C) 2010-2026 Evolveum and contributors
 *
 * Licensed under the EUPL-1.2 or later.
 */

package com.evolveum.midpoint.provisioning.impl.resources.advisory;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import javax.xml.datatype.XMLGregorianCalendar;

import com.evolveum.midpoint.prism.util.CloneUtil;
import com.evolveum.midpoint.prism.path.ItemPath;
import com.evolveum.midpoint.provisioning.impl.resources.ResourceManager;
import com.evolveum.midpoint.util.logging.Trace;
import com.evolveum.midpoint.util.logging.TraceManager;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ConnectorAdvisoryKindType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ConnectorAdvisorySeverityType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ConnectorType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ObjectReferenceType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ResourceConnectorDowngradeType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ResourceType;

import org.apache.maven.artifact.versioning.ComparableVersion;
import org.jetbrains.annotations.Nullable;

/** Evaluates connector availability and calculates expected resource connector advisories. */
final class ConnectorAdvisoryEvaluator {

    private static final Trace LOGGER = TraceManager.getTrace(ConnectorAdvisoryEvaluator.class);

    enum Availability {
        AVAILABLE, PARTIALLY_AVAILABLE, UNAVAILABLE, UNKNOWN
    }

    record CalculatedAdvisory(
            ResourceManager.ResolvedConnectorReference reference,
            ConnectorAdvisoryKindType kind,
            String currentVersion,
            ConnectorType proposedConnector,
            XMLGregorianCalendar timestamp) {

        String proposedConnectorOid() {
            return proposedConnector != null ? proposedConnector.getOid() : null;
        }

        String proposedVersion() {
            return proposedConnector != null ? proposedConnector.getConnectorVersion() : null;
        }
    }

    record Evaluation(
            List<ResourceManager.ResolvedConnectorReference> evaluatedReferences,
            List<CalculatedAdvisory> calculatedAdvisories,
            List<ResourceConnectorDowngradeType> staleDowngrades,
            List<ResourceConnectorDowngradeType> unavailableDowngrades,
            List<ItemPath> ambiguousDowngradePaths) {
    }

    private final Map<String, ConnectorType> connectorsByOid;
    private final Map<String, Integer> connectorNodeCounts;
    private final int aliveNodes;

    ConnectorAdvisoryEvaluator(Map<String, ConnectorType> connectorsByOid, Map<String, Integer> connectorNodeCounts, int aliveNodes) {
        this.connectorsByOid = connectorsByOid;
        this.connectorNodeCounts = connectorNodeCounts;
        this.aliveNodes = aliveNodes;
    }

    Evaluation evaluate(ResourceType resource, List<ResourceManager.ResolvedConnectorReference> references) {
        List<ResourceManager.ResolvedConnectorReference> evaluatedReferences = new ArrayList<>();
        List<CalculatedAdvisory> calculatedAdvisories = new ArrayList<>();
        List<ResourceConnectorDowngradeType> staleDowngrades = new ArrayList<>();
        List<ResourceConnectorDowngradeType> unavailableDowngrades = new ArrayList<>();
        List<ItemPath> ambiguousDowngradePaths = findAmbiguousDowngradePaths(resource.getConnectorDowngrade());

        for (ResourceManager.ResolvedConnectorReference reference : references) {
            ConnectorType connector = connectorsByOid.get(reference.connectorOid());
            Availability availability = determineAvailability(connector);
            if (availability == Availability.UNKNOWN) {
                continue;
            }
            evaluatedReferences.add(reference);
            if (availability == Availability.UNAVAILABLE || availability == Availability.PARTIALLY_AVAILABLE) {
                ConnectorType proposedConnector = connector != null
                        ? findNewestAvailableUpgrade(connector)
                        : null;
                calculatedAdvisories.add(new CalculatedAdvisory(
                        reference,
                        availability == Availability.UNAVAILABLE
                                ? ConnectorAdvisoryKindType.CONNECTORUNAVAILABLE
                                : ConnectorAdvisoryKindType.CONNECTORPARTIALLYAVAILABLE,
                        connector != null ? connector.getConnectorVersion() : null,
                        proposedConnector,
                        null));
            } else if (availability == Availability.AVAILABLE && connector != null) {
                ConnectorType proposedConnector = findNewestAvailableUpgrade(connector);
                if (proposedConnector != null) {
                    calculatedAdvisories.add(new CalculatedAdvisory(
                            reference,
                            ConnectorAdvisoryKindType.UPGRADEAVAILABLE,
                            connector.getConnectorVersion(),
                            proposedConnector,
                            null));
                }
            }
        }

        evaluateDowngrades(
                resource,
                references,
                calculatedAdvisories,
                staleDowngrades,
                unavailableDowngrades,
                ambiguousDowngradePaths);

        return new Evaluation(
                evaluatedReferences,
                calculatedAdvisories,
                staleDowngrades,
                unavailableDowngrades,
                ambiguousDowngradePaths);
    }

    private void evaluateDowngrades(ResourceType resource, List<ResourceManager.ResolvedConnectorReference> references, List<CalculatedAdvisory> calculatedAdvisories,
            List<ResourceConnectorDowngradeType> staleDowngrades, List<ResourceConnectorDowngradeType> unavailableDowngrades, List<ItemPath> ambiguousDowngradePaths) {
        for (ItemPath path : ambiguousDowngradePaths) {
            LOGGER.warn("Resource {} has multiple connector downgrade metadata entries for path {}; "
                    + "no downgrade advisory will be generated for this path", resource.getOid(), path);
        }

        for (ResourceConnectorDowngradeType downgrade : resource.getConnectorDowngrade()) {
            if (downgrade.getPath() != null && ambiguousDowngradePaths.stream().anyMatch(
                    path -> path.equivalent(downgrade.getPath().getItemPath()))) {
                continue;
            }
            ResourceManager.ResolvedConnectorReference reference = findDirectReference(downgrade, references);
            String expectedCurrentOid = getOid(downgrade.getCurrentConnectorRef());
            String previousOid = getOid(downgrade.getPreviousConnectorRef());
            if (reference == null || expectedCurrentOid == null || previousOid == null
                    || downgrade.getUpgradeTimestamp() == null || !Objects.equals(reference.connectorOid(), expectedCurrentOid)) {
                staleDowngrades.add(downgrade);
                continue;
            }

            ConnectorType current = connectorsByOid.get(reference.connectorOid());
            ConnectorType previous = connectorsByOid.get(previousOid);
            if (current == null || previous == null) {
                unavailableDowngrades.add(downgrade);
                continue;
            }
            if (!isCompatibleLocalReplacement(current, previous)) {
                staleDowngrades.add(downgrade);
                continue;
            }
            if (determineAvailability(previous) != Availability.AVAILABLE) {
                unavailableDowngrades.add(downgrade);
                continue;
            }

            calculatedAdvisories.add(new CalculatedAdvisory(
                    reference,
                    ConnectorAdvisoryKindType.DOWNGRADEAVAILABLE,
                    current.getConnectorVersion(),
                    previous,
                    CloneUtil.clone(downgrade.getUpgradeTimestamp())));
        }
    }

    private List<ItemPath> findAmbiguousDowngradePaths(List<ResourceConnectorDowngradeType> downgrades) {
        List<ItemPath> ambiguousPaths = new ArrayList<>();
        for (int first = 0; first < downgrades.size(); first++) {
            ResourceConnectorDowngradeType firstEntry = downgrades.get(first);
            if (firstEntry.getPath() == null) {
                continue;
            }
            ItemPath firstPath = firstEntry.getPath().getItemPath();
            for (int second = first + 1; second < downgrades.size(); second++) {
                ResourceConnectorDowngradeType secondEntry = downgrades.get(second);
                if (secondEntry.getPath() != null
                        && firstPath.equivalent(secondEntry.getPath().getItemPath())
                        && ambiguousPaths.stream().noneMatch(firstPath::equivalent)) {
                    ambiguousPaths.add(firstPath);
                    break;
                }
            }
        }
        return ambiguousPaths;
    }

    private ResourceManager.ResolvedConnectorReference findDirectReference(ResourceConnectorDowngradeType downgrade, List<ResourceManager.ResolvedConnectorReference> references) {
        if (downgrade.getPath() == null) {
            return null;
        }
        return references.stream()
                .filter(reference -> reference.holderRef() == null)
                .filter(reference -> downgrade.getPath().getItemPath().equivalent(reference.path()))
                .findFirst()
                .orElse(null);
    }

    private boolean isCompatibleLocalReplacement(ConnectorType current, ConnectorType proposed) {
        return current.getConnectorHostRef() == null
                && proposed.getConnectorHostRef() == null
                && current.getConnectorVersion() != null
                && proposed.getConnectorVersion() != null
                && Objects.equals(current.getFramework(), proposed.getFramework())
                && Objects.equals(current.getConnectorType(), proposed.getConnectorType());
    }

    Availability determineAvailability(ConnectorType connector) {
        if (connector == null) {
            return Availability.UNKNOWN;
        }
        if (connector.getConnectorHostRef() != null) {
            if (Boolean.TRUE.equals(connector.isAvailable())) {
                return Availability.AVAILABLE;
            } else if (Boolean.FALSE.equals(connector.isAvailable())) {
                return Availability.UNAVAILABLE;
            } else {
                return Availability.UNKNOWN;
            }
        }
        if (aliveNodes == 0) {
            return Availability.UNKNOWN;
        }
        int nodeCount = connectorNodeCounts.getOrDefault(connector.getOid(), 0);
        if (nodeCount == 0) {
            return Availability.UNAVAILABLE;
        } else if (nodeCount < aliveNodes) {
            return Availability.PARTIALLY_AVAILABLE;
        } else {
            return Availability.AVAILABLE;
        }
    }

    @Nullable ConnectorAdvisorySeverityType getSeverity(CalculatedAdvisory calculated) {
        if (calculated.kind() == ConnectorAdvisoryKindType.DOWNGRADEAVAILABLE) {
            return null;
        }
        return calculated.kind() == ConnectorAdvisoryKindType.UPGRADEAVAILABLE
                ? ConnectorAdvisorySeverityType.LOW
                : ConnectorAdvisorySeverityType.HIGH;
    }

    private ConnectorType findNewestAvailableUpgrade(ConnectorType current) {
        if (aliveNodes == 0
                || current.getConnectorHostRef() != null
                || current.getConnectorVersion() == null) {
            return null;
        }

        ConnectorType newest = null;
        for (ConnectorType candidate : connectorsByOid.values()) {
            if (candidate.getConnectorHostRef() != null
                    || candidate.getConnectorVersion() == null
                    || !Objects.equals(candidate.getFramework(), current.getFramework())
                    || !Objects.equals(candidate.getConnectorType(), current.getConnectorType())
                    || connectorNodeCounts.getOrDefault(candidate.getOid(), 0) != aliveNodes
                    || compareConnectorVersions(candidate.getConnectorVersion(), current.getConnectorVersion()) <= 0) {
                continue;
            }
            if (newest == null || compareUpgradeCandidates(candidate, newest) > 0) {
                newest = candidate;
            }
        }
        return newest;
    }

    private int compareUpgradeCandidates(ConnectorType first, ConnectorType second) {
        int versionComparison = compareConnectorVersions(first.getConnectorVersion(), second.getConnectorVersion());
        if (versionComparison != 0) {
            return versionComparison;
        }
        return Objects.toString(first.getOid(), "").compareTo(Objects.toString(second.getOid(), ""));
    }

    private int compareConnectorVersions(String first, String second) {
        return new ComparableVersion(first).compareTo(new ComparableVersion(second));
    }

    private static String getOid(ObjectReferenceType reference) {
        return reference != null ? reference.getOid() : null;
    }
}
