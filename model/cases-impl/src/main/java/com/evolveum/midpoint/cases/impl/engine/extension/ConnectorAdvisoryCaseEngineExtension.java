/*
 * Copyright (C) 2010-2026 Evolveum and contributors
 *
 * Licensed under the EUPL-1.2 or later.
 */

package com.evolveum.midpoint.cases.impl.engine.extension;

import static com.evolveum.midpoint.schema.constants.SchemaConstants.MODEL_APPROVAL_OUTCOME_APPROVE;
import static com.evolveum.midpoint.schema.constants.SchemaConstants.MODEL_APPROVAL_OUTCOME_REJECT;
import static com.evolveum.midpoint.schema.util.cases.ConnectorAdvisoryCaseUtil.OUTCOME_ACKNOWLEDGE;
import static com.evolveum.midpoint.schema.util.cases.ConnectorAdvisoryCaseUtil.OUTCOME_RESOLVED;
import static com.evolveum.midpoint.schema.util.cases.ConnectorAdvisoryCaseUtil.OUTCOME_SUPERSEDED;

import java.util.Collection;
import java.util.List;

import org.jetbrains.annotations.NotNull;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.evolveum.midpoint.cases.api.CaseEngineOperation;
import com.evolveum.midpoint.cases.api.extensions.WorkItemCompletionResult;
import com.evolveum.midpoint.cases.impl.engine.CaseBeans;
import com.evolveum.midpoint.prism.PrismContext;
import com.evolveum.midpoint.prism.PrismObject;
import com.evolveum.midpoint.repo.api.PreconditionViolationException;
import com.evolveum.midpoint.repo.api.RepositoryService;
import com.evolveum.midpoint.repo.api.VersionPrecondition;
import com.evolveum.midpoint.schema.result.OperationResult;
import com.evolveum.midpoint.schema.util.cases.ConnectorAdvisoryCaseUtil;
import com.evolveum.midpoint.schema.util.cases.ConnectorAdvisoryCaseUtil.AdvisoryIdentity;
import com.evolveum.midpoint.util.exception.CommunicationException;
import com.evolveum.midpoint.util.exception.ConfigurationException;
import com.evolveum.midpoint.util.exception.ExpressionEvaluationException;
import com.evolveum.midpoint.util.exception.ObjectAlreadyExistsException;
import com.evolveum.midpoint.util.exception.ObjectNotFoundException;
import com.evolveum.midpoint.util.exception.SchemaException;
import com.evolveum.midpoint.util.exception.SecurityViolationException;
import com.evolveum.midpoint.util.exception.SystemException;
import com.evolveum.midpoint.util.exception.SubscriptionComplianceException;
import com.evolveum.midpoint.xml.ns._public.common.common_3.AbstractWorkItemOutputType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.CaseType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.CaseWorkItemType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ConnectorAdvisoryKindType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ObjectReferenceType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ResourceConnectorAdvisoryType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ResourceType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.SystemObjectsType;

/** Case-engine behavior specific to connector advisory cases. */
@Component
public class ConnectorAdvisoryCaseEngineExtension extends DefaultEngineExtension {

    private static final int MAX_RESOURCE_UPDATE_ATTEMPTS = 3;

    private final RepositoryService repositoryService;
    private final PrismContext prismContext;
    private final ConnectorAdvisoryUpgradeExecutor upgradeExecutor;

    @Autowired
    public ConnectorAdvisoryCaseEngineExtension(CaseBeans beans, ConnectorAdvisoryUpgradeExecutor upgradeExecutor) {
        super(beans);
        repositoryService = beans.repositoryService;
        prismContext = beans.prismContext;
        this.upgradeExecutor = upgradeExecutor;
    }

    @Override
    public @NotNull Collection<String> getArchetypeOids() {
        return List.of(SystemObjectsType.ARCHETYPE_CONNECTOR_ADVISORY_CASE.value());
    }

    @Override
    public @NotNull WorkItemCompletionResult processWorkItemCompletion(
            @NotNull CaseWorkItemType workItem,
            @NotNull CaseEngineOperation operation,
            @NotNull OperationResult result) throws SchemaException {
        String outcome = getOutcomeRequired(workItem);
        ResourceConnectorAdvisoryType snapshot = getAdvisorySnapshotRequired(operation.getCurrentCase());
        if (MODEL_APPROVAL_OUTCOME_APPROVE.equals(outcome)) {
            upgradeExecutor.validateBeforeApproval(
                    operation.getCurrentCase(), snapshot, operation.getTask(), result);
        } else {
            validateUserDecision(outcome, snapshot);
        }
        return super.processWorkItemCompletion(workItem, operation, result);
    }

    @Override
    public void prepareCaseClosing(@NotNull CaseEngineOperation operation, @NotNull OperationResult result)
            throws SchemaException {
        CaseType aCase = operation.getCurrentCase();
        String outcome = aCase.getOutcome();

        if (outcome == null) {
            throw new SchemaException("Connector advisory case cannot be closed without an outcome");
        }
        if (isSystemOutcome(outcome)) {
            return;
        }

        ResourceConnectorAdvisoryType snapshot = getAdvisorySnapshotRequired(aCase);
        validateUserDecision(outcome, snapshot);
    }

    @Override
    public void finishCaseClosing(@NotNull CaseEngineOperation operation, @NotNull OperationResult result)
            throws SchemaException, ObjectNotFoundException, ExpressionEvaluationException,
            CommunicationException, SecurityViolationException, ConfigurationException, ObjectAlreadyExistsException, SubscriptionComplianceException {
        CaseType aCase = operation.getCurrentCase();
        String outcome = aCase.getOutcome();
        if (MODEL_APPROVAL_OUTCOME_APPROVE.equals(outcome)) {
            upgradeExecutor.execute(
                    aCase,
                    getAdvisorySnapshotRequired(aCase),
                    operation.getTask(),
                    result);
        } else if (MODEL_APPROVAL_OUTCOME_REJECT.equals(outcome)) {
            try {
                ignoreCurrentAdvisory(aCase, getAdvisorySnapshotRequired(aCase), result);
            } catch (ObjectNotFoundException e) {
                // The resource disappeared after the decision was committed. There is nothing left to ignore.
                result.muteLastSubresultError();
            }
        }
        super.finishCaseClosing(operation, result);
    }

    private void ignoreCurrentAdvisory(
            CaseType aCase,
            ResourceConnectorAdvisoryType snapshot,
            OperationResult result)
            throws SchemaException, ObjectNotFoundException {
        String resourceOid = getOidRequired(aCase.getObjectRef(), "No resource reference in connector advisory case");
        String caseOid = aCase.getOid();
        if (caseOid == null) {
            throw new SchemaException("No connector advisory case OID");
        }
        AdvisoryIdentity expectedIdentity = ConnectorAdvisoryCaseUtil.identity(resourceOid, snapshot);
        if (expectedIdentity == null) {
            throw new SchemaException("Incomplete connector advisory identity in case " + caseOid);
        }

        for (int attempt = 1; attempt <= MAX_RESOURCE_UPDATE_ATTEMPTS; attempt++) {
            PrismObject<ResourceType> resourceObject =
                    repositoryService.getObject(ResourceType.class, resourceOid, null, result);
            ResourceConnectorAdvisoryType current = findCurrentAdvisory(
                    resourceObject.asObjectable(), resourceOid, expectedIdentity, snapshot, caseOid);
            if (current == null) {
                throw new SchemaException("Connector advisory case " + caseOid
                        + " no longer represents the current advisory on resource " + resourceOid);
            }
            if (current.isIgnored()) {
                return;
            }
            if (current.getId() == null) {
                throw new SchemaException("Connector advisory on resource " + resourceOid
                        + " has no container ID");
            }

            try {
                repositoryService.modifyObject(
                        ResourceType.class,
                        resourceOid,
                        prismContext.deltaFor(ResourceType.class)
                                .item(ResourceType.F_CONNECTOR_ADVISORY, current.getId(),
                                        ResourceConnectorAdvisoryType.F_IGNORED)
                                .replace(true)
                                .asItemDeltas(),
                        new VersionPrecondition<>(resourceObject),
                        null,
                        result);
                return;
            } catch (PreconditionViolationException e) {
                result.muteLastSubresultError();
                if (attempt == MAX_RESOURCE_UPDATE_ATTEMPTS) {
                    throw new SystemException("Couldn't ignore connector advisory on resource " + resourceOid
                            + " after " + MAX_RESOURCE_UPDATE_ATTEMPTS + " attempts", e);
                }
            } catch (ObjectAlreadyExistsException e) {
                throw new SystemException("Unexpected error while ignoring connector advisory on resource "
                        + resourceOid, e);
            }
        }
    }

    private ResourceConnectorAdvisoryType findCurrentAdvisory(
            ResourceType resource,
            String resourceOid,
            AdvisoryIdentity expectedIdentity,
            ResourceConnectorAdvisoryType snapshot,
            String caseOid) {
        return resource.getConnectorAdvisory().stream()
                .filter(advisory -> expectedIdentity.matches(
                        ConnectorAdvisoryCaseUtil.identity(resourceOid, advisory)))
                .filter(advisory -> ConnectorAdvisoryCaseUtil.hasSameMaterialDetails(snapshot, advisory))
                .filter(advisory -> caseOid.equals(getOid(advisory.getCaseRef())))
                .findFirst()
                .orElse(null);
    }

    private void validateUserDecision(String outcome, ResourceConnectorAdvisoryType advisory) throws SchemaException {
        boolean actionableUpgrade = ConnectorAdvisoryCaseUtil.hasActionableUpgrade(advisory);
        if (ConnectorAdvisoryCaseUtil.supportsLocalReplacement(advisory.getKind())
                && !actionableUpgrade
                && advisory.getProposed() != null) {
            throw new SchemaException("Connector advisory contains an invalid or unsupported replacement proposal");
        }
        if (MODEL_APPROVAL_OUTCOME_APPROVE.equals(outcome)) {
            if (!actionableUpgrade) {
                throw new SchemaException("Approve is not valid for a connector advisory without an actionable upgrade");
            }
            upgradeExecutor.validateApproval(advisory);
            return;
        }
        if (MODEL_APPROVAL_OUTCOME_REJECT.equals(outcome)) {
            if (!actionableUpgrade) {
                throw new SchemaException("Reject is valid only for an actionable connector upgrade advisory");
            }
            return;
        }
        if (OUTCOME_ACKNOWLEDGE.equals(outcome)) {
            if (actionableUpgrade || advisory.getKind() == null
                    || advisory.getKind() == ConnectorAdvisoryKindType.UPGRADEAVAILABLE) {
                throw new SchemaException("Acknowledge is not valid for this connector advisory");
            }
            return;
        }
        throw new SchemaException("Unsupported connector advisory case outcome: " + outcome);
    }

    private boolean isSystemOutcome(String outcome) {
        return OUTCOME_RESOLVED.equals(outcome) || OUTCOME_SUPERSEDED.equals(outcome);
    }

    private String getOutcomeRequired(CaseWorkItemType workItem) throws SchemaException {
        AbstractWorkItemOutputType output = workItem.getOutput();
        if (output == null || output.getOutcome() == null) {
            throw new SchemaException("No outcome in completed connector advisory work item " + workItem.getId());
        }
        return output.getOutcome();
    }

    private ResourceConnectorAdvisoryType getAdvisorySnapshotRequired(CaseType aCase) throws SchemaException {
        if (aCase.getConnectorAdvisoryContext() == null
                || aCase.getConnectorAdvisoryContext().getAdvisory() == null) {
            throw new SchemaException("No connector advisory context in case " + aCase.getOid());
        }
        return aCase.getConnectorAdvisoryContext().getAdvisory();
    }

    private String getOidRequired(ObjectReferenceType reference, String message) throws SchemaException {
        String oid = getOid(reference);
        if (oid == null) {
            throw new SchemaException(message);
        }
        return oid;
    }

    private String getOid(ObjectReferenceType reference) {
        return reference != null ? reference.getOid() : null;
    }
}
