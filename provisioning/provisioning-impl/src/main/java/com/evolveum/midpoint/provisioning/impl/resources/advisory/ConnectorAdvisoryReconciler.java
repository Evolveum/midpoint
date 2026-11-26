/*
 * Copyright (C) 2010-2026 Evolveum and contributors
 *
 * Licensed under the EUPL-1.2 or later.
 */

package com.evolveum.midpoint.provisioning.impl.resources.advisory;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import com.evolveum.midpoint.prism.PrismObject;
import com.evolveum.midpoint.prism.delta.ItemDelta;
import com.evolveum.midpoint.prism.delta.ItemDeltaCollectionsUtil;
import com.evolveum.midpoint.prism.util.CloneUtil;
import com.evolveum.midpoint.prism.xml.XmlTypeConverter;
import com.evolveum.midpoint.provisioning.impl.resources.ResourceManager;
import com.evolveum.midpoint.repo.api.PreconditionViolationException;
import com.evolveum.midpoint.schema.result.OperationResult;
import com.evolveum.midpoint.schema.util.cases.ConnectorAdvisoryCaseUtil.AdvisoryIdentity;
import com.evolveum.midpoint.util.exception.CommonException;
import com.evolveum.midpoint.util.exception.SchemaException;
import com.evolveum.midpoint.util.logging.Trace;
import com.evolveum.midpoint.util.logging.TraceManager;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ConnectorAdvisoryConnectorType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ConnectorAdvisoryKindType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ConnectorAdvisoryProposalType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ConnectorAdvisorySeverityType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ConnectorAdvisorySourceType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ConnectorType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ResourceConnectorAdvisoryType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ResourceType;
import com.evolveum.prism.xml.ns._public.types_3.ItemPathType;

/** Reconciles calculated connector advisories with those stored on a resource. */
final class ConnectorAdvisoryReconciler {

    enum ReconciliationResult {
        UNCHANGED,
        UPDATED,
        SKIPPED_CONCURRENT_CHANGE;

        boolean isUpdated() {
            return this == UPDATED;
        }

        boolean isReadyForCaseReconciliation() {
            return this != SKIPPED_CONCURRENT_CHANGE;
        }
    }

    /** Keeps the existing activity log category after extracting reconciliation from the run. */
    private static final Trace LOGGER = TraceManager.getTrace(ConnectorAdvisoryRefreshActivityRun.class);

    private final ConnectorAdvisoryRefreshActivityHandler activityHandler;
    private final ConnectorAdvisoryEvaluator evaluator;

    ConnectorAdvisoryReconciler(ConnectorAdvisoryRefreshActivityHandler activityHandler, ConnectorAdvisoryEvaluator evaluator) {
        this.activityHandler = activityHandler;
        this.evaluator = evaluator;
    }

    ReconciliationResult reconcile(String resourceOid, String evaluatedResourceVersion, List<ResourceManager.ResolvedConnectorReference> references,
            OperationResult result) throws CommonException {
        PrismObject<ResourceType> currentResourceObject = activityHandler.getResource(resourceOid, result);
        ResourceType currentResource = currentResourceObject.asObjectable();
        if (!Objects.equals(evaluatedResourceVersion, currentResource.getVersion())) {
            references = activityHandler.resolveConnectorReferences(currentResource, result);
        }

        ConnectorAdvisoryEvaluator.Evaluation evaluation = evaluator.evaluate(references);
        List<ResourceManager.ResolvedConnectorReference> evaluatedReferences = evaluation.evaluatedReferences();
        List<ConnectorAdvisoryEvaluator.CalculatedAdvisory> calculatedAdvisories = evaluation.calculatedAdvisories();

        List<ItemDelta<?, ?>> modifications = new ArrayList<>();
        List<ResourceConnectorAdvisoryType> additions = new ArrayList<>();
        List<ResourceConnectorAdvisoryType> deletions = new ArrayList<>();
        List<ConnectorAdvisoryEvaluator.CalculatedAdvisory> handledAdvisories = new ArrayList<>();

        for (ResourceConnectorAdvisoryType existing : currentResource.getConnectorAdvisory()) {
            if (!isManagedAdvisory(existing)) {
                continue;
            }

            ResourceManager.ResolvedConnectorReference currentReference =
                    findMatchingReference(existing, references);
            if (currentReference == null || !hasSameCurrentConnector(existing, currentReference)) {
                deletions.add(existing.clone());
                continue;
            }
            if (findMatchingReference(existing, evaluatedReferences) == null) {
                // The reference still exists, but its availability is currently unknown.
                continue;
            }

            ConnectorAdvisoryEvaluator.CalculatedAdvisory calculated =
                    findMatchingAdvisory(resourceOid, existing, calculatedAdvisories);
            if (calculated == null || findMatchingAdvisory(resourceOid, existing, handledAdvisories) != null) {
                deletions.add(existing.clone());
                continue;
            }

            handledAdvisories.add(calculated);
            addCalculatedItemUpdates(existing, calculated, modifications, additions, deletions);
        }

        for (ConnectorAdvisoryEvaluator.CalculatedAdvisory calculated : calculatedAdvisories) {
            if (!containsMatchingAdvisory(resourceOid, handledAdvisories, calculated)) {
                additions.add(createAdvisory(calculated));
            }
        }

        if (!additions.isEmpty()) {
            ItemDeltaCollectionsUtil.mergeAll(modifications,
                    activityHandler.getPrismContext().deltaFor(ResourceType.class)
                            .item(ResourceType.F_CONNECTOR_ADVISORY)
                            .add(additions.toArray(ResourceConnectorAdvisoryType[]::new))
                            .asItemDeltas());
        }
        if (!deletions.isEmpty()) {
            ItemDeltaCollectionsUtil.mergeAll(modifications,
                    activityHandler.getPrismContext().deltaFor(ResourceType.class)
                            .item(ResourceType.F_CONNECTOR_ADVISORY)
                            .delete(deletions.toArray(ResourceConnectorAdvisoryType[]::new))
                            .asItemDeltas());
        }

        if (modifications.isEmpty()) {
            return ReconciliationResult.UNCHANGED;
        }
        try {
            activityHandler.modifyResource(currentResourceObject, modifications, result);
            return ReconciliationResult.UPDATED;
        } catch (PreconditionViolationException e) {
            LOGGER.debug("Resource {} changed while connector advisories were being calculated; "
                    + "skipping this update", resourceOid);
            result.muteLastSubresultError();
            result.addReturn("advisoryUpdateSkippedConcurrentChange", true);
            return ReconciliationResult.SKIPPED_CONCURRENT_CHANGE;
        }
    }

    private boolean isManagedAdvisory(ResourceConnectorAdvisoryType advisory) {
        return advisory.getKind() == ConnectorAdvisoryKindType.UPGRADEAVAILABLE
                || advisory.getKind() == ConnectorAdvisoryKindType.CONNECTORUNAVAILABLE
                || advisory.getKind() == ConnectorAdvisoryKindType.CONNECTORPARTIALLYAVAILABLE;
    }

    private ResourceManager.ResolvedConnectorReference findMatchingReference(ResourceConnectorAdvisoryType advisory,
            List<ResourceManager.ResolvedConnectorReference> references) {
        return references.stream()
                .filter(reference -> matchesReference(advisory, reference))
                .findFirst()
                .orElse(null);
    }

    private boolean matchesReference(ResourceConnectorAdvisoryType advisory, ResourceManager.ResolvedConnectorReference reference) {
        String advisoryHolderOid = advisory.getHolderRef() != null ? advisory.getHolderRef().getOid() : null;
        String referenceHolderOid = reference.holderRef() != null ? reference.holderRef().getOid() : null;
        return Objects.equals(advisoryHolderOid, referenceHolderOid)
                && advisory.getPath() != null
                && advisory.getPath().getItemPath().equivalent(reference.path());
    }

    private boolean hasSameCurrentConnector(ResourceConnectorAdvisoryType advisory, ResourceManager.ResolvedConnectorReference reference) {
        return advisory.getCurrent() != null
                && advisory.getCurrent().getConnectorRef() != null
                && Objects.equals(advisory.getCurrent().getConnectorRef().getOid(), reference.connectorOid());
    }

    private ConnectorAdvisoryEvaluator.CalculatedAdvisory findMatchingAdvisory(String resourceOid,
            ResourceConnectorAdvisoryType advisory,
            List<ConnectorAdvisoryEvaluator.CalculatedAdvisory> calculatedAdvisories) {
        return calculatedAdvisories.stream()
                .filter(calculated -> hasSameIdentity(resourceOid, advisory, calculated))
                .filter(calculated -> hasSameCurrentConnector(advisory, calculated.reference()))
                .findFirst()
                .orElse(null);
    }

    private boolean containsMatchingAdvisory(String resourceOid,
            List<ConnectorAdvisoryEvaluator.CalculatedAdvisory> advisories,
            ConnectorAdvisoryEvaluator.CalculatedAdvisory expected) {
        return advisories.stream().anyMatch(advisory ->
                ConnectorAdvisoryCaseSupport.identity(
                                resourceOid, advisory.reference(), advisory.kind(), advisory.proposedVersion())
                        .matches(ConnectorAdvisoryCaseSupport.identity(
                                resourceOid, expected.reference(), expected.kind(), expected.proposedVersion()))
                        && Objects.equals(
                                advisory.reference().connectorOid(), expected.reference().connectorOid()));
    }

    private boolean hasSameIdentity(String resourceOid, ResourceConnectorAdvisoryType advisory,
            ConnectorAdvisoryEvaluator.CalculatedAdvisory calculated) {
        AdvisoryIdentity existingIdentity =
                ConnectorAdvisoryCaseSupport.identity(resourceOid, advisory);
        AdvisoryIdentity calculatedIdentity = ConnectorAdvisoryCaseSupport.identity(
                resourceOid, calculated.reference(), calculated.kind(), calculated.proposedVersion());
        return existingIdentity != null && existingIdentity.matches(calculatedIdentity);
    }

    private void addCalculatedItemUpdates(ResourceConnectorAdvisoryType existing, ConnectorAdvisoryEvaluator.CalculatedAdvisory calculated,
            List<ItemDelta<?, ?>> modifications, List<ResourceConnectorAdvisoryType> additions, List<ResourceConnectorAdvisoryType> deletions) throws SchemaException {
        ConnectorAdvisoryConnectorType existingCurrent = existing.getCurrent();
        String existingConnectorOid = existingCurrent != null && existingCurrent.getConnectorRef() != null
                ? existingCurrent.getConnectorRef().getOid() : null;
        String existingVersion = existingCurrent != null ? existingCurrent.getVersion() : null;
        boolean currentChanged = !Objects.equals(existingConnectorOid, calculated.reference().connectorOid())
                || !Objects.equals(existingVersion, calculated.currentVersion());
        ConnectorAdvisoryProposalType existingProposed = existing.getProposed();
        boolean proposedChanged = calculated.proposedConnector() != null
                && (existingProposed == null
                        || existingProposed.getConnectorRef() == null
                        || !Objects.equals(existingProposed.getConnectorRef().getOid(), calculated.proposedConnectorOid())
                        || !Objects.equals(existingProposed.getVersion(), calculated.proposedVersion())
                        || existingProposed.getSource() != ConnectorAdvisorySourceType.LOCAL
                        || existingProposed.getCatalogItemUri() != null);
        ConnectorAdvisorySeverityType severity = evaluator.getSeverity(calculated);
        boolean severityChanged = existing.getSeverity() != severity;

        if (!currentChanged && !proposedChanged && !severityChanged && existing.getTimestamp() != null) {
            return;
        }

        if (existing.getId() == null) {
            ResourceConnectorAdvisoryType replacement = createAdvisory(calculated)
                    .ignored(existing.isIgnored())
                    .caseRef(CloneUtil.clone(existing.getCaseRef()));
            deletions.add(existing.clone());
            additions.add(replacement);
            return;
        }

        if (currentChanged) {
            modifications.addAll(activityHandler.getPrismContext().deltaFor(ResourceType.class)
                    .item(ResourceType.F_CONNECTOR_ADVISORY, existing.getId(), ResourceConnectorAdvisoryType.F_CURRENT)
                    .replace(createCurrent(calculated))
                    .asItemDeltas());
        }
        if (proposedChanged) {
            modifications.addAll(activityHandler.getPrismContext().deltaFor(ResourceType.class)
                    .item(ResourceType.F_CONNECTOR_ADVISORY, existing.getId(), ResourceConnectorAdvisoryType.F_PROPOSED)
                    .replace(createProposed(calculated))
                    .asItemDeltas());
        }
        if (severityChanged) {
            modifications.addAll(activityHandler.getPrismContext().deltaFor(ResourceType.class)
                    .item(ResourceType.F_CONNECTOR_ADVISORY, existing.getId(), ResourceConnectorAdvisoryType.F_SEVERITY)
                    .replace(severity)
                    .asItemDeltas());
        }
        modifications.addAll(activityHandler.getPrismContext().deltaFor(ResourceType.class)
                .item(ResourceType.F_CONNECTOR_ADVISORY, existing.getId(), ResourceConnectorAdvisoryType.F_TIMESTAMP)
                .replace(XmlTypeConverter.createXMLGregorianCalendar(System.currentTimeMillis()))
                .asItemDeltas());
    }

    private ResourceConnectorAdvisoryType createAdvisory(ConnectorAdvisoryEvaluator.CalculatedAdvisory calculated) {
        ResourceConnectorAdvisoryType advisory = new ResourceConnectorAdvisoryType()
                .path(new ItemPathType(calculated.reference().path()))
                .kind(calculated.kind())
                .severity(evaluator.getSeverity(calculated))
                .current(createCurrent(calculated))
                .timestamp(XmlTypeConverter.createXMLGregorianCalendar(System.currentTimeMillis()))
                .ignored(false);
        if (calculated.reference().holderRef() != null) {
            advisory.holderRef(calculated.reference().holderRef().clone());
        }
        if (calculated.proposedConnector() != null) {
            advisory.proposed(createProposed(calculated));
        }
        return advisory;
    }

    private ConnectorAdvisoryConnectorType createCurrent(ConnectorAdvisoryEvaluator.CalculatedAdvisory calculated) {
        return new ConnectorAdvisoryConnectorType()
                .connectorRef(calculated.reference().connectorOid(), ConnectorType.COMPLEX_TYPE)
                .version(calculated.currentVersion());
    }

    private ConnectorAdvisoryProposalType createProposed(ConnectorAdvisoryEvaluator.CalculatedAdvisory calculated) {
        return new ConnectorAdvisoryProposalType()
                .connectorRef(calculated.proposedConnectorOid(), ConnectorType.COMPLEX_TYPE)
                .version(calculated.proposedVersion())
                .source(ConnectorAdvisorySourceType.LOCAL);
    }
}
