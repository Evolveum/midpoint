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

import org.jetbrains.annotations.NotNull;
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
import com.evolveum.midpoint.prism.delta.ObjectDelta;
import com.evolveum.midpoint.prism.path.ItemPath;
import com.evolveum.midpoint.repo.api.PreconditionViolationException;
import com.evolveum.midpoint.repo.api.RepositoryService;
import com.evolveum.midpoint.schema.constants.SchemaConstants;
import com.evolveum.midpoint.schema.result.OperationResult;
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

    void validateApproval(@NotNull ResourceConnectorAdvisoryType snapshot) throws SchemaException {
        if (!ConnectorAdvisoryCaseUtil.hasActionableUpgrade(snapshot)) {
            throw new SchemaException("Approve requires an actionable local connector upgrade proposal");
        }
        if (!ConnectorAdvisoryCaseUtil.hasSupportedDirectConnectorReference(snapshot)) {
            throw new SchemaException("Only direct main and additional connector references can be upgraded");
        }
        String currentOid = getOid(snapshot.getCurrent() != null ? snapshot.getCurrent().getConnectorRef() : null);
        String proposedOid = getOid(snapshot.getProposed().getConnectorRef());
        if (currentOid == null || proposedOid == null
                || Objects.equals(currentOid, proposedOid)
                || snapshot.getCurrent().getVersion() == null
                || snapshot.getProposed().getVersion() == null) {
            throw new SchemaException("Connector upgrade proposal does not contain current and proposed connector OIDs");
        }
    }

    void execute(
            @NotNull CaseType aCase,
            @NotNull ResourceConnectorAdvisoryType snapshot,
            @NotNull Task task,
            @NotNull OperationResult result)
            throws SchemaException, ObjectAlreadyExistsException, ObjectNotFoundException,
            ExpressionEvaluationException, ConfigurationException, CommunicationException,
            SecurityViolationException, SubscriptionComplianceException {
        if (!CaseTypeUtil.isConnectorAdvisoryCase(aCase)) {
            throw new SchemaException("Case " + aCase.getOid() + " is not a connector advisory case");
        }
        if (!CaseState.of(aCase).isClosing()
                || !SchemaConstants.MODEL_APPROVAL_OUTCOME_APPROVE.equals(aCase.getOutcome())) {
            throw new SchemaException("Connector upgrade recovery requires a closing case with an Approve outcome");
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

        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            PrismObject<ResourceType> resourceObject =
                    repositoryService.getObject(ResourceType.class, resourceOid, null, result);
            ResourceType resource = resourceObject.asObjectable();
            String expectedCurrentOid = getOid(snapshot.getCurrent().getConnectorRef());
            String proposedOid = getOid(snapshot.getProposed().getConnectorRef());
            String effectiveConnectorOid = getDirectEffectiveConnectorOid(resourceObject, snapshot, task, result);

            // This is the recovery path after the model change committed but case finalization was interrupted.
            if (proposedOid.equals(effectiveConnectorOid)) {
                validateConnectors(expectedCurrentOid, proposedOid, snapshot, result);
                validateAvailability(proposedOid, result);
                return;
            }
            if (!expectedCurrentOid.equals(effectiveConnectorOid)) {
                throw new SchemaException("Connector reference represented by case " + caseOid
                        + " was changed to a different connector");
            }

            validatePersistedAdvisory(resource, resourceOid, expectedIdentity, snapshot, caseOid);
            validateConnectors(expectedCurrentOid, proposedOid, snapshot, result);
            validateAvailability(proposedOid, result);

            ObjectDelta<ResourceType> delta = createUpgradeDelta(resourceOid, proposedOid, snapshot);
            if (resourceObject.getVersion() == null) {
                throw new SchemaException("No repository version for resource " + resourceOid);
            }
            try {
                executeModelChange(delta, resourceObject.getVersion(), task, result);
                PrismObject<ResourceType> resourceAfter =
                        repositoryService.getObject(ResourceType.class, resourceOid, null, result);
                if (proposedOid.equals(getDirectEffectiveConnectorOid(resourceAfter, snapshot, task, result))) {
                    return;
                }
                throw new SchemaException("Model execution did not activate proposed connector " + proposedOid
                        + " on resource " + resourceOid);
            } catch (SystemException e) {
                if (!hasPreconditionViolation(e) || attempt == MAX_ATTEMPTS) {
                    throw e;
                }
                // Reload and validate the complete state before retrying; an already applied change is
                // recognized above as well.
                result.muteLastSubresultError();
            }
        }
    }

    /** Performs the live, side-effect-free checks required before committing an Approve decision. */
    void validateBeforeApproval(
            @NotNull CaseType aCase,
            @NotNull ResourceConnectorAdvisoryType snapshot,
            @NotNull Task task,
            @NotNull OperationResult result) throws SchemaException {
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

            PrismObject<ResourceType> resourceObject =
                    repositoryService.getObject(ResourceType.class, resourceOid, null, result);
            String expectedCurrentOid = getOid(snapshot.getCurrent().getConnectorRef());
            String proposedOid = getOid(snapshot.getProposed().getConnectorRef());
            String effectiveConnectorOid = getDirectEffectiveConnectorOid(resourceObject, snapshot, task, result);
            if (!expectedCurrentOid.equals(effectiveConnectorOid)) {
                throw new SchemaException("Connector reference represented by case " + caseOid
                        + " no longer points to the expected current connector");
            }
            validatePersistedAdvisory(
                    resourceObject.asObjectable(), resourceOid, expectedIdentity, snapshot, caseOid);
            validateConnectors(expectedCurrentOid, proposedOid, snapshot, result);
            validateAvailability(proposedOid, result);
        } catch (SchemaException e) {
            throw e;
        } catch (CommonException e) {
            throw new SchemaException("Couldn't validate the current connector upgrade state", e);
        }
    }

    private String getDirectEffectiveConnectorOid(
            PrismObject<ResourceType> resourceObject,
            ResourceConnectorAdvisoryType snapshot,
            Task task,
            OperationResult result)
            throws SchemaException, ConfigurationException, ObjectNotFoundException, SubscriptionComplianceException {
        ResourceType resource = resourceObject.asObjectable();
        if (ResourceTypeUtil.isAbstract(resource)) {
            throw new SchemaException("Connector advisory upgrade is not supported for abstract resource "
                    + resourceObject.getOid());
        }

        ItemPath path = snapshot.getPath().getItemPath();
        PrismReference directReference = resourceObject.findReference(path);
        if (directReference == null) {
            throw new SchemaException("Connector reference at " + path + " is no longer directly declared on resource "
                    + resourceObject.getOid());
        }
        Long additionalConnectorId = ConnectorAdvisoryCaseUtil.getDirectAdditionalConnectorId(path);
        if (additionalConnectorId != null) {
            boolean exactContainerPresent = resource.getAdditionalConnector().stream()
                    .anyMatch(connector -> additionalConnectorId.equals(connector.getId())
                            && connector.getConnectorRef() != null);
            if (!exactContainerPresent) {
                throw new SchemaException("Additional connector " + additionalConnectorId
                        + " is no longer directly declared on resource " + resourceObject.getOid());
            }
        }
        return getEffectiveConnectorOid(resourceObject, snapshot, task, result);
    }

    private String getEffectiveConnectorOid(
            PrismObject<ResourceType> resourceObject,
            ResourceConnectorAdvisoryType snapshot,
            Task task,
            OperationResult result)
            throws SchemaException, ConfigurationException, ObjectNotFoundException, SubscriptionComplianceException {
        PrismObject<ResourceType> expanded = resourceObject.clone();
        modelInteractionService.expandConfigurationObject(expanded, task, result);
        ItemPath path = snapshot.getPath().getItemPath();
        PrismReference reference = expanded.findReference(path);
        if (reference == null || reference.getValue() == null || reference.getValue().getOid() == null) {
            throw new SchemaException("No connector reference at " + path + " on resource " + resourceObject.getOid());
        }
        return reference.getValue().getOid();
    }

    private void validatePersistedAdvisory(
            ResourceType resource,
            String resourceOid,
            AdvisoryIdentity expectedIdentity,
            ResourceConnectorAdvisoryType snapshot,
            String caseOid) throws SchemaException {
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

    private void validateConnectors(
            String currentOid,
            String proposedOid,
            ResourceConnectorAdvisoryType snapshot,
            OperationResult result) throws SchemaException, ObjectNotFoundException {
        ConnectorType current = repositoryService.getObject(ConnectorType.class, currentOid, null, result).asObjectable();
        ConnectorType proposed = repositoryService.getObject(ConnectorType.class, proposedOid, null, result).asObjectable();
        if (current.getConnectorHostRef() != null || proposed.getConnectorHostRef() != null
                || current.getFramework() == null || current.getConnectorType() == null
                || !Objects.equals(current.getFramework(), proposed.getFramework())
                || !Objects.equals(current.getConnectorType(), proposed.getConnectorType())
                || !Objects.equals(current.getConnectorVersion(), snapshot.getCurrent().getVersion())
                || !Objects.equals(proposed.getConnectorVersion(), snapshot.getProposed().getVersion())) {
            throw new SchemaException("Proposed connector no longer matches the compatible local upgrade recorded in the case");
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

    private ObjectDelta<ResourceType> createUpgradeDelta(
            String resourceOid, String proposedOid, ResourceConnectorAdvisoryType snapshot) throws SchemaException {
        ItemPath connectorPath = snapshot.getPath().getItemPath();
        Collection<ItemDelta<?, ?>> modifications = new ArrayList<>();
        modifications.addAll(prismContext.deltaFor(ResourceType.class)
                .item(connectorPath)
                .replace(new ObjectReferenceType().oid(proposedOid).type(ConnectorType.COMPLEX_TYPE))
                .asItemDeltas());

        Long additionalConnectorId = ConnectorAdvisoryCaseUtil.getDirectAdditionalConnectorId(connectorPath);
        ItemPath capabilitiesPath = additionalConnectorId != null
                ? ItemPath.create(ResourceType.F_ADDITIONAL_CONNECTOR, additionalConnectorId,
                        ConnectorInstanceSpecificationType.F_CAPABILITIES)
                : ItemPath.create(ResourceType.F_CAPABILITIES);
        addClear(modifications, capabilitiesPath.append(CapabilitiesType.F_NATIVE));
        addClear(modifications, capabilitiesPath.append(CapabilitiesType.F_CACHING_METADATA));

        if (additionalConnectorId == null) {
            addClear(modifications, ItemPath.create(ResourceType.F_SCHEMA, XmlSchemaType.F_DEFINITION));
            addClear(modifications, ItemPath.create(ResourceType.F_SCHEMA, XmlSchemaType.F_CACHING_METADATA));
            modifications.addAll(prismContext.deltaFor(ResourceType.class)
                    .item(ResourceType.F_CACHE_INVALIDATION_TIMESTAMP)
                    .replace(clock.currentTimeXMLGregorianCalendar())
                    .asItemDeltas());
        }
        return prismContext.deltaFactory().object()
                .createModifyDelta(resourceOid, modifications, ResourceType.class);
    }

    private void addClear(Collection<ItemDelta<?, ?>> modifications, ItemPath path) throws SchemaException {
        modifications.addAll(prismContext.deltaFor(ResourceType.class)
                .item(path).replace().asItemDeltas());
    }

    private void executeModelChange(
            ObjectDelta<ResourceType> delta, String expectedVersion, Task task, OperationResult result)
            throws SchemaException, ObjectAlreadyExistsException, ObjectNotFoundException,
            ExpressionEvaluationException, ConfigurationException, CommunicationException,
            SecurityViolationException, SubscriptionComplianceException {
        try {
            securityContextManager.runPrivilegedChecked(() -> {
                ModelExecuteOptions options = ModelExecuteOptions.create()
                        .expectedFocusVersion(expectedVersion)
                        .partialProcessing(
                                new PartialProcessingOptionsType().approvals(PartialProcessingTypeType.SKIP));
                var executedDeltas = modelService.executeChanges(
                        List.of(delta),
                        options,
                        task,
                        result);
                if (executedDeltas.isEmpty()) {
                    throw new ConfigurationException(
                            "Deferred connector advisory upgrade execution is not supported");
                }
                return null;
            });
        } catch (PolicyViolationException e) {
            throw new ConfigurationException("Connector upgrade violates a model policy", e);
        } catch (CommonException e) {
            if (e instanceof SchemaException x) throw x;
            if (e instanceof ObjectAlreadyExistsException x) throw x;
            if (e instanceof ObjectNotFoundException x) throw x;
            if (e instanceof ExpressionEvaluationException x) throw x;
            if (e instanceof ConfigurationException x) throw x;
            if (e instanceof CommunicationException x) throw x;
            if (e instanceof SecurityViolationException x) throw x;
            if (e instanceof SubscriptionComplianceException x) throw x;
            throw new SystemException("Unexpected connector upgrade failure", e);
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
