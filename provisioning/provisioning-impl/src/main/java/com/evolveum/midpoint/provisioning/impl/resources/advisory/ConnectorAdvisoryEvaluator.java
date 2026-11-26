/*
 * Copyright (C) 2010-2026 Evolveum and contributors
 *
 * Licensed under the EUPL-1.2 or later.
 */

package com.evolveum.midpoint.provisioning.impl.resources.advisory;

import java.lang.module.ModuleDescriptor;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.evolveum.midpoint.provisioning.impl.resources.ResourceManager;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ConnectorAdvisoryKindType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ConnectorAdvisorySeverityType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ConnectorType;

/** Evaluates connector availability and calculates expected resource connector advisories. */
final class ConnectorAdvisoryEvaluator {

    enum Availability {
        AVAILABLE, PARTIALLY_AVAILABLE, UNAVAILABLE, UNKNOWN
    }

    record CalculatedAdvisory(
            ResourceManager.ResolvedConnectorReference reference,
            ConnectorAdvisoryKindType kind,
            String currentVersion,
            ConnectorType proposedConnector) {

        String proposedConnectorOid() {
            return proposedConnector != null ? proposedConnector.getOid() : null;
        }

        String proposedVersion() {
            return proposedConnector != null ? proposedConnector.getConnectorVersion() : null;
        }
    }

    record Evaluation(
            List<ResourceManager.ResolvedConnectorReference> evaluatedReferences,
            List<CalculatedAdvisory> calculatedAdvisories) {
    }

    private final Map<String, ConnectorType> connectorsByOid;
    private final Map<String, Integer> connectorNodeCounts;
    private final int aliveNodes;

    ConnectorAdvisoryEvaluator(Map<String, ConnectorType> connectorsByOid, Map<String, Integer> connectorNodeCounts, int aliveNodes) {
        this.connectorsByOid = connectorsByOid;
        this.connectorNodeCounts = connectorNodeCounts;
        this.aliveNodes = aliveNodes;
    }

    Evaluation evaluate(List<ResourceManager.ResolvedConnectorReference> references) {
        List<ResourceManager.ResolvedConnectorReference> evaluatedReferences = new ArrayList<>();
        List<CalculatedAdvisory> calculatedAdvisories = new ArrayList<>();

        for (ResourceManager.ResolvedConnectorReference reference : references) {
            if (reference.connectorOid() == null) {
                continue;
            }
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
                        proposedConnector));
            } else if (availability == Availability.AVAILABLE && connector != null) {
                ConnectorType proposedConnector = findNewestAvailableUpgrade(connector);
                if (proposedConnector != null) {
                    calculatedAdvisories.add(new CalculatedAdvisory(
                            reference,
                            ConnectorAdvisoryKindType.UPGRADEAVAILABLE,
                            connector.getConnectorVersion(),
                            proposedConnector));
                }
            }
        }
        return new Evaluation(evaluatedReferences, calculatedAdvisories);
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

    ConnectorAdvisorySeverityType getSeverity(CalculatedAdvisory calculated) {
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
        int versionComparison = compareConnectorVersions(
                first.getConnectorVersion(), second.getConnectorVersion());
        if (versionComparison != 0) {
            return versionComparison;
        }
        return Objects.toString(first.getOid(), "").compareTo(Objects.toString(second.getOid(), ""));
    }

    private int compareConnectorVersions(String first, String second) {
        try {
            return ModuleDescriptor.Version.parse(first).compareTo(ModuleDescriptor.Version.parse(second));
        } catch (IllegalArgumentException e) {
            // Connector versions can be arbitrary strings; retain numeric ordering for non-standard formats as well.
            return compareNaturally(first, second);
        }
    }

    private int compareNaturally(String first, String second) {
        int firstPosition = 0;
        int secondPosition = 0;
        while (firstPosition < first.length() && secondPosition < second.length()) {
            boolean numeric = Character.isDigit(first.charAt(firstPosition))
                    && Character.isDigit(second.charAt(secondPosition));
            int firstEnd = findTokenEnd(first, firstPosition, numeric);
            int secondEnd = findTokenEnd(second, secondPosition, numeric);
            int comparison = numeric
                    ? new BigInteger(first.substring(firstPosition, firstEnd))
                            .compareTo(new BigInteger(second.substring(secondPosition, secondEnd)))
                    : first.substring(firstPosition, firstEnd)
                            .compareToIgnoreCase(second.substring(secondPosition, secondEnd));
            if (comparison != 0) {
                return comparison;
            }
            firstPosition = firstEnd;
            secondPosition = secondEnd;
        }
        return Integer.compare(first.length() - firstPosition, second.length() - secondPosition);
    }

    private int findTokenEnd(String value, int position, boolean numeric) {
        int end = position + 1;
        while (end < value.length() && Character.isDigit(value.charAt(end)) == numeric) {
            end++;
        }
        return end;
    }
}
