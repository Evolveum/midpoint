/*
 * Copyright (C) 2010-2026 Evolveum and contributors
 *
 * Licensed under the EUPL-1.2 or later.
 */

package com.evolveum.midpoint.cases.impl.engine.extension;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;

import com.evolveum.prism.xml.ns._public.types_3.ItemPathType;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import com.evolveum.midpoint.common.Clock;
import com.evolveum.midpoint.model.api.ModelExecuteOptions;
import com.evolveum.midpoint.model.api.ModelInteractionService;
import com.evolveum.midpoint.model.api.ModelService;
import com.evolveum.midpoint.prism.PrismContext;
import com.evolveum.midpoint.prism.PrismObject;
import com.evolveum.midpoint.prism.PrismReference;
import com.evolveum.midpoint.prism.delta.ItemDelta;
import com.evolveum.midpoint.prism.delta.ItemDeltaCollectionsUtil;
import com.evolveum.midpoint.prism.delta.ObjectDelta;
import com.evolveum.midpoint.prism.path.ItemPath;
import com.evolveum.midpoint.repo.api.PreconditionViolationException;
import com.evolveum.midpoint.repo.api.RepositoryService;
import com.evolveum.midpoint.schema.constants.SchemaConstants;
import com.evolveum.midpoint.schema.constants.TestResourceOpNames;
import com.evolveum.midpoint.schema.result.OperationResult;
import com.evolveum.midpoint.schema.result.OperationResultStatus;
import com.evolveum.midpoint.schema.util.ResourceTypeUtil;
import com.evolveum.midpoint.schema.util.cases.CaseState;
import com.evolveum.midpoint.schema.util.cases.CaseTypeUtil;
import com.evolveum.midpoint.schema.util.cases.ConnectorAdvisoryCaseUtil;
import com.evolveum.midpoint.schema.util.cases.ConnectorAdvisoryCaseUtil.AdvisoryIdentity;
import com.evolveum.midpoint.security.api.SecurityContextManager;
import com.evolveum.midpoint.task.api.Task;
import com.evolveum.midpoint.task.api.TaskManager;
import com.evolveum.midpoint.util.exception.*;
import com.evolveum.midpoint.xml.ns._public.common.common_3.*;

/** Executes the resource-side effect of an approved connector advisory case. */
@Component
class ConnectorAdvisoryUpgradeExecutor {

    private static final int MAX_ATTEMPTS = 3;

    @Autowired private ModelService modelService;
    @Autowired private ModelInteractionService modelInteractionService;
    @Autowired private PrismContext prismContext;
    @Autowired @Qualifier("cacheRepositoryService") private RepositoryService repositoryService;
    @Autowired private SecurityContextManager securityContextManager;
    @Autowired private TaskManager taskManager;
    @Autowired private Clock clock;

    record PreUpgradeValidation(String resourceOid, String resourceVersion, String proposedConnectorOid) {

        boolean matches(String resourceOid, String resourceVersion, String proposedConnectorOid) {
            return Objects.equals(this.resourceOid, resourceOid)
                    && Objects.equals(this.resourceVersion, resourceVersion)
                    && Objects.equals(this.proposedConnectorOid, proposedConnectorOid);
        }
    }

    void validateApproval(@NotNull ResourceConnectorAdvisoryType snapshot) throws SchemaException {
        if (!ConnectorAdvisoryCaseUtil.hasActionableReplacement(snapshot)) {
            throw new SchemaException("Approve requires an actionable local connector replacement proposal");
        }
        if (!ConnectorAdvisoryCaseUtil.hasSupportedDirectConnectorReference(snapshot)) {
            throw new SchemaException("Only direct main and additional connector references can be replaced");
        }
    }

    /**
     * Executes an approved connector replacement while the advisory case is closing.
     *
     * Validates the current resource state, tests the proposed connector, and applies
     * the replacement through the model with optimistic concurrency protection.
     * If the replacement was already committed, verifies its persisted metadata
     * and allows interrupted case closing to resume.
     *
     * Retries version conflicts after reloading and revalidating the resource.
     */
    void execute(@NotNull CaseType aCase, @NotNull ResourceConnectorAdvisoryType snapshot, @Nullable PreUpgradeValidation preUpgradeValidation,
            @NotNull Task task, @NotNull OperationResult result) throws CommonException {
        if (!CaseTypeUtil.isConnectorAdvisoryCase(aCase)) {
            throw new SchemaException("Case " + aCase.getOid() + " is not a connector advisory case");
        }
        if (!CaseState.of(aCase).isClosing() || !SchemaConstants.MODEL_APPROVAL_OUTCOME_APPROVE.equals(aCase.getOutcome())) {
            throw new SchemaException("Connector replacement recovery requires a closing case with an Approve outcome");
        }
        validateApproval(snapshot);
        String resourceOid = requireOid(aCase.getObjectRef(), "No resource reference in connector advisory case");
        String caseOid = aCase.getOid();
        if (caseOid == null) {
            throw new SchemaException("No connector advisory case OID");
        }
        AdvisoryIdentity expectedIdentity = ConnectorAdvisoryCaseUtil.identity(resourceOid, snapshot);
        if (expectedIdentity == null) {
            throw new SchemaException("Incomplete connector advisory identity in case " + caseOid);
        }

        for (int attempt = 1; true; attempt++) {
            PrismObject<ResourceType> resourceObject = repositoryService.getObject(ResourceType.class, resourceOid, null, result);
            ResourceType resource = resourceObject.asObjectable();
            String expectedCurrentOid = getOid(snapshot.getCurrent().getConnectorRef());
            String proposedOid = getOid(snapshot.getProposed().getConnectorRef());
            String effectiveConnectorOid = getDirectEffectiveConnectorOid(resourceObject, snapshot, task, result);

            // This is the recovery path after the model change committed but case finalization was interrupted.
            if (proposedOid.equals(effectiveConnectorOid)) {
                validateAppliedReplacementMetadata(resource, snapshot, expectedCurrentOid, proposedOid);
                return;
            }
            if (!expectedCurrentOid.equals(effectiveConnectorOid)) {
                throw new SchemaException("Connector reference represented by case " + caseOid
                        + " was changed to a different connector");
            }

            validatePersistedAdvisory(resource, resourceOid, expectedIdentity, snapshot, caseOid);
            validateDowngradeMetadata(resource, snapshot);
            validateConnectors(expectedCurrentOid, proposedOid, snapshot, result);
            validateAvailability(proposedOid, result);

            if (resourceObject.getVersion() == null) {
                throw new SchemaException("No repository version for resource " + resourceOid);
            }
            String resourceVersion = resourceObject.getVersion();
            if (preUpgradeValidation == null || !preUpgradeValidation.matches(resourceOid, resourceVersion, proposedOid)) {
                preUpgradeValidation = testProposedResource(resourceObject, proposedOid, snapshot, task, result);
            }

            ObjectDelta<ResourceType> delta = createReplacementDelta(resourceObject, proposedOid, snapshot);
            try {
                executeModelChange(delta, preUpgradeValidation.resourceVersion(), task, result);
                PrismObject<ResourceType> resourceAfter = repositoryService.getObject(ResourceType.class, resourceOid, null, result);
                if (proposedOid.equals(getDirectEffectiveConnectorOid(resourceAfter, snapshot, task, result))) {
                    return;
                }
                throw new SchemaException("Model execution did not activate proposed connector " + proposedOid + " on resource " + resourceOid);
            } catch (SystemException e) {
                if (!hasPreconditionViolation(e) || attempt == MAX_ATTEMPTS) {
                    throw e;
                }
                // The next attempt must validate and test the newly loaded resource version. An already
                // applied change is recognized above without running another test.
                preUpgradeValidation = null;
                result.muteLastSubresultError();
            }
        }
    }

    /**
     * Validates the current resource and proposed connector before accepting an Approve decision.
     * Runs Test Connection without persisting the proposed resource changes.
     */
    PreUpgradeValidation validateBeforeApproval(@NotNull CaseType aCase, @NotNull ResourceConnectorAdvisoryType snapshot, @NotNull Task task, @NotNull OperationResult result) throws SchemaException {
        try {
            if (!CaseTypeUtil.isConnectorAdvisoryCase(aCase)) {
                throw new SchemaException("Case " + aCase.getOid() + " is not a connector advisory case");
            }
            validateApproval(snapshot);
            String resourceOid = requireOid(aCase.getObjectRef(), "No resource reference in connector advisory case");
            String caseOid = aCase.getOid();
            if (caseOid == null) {
                throw new SchemaException("No connector advisory case OID");
            }
            AdvisoryIdentity expectedIdentity = ConnectorAdvisoryCaseUtil.identity(resourceOid, snapshot);
            if (expectedIdentity == null) {
                throw new SchemaException("Incomplete connector advisory identity in case " + caseOid);
            }

            PrismObject<ResourceType> resourceObject = repositoryService.getObject(ResourceType.class, resourceOid, null, result);
            String expectedCurrentOid = getOid(snapshot.getCurrent().getConnectorRef());
            String proposedOid = getOid(snapshot.getProposed().getConnectorRef());
            String effectiveConnectorOid = getDirectEffectiveConnectorOid(resourceObject, snapshot, task, result);
            if (!expectedCurrentOid.equals(effectiveConnectorOid)) {
                throw new SchemaException("Connector reference represented by case " + caseOid + " no longer points to the expected current connector");
            }
            validatePersistedAdvisory(resourceObject.asObjectable(), resourceOid, expectedIdentity, snapshot, caseOid);
            validateDowngradeMetadata(resourceObject.asObjectable(), snapshot);
            validateConnectors(expectedCurrentOid, proposedOid, snapshot, result);
            validateAvailability(proposedOid, result);
            return testProposedResource(resourceObject, proposedOid, snapshot, task, result);
        } catch (SchemaException e) {
            throw e;
        } catch (CommonException e) {
            throw new SchemaException("Couldn't validate the current connector replacement state", e);
        }
    }

    private PreUpgradeValidation testProposedResource(PrismObject<ResourceType> resourceObject, String proposedOid, ResourceConnectorAdvisoryType snapshot,
            Task task, OperationResult result) throws CommonException {
        String resourceOid = resourceObject.getOid();
        String resourceVersion = resourceObject.getVersion();
        if (resourceOid == null || resourceVersion == null) {
            throw new SchemaException("No repository identity or version for resource " + resourceOid);
        }

        PrismObject<ResourceType> candidate = prepareProposedResource(resourceObject, proposedOid, snapshot);
        String connectorName = getConnectorName(candidate.asObjectable(), snapshot);

        // A null OID gives the candidate a separate connector-cache key. Keeping the production OID here
        // could evict and dispose the currently active connector instance when the connector OID differs.
        candidate.setOid(null);
        candidate.setVersion(null);

        OperationResult testResult = testResourcePrivileged(candidate, task, result);
        validateTestResult(testResult, proposedOid, connectorName);

        PrismObject<ResourceType> resourceAfterTest = repositoryService.getObject(ResourceType.class, resourceOid, null, result);
        if (!resourceVersion.equals(resourceAfterTest.getVersion())) {
            throw new SchemaException("Resource " + resourceOid + " changed during pre-change Test Connection, approve again to validate the current version");
        }
        return new PreUpgradeValidation(resourceOid, resourceVersion, proposedOid);
    }

    /** Creates the exact in-memory resource shape on which pre-change checks are performed. */
    private PrismObject<ResourceType> prepareProposedResource(PrismObject<ResourceType> resourceObject, String proposedOid, ResourceConnectorAdvisoryType snapshot) throws SchemaException {
        ObjectDelta<ResourceType> delta = createReplacementDelta(resourceObject, proposedOid, snapshot);
        PrismObject<ResourceType> candidate = resourceObject.clone();
        delta.applyTo(candidate);

        PrismReference proposedReference = candidate.findReference(snapshot.getPath().getItemPath());
        String effectiveProposedOid = proposedReference != null && proposedReference.getValue() != null
                ? proposedReference.getValue().getOid()
                : null;
        if (!proposedOid.equals(effectiveProposedOid)) {
            throw new SchemaException("Couldn't prepare resource " + resourceObject.getOid() + " with proposed connector " + proposedOid);
        }
        return candidate;
    }

    private OperationResult testResourcePrivileged(PrismObject<ResourceType> candidate, Task task, OperationResult result) throws CommonException {
        return securityContextManager.runPrivilegedChecked(
                () -> modelService.testResource(candidate, task, result));
    }

    private String getConnectorName(ResourceType resource, ResourceConnectorAdvisoryType snapshot) throws SchemaException {
        Long additionalConnectorId = ConnectorAdvisoryCaseUtil.getDirectAdditionalConnectorId(snapshot.getPath().getItemPath());
        if (additionalConnectorId == null) {
            return null;
        }
        return resource.getAdditionalConnector().stream()
                .filter(connector -> additionalConnectorId.equals(connector.getId()))
                .map(ConnectorInstanceSpecificationType::getName)
                .filter(Objects::nonNull)
                .findFirst()
                .orElseThrow(() -> new SchemaException(
                        "No named additional connector " + additionalConnectorId + " in prepared resource"));
    }

    /**
     * Validates that Test Connection succeeded for the resource and the proposed connector.
     * Requires exactly one matching connector test with a successful connection result.
     */
    private void validateTestResult(OperationResult testResult, String proposedOid, String connectorName) throws SchemaException {
        if (!testResult.isSuccess()) {
            throw new SchemaException("Pre-change Test Connection for proposed connector " + proposedOid
                    + " failed with overall status " + testResult.getStatus() + formatResultMessage(testResult));
        }

        List<OperationResult> matchingConnectorResults = testResult.getSubresults().stream()
                .filter(subresult -> TestResourceOpNames.CONNECTOR_TEST.getOperation().equals(subresult.getOperation()))
                .filter(subresult -> proposedOid.equals(subresult.getParamSingle(OperationResult.PARAM_OID)))
                .filter(subresult -> Objects.equals(
                        connectorName, subresult.getParamSingle(OperationResult.PARAM_NAME)))
                .toList();
        if (matchingConnectorResults.size() != 1) {
            throw new SchemaException("Pre-change Test Connection could not uniquely identify proposed connector "
                    + proposedOid + " in the test result");
        }

        List<OperationResult> connectionResults = matchingConnectorResults.get(0).getSubresults().stream()
                .filter(subresult -> TestResourceOpNames.CONNECTOR_CONNECTION.getOperation().equals(subresult.getOperation()))
                .toList();
        if (connectionResults.size() != 1) {
            throw new SchemaException("Pre-change Test Connection result for proposed connector " + proposedOid
                    + " does not contain exactly one connection result");
        }

        OperationResult connectionResult = connectionResults.get(0);
        if (connectionResult.getStatus() != OperationResultStatus.SUCCESS) {
            throw new SchemaException("Pre-change Test Connection for proposed connector " + proposedOid
                    + " was not successful (status " + connectionResult.getStatus() + ")" + formatResultMessage(connectionResult));
        }
    }

    private String formatResultMessage(OperationResult result) {
        return result.getMessage() != null ? ": " + result.getMessage() : "";
    }

    private String getDirectEffectiveConnectorOid(PrismObject<ResourceType> resourceObject, ResourceConnectorAdvisoryType snapshot, Task task,
            OperationResult result) throws SchemaException, ConfigurationException, ObjectNotFoundException, SubscriptionComplianceException {
        ResourceType resource = resourceObject.asObjectable();
        if (ResourceTypeUtil.isAbstract(resource)) {
            throw new SchemaException("Connector advisory replacement is not supported for abstract resource "
                    + resourceObject.getOid());
        }

        ItemPath path = snapshot.getPath().getItemPath();
        PrismReference directReference = resourceObject.findReference(path);
        if (directReference == null) {
            throw new SchemaException("Connector reference at " + path + " is no longer directly declared on resource " + resourceObject.getOid());
        }
        return getEffectiveConnectorOid(resourceObject, snapshot, task, result);
    }

    private String getEffectiveConnectorOid(PrismObject<ResourceType> resourceObject, ResourceConnectorAdvisoryType snapshot, Task task,
            OperationResult result) throws SchemaException, ConfigurationException, ObjectNotFoundException, SubscriptionComplianceException {
        PrismObject<ResourceType> expanded = resourceObject.clone();
        modelInteractionService.expandConfigurationObject(expanded, task, result);
        ItemPath path = snapshot.getPath().getItemPath();
        PrismReference reference = expanded.findReference(path);
        if (reference == null || reference.getValue() == null || reference.getValue().getOid() == null) {
            throw new SchemaException("No connector reference at " + path + " on resource " + resourceObject.getOid());
        }
        return reference.getValue().getOid();
    }

    private void validatePersistedAdvisory(ResourceType resource, String resourceOid, AdvisoryIdentity expectedIdentity, ResourceConnectorAdvisoryType snapshot, String caseOid) throws SchemaException {
        boolean found = resource.getConnectorAdvisory().stream()
                .filter(advisory -> expectedIdentity.matches(ConnectorAdvisoryCaseUtil.identity(resourceOid, advisory)))
                .filter(advisory -> ConnectorAdvisoryCaseUtil.hasSameMaterialDetails(snapshot, advisory))
                .filter(advisory -> caseOid.equals(getOid(advisory.getCaseRef())))
                .anyMatch(advisory -> !Boolean.TRUE.equals(advisory.isIgnored()));
        if (!found) {
            throw new SchemaException("Connector advisory case " + caseOid
                    + " no longer represents the current advisory on resource " + resourceOid);
        }
    }

    private void validateConnectors(String currentOid, String proposedOid, ResourceConnectorAdvisoryType snapshot, OperationResult result) throws SchemaException, ObjectNotFoundException {
        ConnectorType current = repositoryService.getObject(ConnectorType.class, currentOid, null, result).asObjectable();
        ConnectorType proposed = repositoryService.getObject(ConnectorType.class, proposedOid, null, result).asObjectable();
        if (current.getConnectorHostRef() != null || proposed.getConnectorHostRef() != null
                || current.getFramework() == null || current.getConnectorType() == null
                || !Objects.equals(current.getFramework(), proposed.getFramework())
                || !Objects.equals(current.getConnectorType(), proposed.getConnectorType())
                || !Objects.equals(current.getConnectorVersion(), snapshot.getCurrent().getVersion())
                || !Objects.equals(proposed.getConnectorVersion(), snapshot.getProposed().getVersion())) {
            throw new SchemaException("Proposed connector no longer matches the compatible local replacement recorded in the case");
        }
    }

    private void validateAvailability(String proposedOid, OperationResult result) throws SchemaException {
        List<PrismObject<NodeType>> nodes = repositoryService.searchObjects(NodeType.class, null, null, result);
        int aliveNodes = 0;
        for (PrismObject<NodeType> nodeObject : nodes) {
            NodeType node = nodeObject.asObjectable();
            if (!taskManager.isUpAndAlive(node)) {
                continue;
            }
            aliveNodes++;
            boolean present = node.getLocalConnector().stream()
                    .anyMatch(entry -> proposedOid.equals(getOid(entry.getConnectorRef())));
            if (!present) {
                throw new SchemaException("Proposed connector " + proposedOid
                        + " is not available on alive node " + node.getOid());
            }
        }
        if (aliveNodes == 0) {
            throw new SchemaException("Connector availability cannot be verified because there are no alive nodes");
        }
    }

    private ObjectDelta<ResourceType> createReplacementDelta(PrismObject<ResourceType> resourceObject, String proposedOid, ResourceConnectorAdvisoryType snapshot) throws SchemaException {
        String resourceOid = resourceObject.getOid();
        if (resourceOid == null) {
            throw new SchemaException("No OID on resource prepared for connector replacement");
        }
        ItemPath connectorPath = snapshot.getPath().getItemPath();
        Collection<ItemDelta<?, ?>> modifications = new ArrayList<>();
        modifications.addAll(prismContext.deltaFor(ResourceType.class)
                .item(connectorPath)
                .replace(new ObjectReferenceType().oid(proposedOid).type(ConnectorType.COMPLEX_TYPE))
                .asItemDeltas());

        Long additionalConnectorId = ConnectorAdvisoryCaseUtil.getDirectAdditionalConnectorId(connectorPath);
        ItemPath capabilitiesPath = additionalConnectorId != null
                ? ItemPath.create(ResourceType.F_ADDITIONAL_CONNECTOR, additionalConnectorId, ConnectorInstanceSpecificationType.F_CAPABILITIES)
                : ItemPath.create(ResourceType.F_CAPABILITIES);
        addClear(modifications, capabilitiesPath.append(CapabilitiesType.F_NATIVE));
        addClear(modifications, capabilitiesPath.append(CapabilitiesType.F_CACHING_METADATA));

        if (additionalConnectorId == null) {
            addClear(modifications, ItemPath.create(ResourceType.F_SCHEMA, XmlSchemaType.F_DEFINITION));
            addClear(modifications, ItemPath.create(ResourceType.F_SCHEMA, XmlSchemaType.F_CACHING_METADATA));
            ItemDeltaCollectionsUtil.mergeAll(modifications, prismContext.deltaFor(ResourceType.class)
                    .item(ResourceType.F_CACHE_INVALIDATION_TIMESTAMP)
                    .replace(clock.currentTimeXMLGregorianCalendar())
                    .asItemDeltas());
        }
        addDowngradeMetadataModifications(
                modifications,
                resourceObject.asObjectable(),
                connectorPath,
                proposedOid,
                snapshot);
        return prismContext.deltaFactory().object()
                .createModifyDelta(resourceOid, modifications, ResourceType.class);
    }

    private void addDowngradeMetadataModifications(Collection<ItemDelta<?, ?>> modifications, ResourceType resource,
            ItemPath connectorPath, String proposedOid, ResourceConnectorAdvisoryType snapshot) throws SchemaException {
        List<ResourceConnectorDowngradeType> existing = resource.getConnectorDowngrade().stream()
                .filter(downgrade -> downgrade.getPath() != null
                        && downgrade.getPath().getItemPath().equivalent(connectorPath))
                .toList();
        if (!existing.isEmpty()) {
            ItemDeltaCollectionsUtil.mergeAll(modifications, prismContext.deltaFor(ResourceType.class)
                    .item(ResourceType.F_CONNECTOR_DOWNGRADE)
                    .deleteRealValues(existing.stream()
                            .map(ResourceConnectorDowngradeType::clone)
                            .toList())
                    .asItemDeltas());
        }

        if (isDowngrade(snapshot)) {
            return;
        }

        String previousOid = requireOid(snapshot.getCurrent().getConnectorRef(), "Connector replacement has no current connector OID");
        ResourceConnectorDowngradeType downgrade = new ResourceConnectorDowngradeType()
                .path(new ItemPathType(connectorPath))
                .currentConnectorRef(proposedOid, ConnectorType.COMPLEX_TYPE)
                .previousConnectorRef(previousOid, ConnectorType.COMPLEX_TYPE)
                .upgradeTimestamp(clock.currentTimeXMLGregorianCalendar());
        ItemDeltaCollectionsUtil.mergeAll(modifications, prismContext.deltaFor(ResourceType.class)
                .item(ResourceType.F_CONNECTOR_DOWNGRADE)
                .add(downgrade)
                .asItemDeltas());
    }

    private void validateDowngradeMetadata(ResourceType resource, ResourceConnectorAdvisoryType snapshot) throws SchemaException {
        if (!isDowngrade(snapshot)) {
            return;
        }
        ItemPath connectorPath = snapshot.getPath().getItemPath();
        String expectedCurrentOid = requireOid(snapshot.getCurrent().getConnectorRef(), "Downgrade advisory has no current connector OID");
        String expectedPreviousOid = requireOid(snapshot.getProposed().getConnectorRef(), "Downgrade advisory has no previous connector OID");
        List<ResourceConnectorDowngradeType> metadataForPath = resource.getConnectorDowngrade().stream()
                .filter(downgrade -> downgrade.getPath() != null
                        && downgrade.getPath().getItemPath().equivalent(connectorPath))
                .toList();
        if (metadataForPath.size() != 1) {
            throw new SchemaException("Downgrade metadata for connector reference " + connectorPath
                    + " is " + (metadataForPath.isEmpty() ? "missing" : "ambiguous"));
        }
        ResourceConnectorDowngradeType metadata = metadataForPath.get(0);
        if (!expectedCurrentOid.equals(getOid(metadata.getCurrentConnectorRef()))
                || !expectedPreviousOid.equals(getOid(metadata.getPreviousConnectorRef()))) {
            throw new SchemaException("Downgrade metadata for connector reference " + connectorPath + " no longer matches the advisory");
        }
    }

    private void validateAppliedReplacementMetadata(ResourceType resource, ResourceConnectorAdvisoryType snapshot, String previousOid, String currentOid) throws SchemaException {
        ItemPath connectorPath = snapshot.getPath().getItemPath();
        List<ResourceConnectorDowngradeType> metadataForPath = resource.getConnectorDowngrade().stream()
                .filter(downgrade -> downgrade.getPath() != null
                        && downgrade.getPath().getItemPath().equivalent(connectorPath))
                .toList();

        if (isDowngrade(snapshot)) {
            if (!metadataForPath.isEmpty()) {
                throw new SchemaException("Connector downgrade is already applied at " + connectorPath + ", but stale downgrade metadata remains");
            }
            return;
        }

        if (metadataForPath.size() != 1) {
            throw new SchemaException("Connector replacement is already applied at " + connectorPath + ", but its downgrade metadata is "
                    + (metadataForPath.isEmpty() ? "missing" : "ambiguous"));
        }
        ResourceConnectorDowngradeType metadata = metadataForPath.get(0);
        if (!currentOid.equals(getOid(metadata.getCurrentConnectorRef())) || !previousOid.equals(getOid(metadata.getPreviousConnectorRef()))
                || metadata.getUpgradeTimestamp() == null) {
            throw new SchemaException("Connector replacement is already applied at " + connectorPath + ", but its downgrade metadata does not match the completed replacement");
        }
    }

    private boolean isDowngrade(ResourceConnectorAdvisoryType snapshot) {
        return snapshot.getKind() == ConnectorAdvisoryKindType.DOWNGRADEAVAILABLE;
    }

    private void addClear(Collection<ItemDelta<?, ?>> modifications, ItemPath path) throws SchemaException {
        modifications.addAll(prismContext.deltaFor(ResourceType.class)
                .item(path).replace().asItemDeltas());
    }

    private void executeModelChange(ObjectDelta<ResourceType> delta, String expectedVersion, Task task, OperationResult result) throws CommonException {
        try {
            securityContextManager.runPrivilegedChecked(() -> {
                ModelExecuteOptions options = ModelExecuteOptions.create()
                        .expectedFocusVersion(expectedVersion)
                        .partialProcessing(
                                new PartialProcessingOptionsType()
                                        .approvals(PartialProcessingTypeType.SKIP));

                var executedDeltas = modelService.executeChanges(List.of(delta), options, task, result);

                if (executedDeltas.isEmpty()) {
                    throw new ConfigurationException("Deferred connector advisory replacement execution is not supported");
                }
                return null;
            });
        } catch (PolicyViolationException e) {
            throw new ConfigurationException("Connector replacement violates a model policy", e);
        }
    }

    private String requireOid(ObjectReferenceType reference, String message) throws SchemaException {
        String oid = getOid(reference);
        if (oid == null) {
            throw new SchemaException(message);
        }
        return oid;
    }

    private boolean hasPreconditionViolation(Throwable throwable) {
        for (Throwable current = throwable; current != null; current = current.getCause()) {
            if (current instanceof PreconditionViolationException) {
                return true;
            }
        }
        return false;
    }

    private static String getOid(ObjectReferenceType reference) {
        return reference != null ? reference.getOid() : null;
    }
}
