/*
 * Copyright (C) 2010-2026 Evolveum and contributors
 *
 * Licensed under the EUPL-1.2 or later.
 */

package com.evolveum.midpoint.provisioning.impl.resources.advisory;

import static com.evolveum.midpoint.schema.GetOperationOptions.createAllowNotFoundCollection;
import static com.evolveum.midpoint.schema.util.cases.ConnectorAdvisoryCaseUtil.OUTCOME_RESOLVED;
import static com.evolveum.midpoint.schema.util.cases.ConnectorAdvisoryCaseUtil.OUTCOME_SUPERSEDED;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import com.evolveum.midpoint.casemgmt.api.CaseEventDispatcher;
import com.evolveum.midpoint.cases.api.CaseEngine;
import com.evolveum.midpoint.common.Clock;
import com.evolveum.midpoint.prism.PrismContext;
import com.evolveum.midpoint.prism.PrismObject;
import com.evolveum.midpoint.prism.delta.ItemDelta;
import com.evolveum.midpoint.prism.query.ObjectQuery;
import com.evolveum.midpoint.repo.api.PreconditionViolationException;
import com.evolveum.midpoint.repo.api.RepositoryService;
import com.evolveum.midpoint.repo.api.VersionPrecondition;
import com.evolveum.midpoint.schema.constants.SchemaConstants;
import com.evolveum.midpoint.schema.result.OperationResult;
import com.evolveum.midpoint.schema.util.OidUtil;
import com.evolveum.midpoint.schema.util.cases.CaseState;
import com.evolveum.midpoint.schema.util.cases.CaseTypeUtil;
import com.evolveum.midpoint.schema.util.cases.ConnectorAdvisoryCaseUtil;
import com.evolveum.midpoint.schema.util.cases.ConnectorAdvisoryCaseUtil.AdvisoryIdentity;
import com.evolveum.midpoint.task.api.Task;
import com.evolveum.midpoint.util.exception.CommonException;
import com.evolveum.midpoint.util.exception.ObjectAlreadyExistsException;
import com.evolveum.midpoint.util.exception.ObjectNotFoundException;
import com.evolveum.midpoint.util.exception.SchemaException;
import com.evolveum.midpoint.util.exception.SystemException;
import com.evolveum.midpoint.util.logging.Trace;
import com.evolveum.midpoint.util.logging.TraceManager;
import com.evolveum.midpoint.xml.ns._public.common.common_3.CaseType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ConnectorType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ObjectReferenceType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ResourceConnectorAdvisoryType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ResourceType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.SystemObjectsType;

/** Reconciles connector advisories on one resource with their cases. */
@Component
final class ConnectorAdvisoryCaseReconciler {

    private static final Trace LOGGER = TraceManager.getTrace(ConnectorAdvisoryCaseReconciler.class);

    private static final int MAX_CONCURRENT_UPDATE_ATTEMPTS = 3;

    private final RepositoryService repositoryService;
    private final PrismContext prismContext;
    private final CaseEventDispatcher caseEventDispatcher;
    private final Clock clock;
    @Autowired(required = false) private CaseEngine caseEngine; // During some tests this might be unavailable

    @Autowired
    ConnectorAdvisoryCaseReconciler(
            @Qualifier("cacheRepositoryService") RepositoryService repositoryService,
            PrismContext prismContext,
            CaseEventDispatcher caseEventDispatcher,
            Clock clock) {
        this.repositoryService = repositoryService;
        this.prismContext = prismContext;
        this.caseEventDispatcher = caseEventDispatcher;
        this.clock = clock;
    }

    void reconcile(@NotNull String resourceOid, @NotNull Map<String, ConnectorType> connectorsByOid, @NotNull Task task,
            @NotNull OperationResult result) throws CommonException {
        if (caseEngine == null) {
            return;
        }
        PrismObject<ResourceType> resourceObject = getResourceIfExists(resourceOid, result);
        if (resourceObject == null) {
            closeCasesForDeletedResource(resourceOid, task, result);
            return;
        }

        List<AdvisoryIdentity> identities = new ArrayList<>();
        for (ResourceConnectorAdvisoryType advisory : resourceObject.asObjectable().getConnectorAdvisory()) {
            if (!isManagedAdvisory(advisory)) {
                continue;
            }
            AdvisoryIdentity identity = ConnectorAdvisoryCaseSupport.identity(resourceOid, advisory);
            if (identity != null && identities.stream().noneMatch(identity::matches)) {
                identities.add(identity);
            }
        }

        for (AdvisoryIdentity identity : identities) {
            reconcileAdvisory(resourceOid, identity, connectorsByOid, task, result);
        }
        closeObsoleteCases(resourceOid, task, result);
    }

    void closeCasesForDeletedResources(@NotNull Task task, @NotNull OperationResult result) throws CommonException {
        if (caseEngine == null) {
            return;
        }
        for (PrismObject<CaseType> caseObject : searchAllCases(result)) {
            CaseType aCase = caseObject.asObjectable();
            String resourceOid = getOid(aCase.getObjectRef());
            if (isManagedCase(aCase) && !CaseTypeUtil.isClosed(aCase)
                    && resourceOid != null && getResourceIfExists(resourceOid, result) == null) {
                closeCase(caseObject, OUTCOME_RESOLVED, task, result);
            }
        }
    }

    /**
     * Ensures that the current advisory is associated with the case representing its current material state.
     * It completes pending user-decision closing, reuses or recovers a matching case when possible, and otherwise
     * supersedes obsolete active cases and creates a replacement. The case OID is reserved on the advisory before
     * creation so an interrupted operation can resume safely. Version conflicts cause a reload and retry, while
     * post-reservation verification stops processing if the advisory changed concurrently.
     */
    private void reconcileAdvisory(String resourceOid, AdvisoryIdentity identity, Map<String, ConnectorType> connectorsByOid,
            Task task, OperationResult result) throws CommonException {
        for (int attempt = 1; attempt <= MAX_CONCURRENT_UPDATE_ATTEMPTS; attempt++) {
            PrismObject<ResourceType> resourceObject = getResourceIfExists(resourceOid, result);
            if (resourceObject == null) {
                return;
            }
            ResourceConnectorAdvisoryType advisory = findAdvisory(resourceObject.asObjectable(), resourceOid, identity);
            if (advisory == null) {
                return;
            }

            List<PrismObject<CaseType>> cases = searchCases(resourceOid, result);
            List<PrismObject<CaseType>> identityCases = cases.stream()
                    .filter(caseObject -> matchesIdentity(caseObject.asObjectable(), identity))
                    .toList();

            if (recoverClosingUserDecisionCases(identityCases, task, result)) {
                return;
            }

            if (advisory.isIgnored()) {
                closeActiveCases(identityCases, OUTCOME_RESOLVED, task, result);
                return;
            }
            if (!hasCaseTarget(advisory)) {
                LOGGER.warn("Connector advisory on resource {} has no current or proposed connector reference. No case will be created", resourceOid);
                closeActiveCases(identityCases, OUTCOME_SUPERSEDED, task, result);
                return;
            }

            String referencedCaseOid = getOid(advisory.getCaseRef());
            PrismObject<CaseType> referencedCase = findCase(identityCases, referencedCaseOid);
            if (referencedCase == null && referencedCaseOid != null) {
                referencedCase = getCaseIfExists(referencedCaseOid, result);
            }

            if (isReusableCase(referencedCase, identity, advisory)) {
                recoverCreatedCase(referencedCase.asObjectable(), task, result);
                closeDuplicateActiveCases(identityCases, referencedCase.getOid(), task, result);
                return;
            }

            PrismObject<CaseType> reusableCase = referencedCaseOid == null
                    ? identityCases.stream()
                            .filter(caseObject -> !CaseTypeUtil.isClosed(caseObject.asObjectable()))
                            .filter(caseObject -> isReusableCase(caseObject, identity, advisory))
                            .findFirst()
                            .orElse(null)
                    : null;
            if (reusableCase != null) {
                try {
                    reserveCaseOid(resourceObject, advisory, reusableCase.getOid(), result);
                } catch (PreconditionViolationException e) {
                    result.muteLastSubresultError();
                    logRetry(resourceOid, attempt);
                    continue;
                } catch (ObjectNotFoundException e) {
                    result.muteLastSubresultError();
                    return;
                }
                ResourceConnectorAdvisoryType reservedAdvisory = getReservedAdvisory(resourceOid, identity, reusableCase.getOid(), advisory, result);
                if (reservedAdvisory == null) {
                    return;
                }
                recoverCreatedCase(reusableCase.asObjectable(), task, result);
                closeDuplicateActiveCases(identityCases, reusableCase.getOid(), task, result);
                return;
            }

            String caseOid = referencedCaseOid != null && referencedCase == null ? referencedCaseOid : OidUtil.generateOid();
            try {
                reserveCaseOid(resourceObject, advisory, caseOid, result);
            } catch (PreconditionViolationException e) {
                result.muteLastSubresultError();
                logRetry(resourceOid, attempt);
                continue;
            } catch (ObjectNotFoundException e) {
                result.muteLastSubresultError();
                return;
            }

            ResourceConnectorAdvisoryType reservedAdvisory = getReservedAdvisory(resourceOid, identity, caseOid, advisory, result);
            if (reservedAdvisory == null) {
                return;
            }
            closeActiveCases(identityCases, OUTCOME_SUPERSEDED, task, result);
            createOrRecoverCase(caseOid, resourceOid, reservedAdvisory, connectorsByOid, task, result);
            return;
        }
        throw new SystemException("Couldn't reserve a connector advisory case after "
                + MAX_CONCURRENT_UPDATE_ATTEMPTS + " attempts for resource " + resourceOid);
    }

    private @Nullable ResourceConnectorAdvisoryType getReservedAdvisory(String resourceOid, AdvisoryIdentity identity, String caseOid,
            ResourceConnectorAdvisoryType reservedSnapshot, OperationResult result) throws SchemaException {
        PrismObject<ResourceType> currentResource = getResourceIfExists(resourceOid, result);
        if (currentResource == null) {
            return null;
        }
        ResourceConnectorAdvisoryType current = findAdvisory(currentResource.asObjectable(), resourceOid, identity);
        return current != null && !current.isIgnored()
                && Objects.equals(caseOid, getOid(current.getCaseRef()))
                && ConnectorAdvisoryCaseSupport.hasSameMaterialDetails(current, reservedSnapshot)
                ? current : null;
    }

    private void createOrRecoverCase(String caseOid, String resourceOid, ResourceConnectorAdvisoryType advisory,
            Map<String, ConnectorType> connectorsByOid, Task task, OperationResult result) throws SchemaException, ObjectAlreadyExistsException {
        PrismObject<CaseType> existing = getCaseIfExists(caseOid, result);
        if (existing != null) {
            verifyReservedCase(existing.asObjectable(), resourceOid, advisory);
            recoverCreatedCase(existing.asObjectable(), task, result);
            return;
        }

        PrismObject<ResourceType> resourceObject = getResourceIfExists(resourceOid, result);
        if (resourceObject == null) {
            return;
        }
        CaseType aCase = ConnectorAdvisoryCaseSupport.createCase(
                caseOid,
                resourceObject.asObjectable(),
                advisory,
                connectorsByOid,
                task.getOwnerRef(),
                clock.currentTimeXMLGregorianCalendar());
        try {
            repositoryService.addObject(aCase.asPrismObject(), null, result);
        } catch (ObjectAlreadyExistsException e) {
            result.muteLastSubresultError();
            PrismObject<CaseType> concurrentlyCreated = getCaseIfExists(caseOid, result);
            if (concurrentlyCreated == null) {
                throw e;
            }
            verifyReservedCase(concurrentlyCreated.asObjectable(), resourceOid, advisory);
            aCase = concurrentlyCreated.asObjectable();
        }
        recoverCreatedCase(aCase, task, result);
    }

    private void verifyReservedCase(CaseType aCase, String resourceOid, ResourceConnectorAdvisoryType advisory) {
        AdvisoryIdentity expected = ConnectorAdvisoryCaseSupport.identity(resourceOid, advisory);
        if (expected == null
                || !matchesIdentity(aCase, expected)
                || !ConnectorAdvisoryCaseSupport.hasSameMaterialDetails(getSnapshotRequired(aCase), advisory)) {
            throw new SystemException("Reserved connector advisory case OID " + aCase.getOid() + " is occupied by a different case");
        }
    }

    private void recoverCreatedCase(CaseType aCase, Task task, OperationResult result) {
        if (SchemaConstants.CASE_STATE_CREATED.equals(aCase.getState())) {
            caseEventDispatcher.dispatchCaseCreationEvent(aCase, task, result);
        }
    }

    private void closeObsoleteCases(String resourceOid, Task task, OperationResult result) throws CommonException {
        PrismObject<ResourceType> resourceObject = getResourceIfExists(resourceOid, result);
        if (resourceObject == null) {
            closeCasesForDeletedResource(resourceOid, task, result);
            return;
        }

        ResourceType resource = resourceObject.asObjectable();
        List<PrismObject<CaseType>> cases = searchCases(resourceOid, result);
        for (PrismObject<CaseType> caseObject : cases) {
            CaseType aCase = caseObject.asObjectable();
            if (!isManagedCase(aCase) || CaseTypeUtil.isClosed(aCase)) {
                continue;
            }
            ResourceConnectorAdvisoryType snapshot = getSnapshot(aCase);
            AdvisoryIdentity caseIdentity = getIdentity(aCase);
            if (snapshot == null || caseIdentity == null) {
                continue;
            }
            ResourceConnectorAdvisoryType current = findAdvisory(resource, resourceOid, caseIdentity);
            if (current == null) {
                closeCase(
                        caseObject,
                        hasReplacementAdvisory(resource, snapshot) ? OUTCOME_SUPERSEDED : OUTCOME_RESOLVED,
                        task,
                        result);
            } else if (current.isIgnored()) {
                closeCase(caseObject, OUTCOME_RESOLVED, task, result);
            } else if (!ConnectorAdvisoryCaseSupport.hasSameMaterialDetails(snapshot, current)) {
                closeCase(caseObject, OUTCOME_SUPERSEDED, task, result);
            } else if (!Objects.equals(aCase.getOid(), getOid(current.getCaseRef()))) {
                PrismObject<CaseType> preferred = getCaseIfExists(getOid(current.getCaseRef()), result);
                if (preferred != null) {
                    closeCase(caseObject, OUTCOME_SUPERSEDED, task, result);
                }
            }
        }
    }

    private boolean hasReplacementAdvisory(ResourceType resource, ResourceConnectorAdvisoryType obsolete) {
        String currentConnectorOid = getCurrentConnectorOid(obsolete);
        if (obsolete.getPath() == null || currentConnectorOid == null) {
            return false;
        }
        return resource.getConnectorAdvisory().stream()
                .filter(this::isManagedAdvisory)
                .filter(current -> current.getPath() != null)
                .anyMatch(current ->
                        Objects.equals(getOid(obsolete.getHolderRef()), getOid(current.getHolderRef()))
                                && obsolete.getPath().getItemPath().equivalent(current.getPath().getItemPath())
                                && obsolete.getKind() == current.getKind()
                                && currentConnectorOid.equals(getCurrentConnectorOid(current)));
    }

    private @Nullable String getCurrentConnectorOid(ResourceConnectorAdvisoryType advisory) {
        return advisory.getCurrent() != null
                ? getOid(advisory.getCurrent().getConnectorRef())
                : null;
    }

    private void closeCasesForDeletedResource(String resourceOid, Task task, OperationResult result) throws CommonException {
        closeActiveCases(
                searchCases(resourceOid, result).stream()
                        .filter(caseObject -> isManagedCase(caseObject.asObjectable()))
                        .toList(),
                OUTCOME_RESOLVED,
                task,
                result);
    }

    private void closeDuplicateActiveCases(List<PrismObject<CaseType>> cases, String retainedCaseOid, Task task, OperationResult result) throws CommonException {
        for (PrismObject<CaseType> caseObject : cases) {
            if (!Objects.equals(retainedCaseOid, caseObject.getOid())
                    && !CaseTypeUtil.isClosed(caseObject.asObjectable())) {
                closeCase(caseObject, OUTCOME_SUPERSEDED, task, result);
            }
        }
    }

    private void closeActiveCases(List<PrismObject<CaseType>> cases, String outcome, Task task, OperationResult result) throws CommonException {
        for (PrismObject<CaseType> caseObject : cases) {
            if (!CaseTypeUtil.isClosed(caseObject.asObjectable())) {
                closeCase(caseObject, outcome, task, result);
            }
        }
    }

    private boolean recoverClosingUserDecisionCases(List<PrismObject<CaseType>> cases, Task task, OperationResult result) throws CommonException {
        boolean recoveredAny = false;
        for (PrismObject<CaseType> caseObject : cases) {
            CaseType aCase = caseObject.asObjectable();
            if (isManagedCase(aCase) && CaseState.of(aCase).isClosing() && hasUserDecisionOutcome(aCase)) {
                recoveredAny = true;
                caseEngine.closeCase(caseObject.getOid(), aCase.getOutcome(), task, result);
            }
        }
        return recoveredAny;
    }

    private void closeCase(PrismObject<CaseType> caseObject, String automaticOutcome, Task task, OperationResult result) throws CommonException {
        CaseType aCase = caseObject.asObjectable();
        String outcome = CaseState.of(aCase).isClosing() && hasUserDecisionOutcome(aCase) ? aCase.getOutcome() : automaticOutcome;
        caseEngine.closeCase(caseObject.getOid(), outcome, task, result);
    }

    private boolean hasUserDecisionOutcome(CaseType aCase) {
        return aCase.getOutcome() != null && !isAutomaticallyClosed(aCase);
    }

    private void reserveCaseOid(PrismObject<ResourceType> resourceObject, ResourceConnectorAdvisoryType advisory, String caseOid,
            OperationResult result) throws SchemaException, ObjectNotFoundException, ObjectAlreadyExistsException, PreconditionViolationException {
        if (Objects.equals(caseOid, getOid(advisory.getCaseRef()))) {
            return;
        }
        if (advisory.getId() == null) {
            throw new SystemException("Persisted connector advisory on resource " + resourceObject.getOid()
                    + " has no container ID; its case reference cannot be updated safely");
        }
        List<ItemDelta<?, ?>> modifications = prismContext.deltaFor(ResourceType.class)
                .item(ResourceType.F_CONNECTOR_ADVISORY, advisory.getId(), ResourceConnectorAdvisoryType.F_CASE_REF)
                .replace(new ObjectReferenceType().oid(caseOid).type(CaseType.COMPLEX_TYPE))
                .asItemDeltas();
        repositoryService.modifyObject(
                ResourceType.class,
                resourceObject.getOid(),
                modifications,
                new VersionPrecondition<>(resourceObject),
                null,
                result);
    }

    private boolean isReusableCase(@Nullable PrismObject<CaseType> caseObject, AdvisoryIdentity identity, ResourceConnectorAdvisoryType advisory) {
        if (caseObject == null || !matchesIdentity(caseObject.asObjectable(), identity)) {
            return false;
        }
        CaseType aCase = caseObject.asObjectable();
        return ConnectorAdvisoryCaseSupport.hasSameMaterialDetails(getSnapshotRequired(aCase), advisory)
                && (!CaseTypeUtil.isClosed(aCase) || !isAutomaticallyClosed(aCase));
    }

    private boolean isAutomaticallyClosed(CaseType aCase) {
        return OUTCOME_RESOLVED.equals(aCase.getOutcome()) || OUTCOME_SUPERSEDED.equals(aCase.getOutcome());
    }

    private @Nullable ResourceConnectorAdvisoryType findAdvisory(ResourceType resource, String resourceOid, AdvisoryIdentity expectedIdentity) {
        return resource.getConnectorAdvisory().stream()
                .filter(this::isManagedAdvisory)
                .filter(advisory -> {
                    AdvisoryIdentity identity =
                            ConnectorAdvisoryCaseSupport.identity(resourceOid, advisory);
                    return identity != null && identity.matches(expectedIdentity);
                })
                .findFirst()
                .orElse(null);
    }

    private boolean isManagedAdvisory(ResourceConnectorAdvisoryType advisory) {
        return ConnectorAdvisoryCaseUtil.supportsLocalReplacement(advisory.getKind());
    }

    private boolean hasCaseTarget(ResourceConnectorAdvisoryType advisory) {
        return advisory.getProposed() != null && advisory.getProposed().getConnectorRef() != null
                || advisory.getCurrent() != null && advisory.getCurrent().getConnectorRef() != null;
    }

    private boolean isManagedCase(CaseType aCase) {
        ResourceConnectorAdvisoryType snapshot = getSnapshot(aCase);
        return snapshot != null && isManagedAdvisory(snapshot);
    }

    private boolean matchesIdentity(CaseType aCase, AdvisoryIdentity expectedIdentity) {
        AdvisoryIdentity caseIdentity = getIdentity(aCase);
        return caseIdentity != null && caseIdentity.matches(expectedIdentity);
    }

    private @Nullable AdvisoryIdentity getIdentity(CaseType aCase) {
        ResourceConnectorAdvisoryType snapshot = getSnapshot(aCase);
        String resourceOid = getOid(aCase.getObjectRef());
        return snapshot != null && resourceOid != null
                ? ConnectorAdvisoryCaseSupport.identity(resourceOid, snapshot)
                : null;
    }

    private @Nullable ResourceConnectorAdvisoryType getSnapshot(CaseType aCase) {
        return aCase.getConnectorAdvisoryContext() != null
                ? aCase.getConnectorAdvisoryContext().getAdvisory()
                : null;
    }

    private ResourceConnectorAdvisoryType getSnapshotRequired(CaseType aCase) {
        ResourceConnectorAdvisoryType snapshot = getSnapshot(aCase);
        if (snapshot == null) {
            throw new SystemException("Connector advisory case " + aCase.getOid() + " has no advisory context");
        }
        return snapshot;
    }

    private List<PrismObject<CaseType>> searchCases(String resourceOid, OperationResult result) throws SchemaException {
        ObjectQuery query = prismContext.queryFor(CaseType.class)
                .item(CaseType.F_OBJECT_REF).ref(resourceOid)
                .and().item(CaseType.F_ARCHETYPE_REF)
                .ref(SystemObjectsType.ARCHETYPE_CONNECTOR_ADVISORY_CASE.value())
                .build();
        return repositoryService.searchObjects(CaseType.class, query, null, result);
    }

    private List<PrismObject<CaseType>> searchAllCases(OperationResult result) throws SchemaException {
        ObjectQuery query = prismContext.queryFor(CaseType.class)
                .item(CaseType.F_ARCHETYPE_REF)
                .ref(SystemObjectsType.ARCHETYPE_CONNECTOR_ADVISORY_CASE.value())
                .build();
        return repositoryService.searchObjects(CaseType.class, query, null, result);
    }

    private @Nullable PrismObject<ResourceType> getResourceIfExists(String resourceOid, OperationResult result) throws SchemaException {
        try {
            return repositoryService.getObject(ResourceType.class, resourceOid, createAllowNotFoundCollection(), result);
        } catch (ObjectNotFoundException e) {
            result.muteLastSubresultError();
            return null;
        }
    }

    private @Nullable PrismObject<CaseType> getCaseIfExists(@Nullable String caseOid, OperationResult result) throws SchemaException {
        if (caseOid == null) {
            return null;
        }
        try {
            return repositoryService.getObject(CaseType.class, caseOid, createAllowNotFoundCollection(), result);
        } catch (ObjectNotFoundException e) {
            result.muteLastSubresultError();
            return null;
        }
    }

    private @Nullable PrismObject<CaseType> findCase(List<PrismObject<CaseType>> cases, @Nullable String caseOid) {
        if (caseOid == null) {
            return null;
        }
        return cases.stream()
                .filter(caseObject -> caseOid.equals(caseObject.getOid()))
                .findFirst()
                .orElse(null);
    }

    private static @Nullable String getOid(@Nullable ObjectReferenceType reference) {
        return reference != null ? reference.getOid() : null;
    }

    private void logRetry(String resourceOid, int attempt) {
        LOGGER.debug("Resource {} changed while reserving its connector advisory case; retrying ({}/{})",
                resourceOid, attempt, MAX_CONCURRENT_UPDATE_ATTEMPTS);
    }
}
