/*
 * Copyright (C) 2010-2026 Evolveum and contributors
 *
 * Licensed under the EUPL-1.2 or later.
 */

package com.evolveum.midpoint.provisioning.impl.resources.advisory;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import org.jetbrains.annotations.NotNull;

import com.evolveum.midpoint.prism.PrismObject;
import com.evolveum.midpoint.repo.common.activity.run.ActivityReportingCharacteristics;
import com.evolveum.midpoint.repo.common.activity.run.ActivityRunException;
import com.evolveum.midpoint.repo.common.activity.run.ActivityRunInstantiationContext;
import com.evolveum.midpoint.repo.common.activity.run.ActivityRunResult;
import com.evolveum.midpoint.repo.common.activity.run.LocalActivityRun;
import com.evolveum.midpoint.schema.result.OperationResult;
import com.evolveum.midpoint.schema.util.ResourceTypeUtil;
import com.evolveum.midpoint.task.api.RunningTask;
import com.evolveum.midpoint.util.exception.CommonException;
import com.evolveum.midpoint.util.logging.Trace;
import com.evolveum.midpoint.util.logging.TraceManager;
import com.evolveum.midpoint.xml.ns._public.common.common_3.AbstractActivityWorkStateType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ConnectorType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ItemProcessingOutcomeType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.NodeLocalConnectorType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.NodeType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.QualifiedItemProcessingOutcomeType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ResourceType;

/** Computes cluster-wide availability and maintains connector advisories on concrete resources. */
final class ConnectorAdvisoryRefreshActivityRun extends LocalActivityRun<ConnectorAdvisoryRefreshWorkDefinition, ConnectorAdvisoryRefreshActivityHandler, AbstractActivityWorkStateType> {

    private static final Trace LOGGER = TraceManager.getTrace(ConnectorAdvisoryRefreshActivityRun.class);

    private static final String OP_RESOLVE_RESOURCE_CONNECTORS =
            ConnectorAdvisoryRefreshActivityRun.class.getName() + ".resolveResourceConnectors";

    ConnectorAdvisoryRefreshActivityRun(
            @NotNull ActivityRunInstantiationContext<ConnectorAdvisoryRefreshWorkDefinition, ConnectorAdvisoryRefreshActivityHandler> context) {
        super(context);
        setInstanceReady();
    }

    @Override
    public @NotNull ActivityReportingCharacteristics createReportingCharacteristics() {
        return super.createReportingCharacteristics()
                .progressSupported(true)
                .progressCommitPointsSupported(false);
    }

    @Override
    protected @NotNull ActivityRunResult runLocally(OperationResult result) throws ActivityRunException, CommonException {
        ensureFullExecution();
        ensureNotInWorkerTask("The connector advisory refresh must run as a single local activity");

        RunningTask runningTask = getRunningTask();
        runningTask.setExecutionSupport(this);
        try {
            var connectors = getActivityHandler().getConnectors(result);
            if (!canRun()) {
                return standardRunResult();
            }
            var nodes = getActivityHandler().getNodes(result);
            if (!canRun()) {
                return standardRunResult();
            }
            var resources = getActivityHandler().getResources(result);
            if (!canRun()) {
                return standardRunResult();
            }

            activityState.getLiveProgress().setExpectedTotal(connectors.size() + nodes.size() + resources.size());
            activityState.updateProgressNoCommit();
            activityState.flushPendingTaskModifications(result);

            int aliveNodes = 0;
            int ignoredNodes = 0;
            int inventoryEntries = 0;
            Map<String, Integer> connectorNodeCounts = new HashMap<>();

            for (PrismObject<NodeType> nodeObject : nodes) {
                if (!canRun()) {
                    return standardRunResult();
                }
                NodeType node = nodeObject.asObjectable();
                if (!getActivityHandler().isUpAndAlive(node)) {
                    ignoredNodes++;
                } else {
                    aliveNodes++;
                    inventoryEntries += node.getLocalConnector().size();
                    Set<String> connectorsOnNode = new HashSet<>();
                    for (NodeLocalConnectorType entry : node.getLocalConnector()) {
                        if (entry.getConnectorRef() != null && entry.getConnectorRef().getOid() != null) {
                            connectorsOnNode.add(entry.getConnectorRef().getOid());
                        }
                    }
                    connectorsOnNode.forEach(
                            connectorOid -> connectorNodeCounts.merge(connectorOid, 1, Integer::sum));
                }
                incrementOutcomeProgress(ItemProcessingOutcomeType.SUCCESS);
            }

            Map<String, ConnectorType> connectorsByOid = new HashMap<>();
            ConnectorAdvisoryEvaluator evaluator =
                    new ConnectorAdvisoryEvaluator(connectorsByOid, connectorNodeCounts, aliveNodes);

            int availableOnAllNodes = 0;
            int availableOnSomeNodes = 0;
            int unavailable = 0;
            int remoteConnectors = 0;
            int availabilityUpdates = 0;
            int localConnectorsWithoutAliveNodes = 0;
            if (aliveNodes == 0) {
                LOGGER.warn("No UP and alive nodes found; local connector availability will not be updated");
            }
            for (PrismObject<ConnectorType> connectorObject : connectors) {
                if (!canRun()) {
                    return standardRunResult();
                }
                ConnectorType connector = connectorObject.asObjectable();
                connectorsByOid.put(connector.getOid(), connector);
                if (connector.getConnectorHostRef() != null) {
                    remoteConnectors++;
                } else if (aliveNodes == 0) {
                    localConnectorsWithoutAliveNodes++;
                } else {
                    ConnectorAdvisoryEvaluator.Availability availability =
                            evaluator.determineAvailability(connector);
                    boolean available = availability != ConnectorAdvisoryEvaluator.Availability.UNAVAILABLE;
                    if (availability == ConnectorAdvisoryEvaluator.Availability.UNAVAILABLE) {
                        unavailable++;
                    } else if (availability == ConnectorAdvisoryEvaluator.Availability.AVAILABLE) {
                        availableOnAllNodes++;
                    } else if (availability == ConnectorAdvisoryEvaluator.Availability.PARTIALLY_AVAILABLE) {
                        availableOnSomeNodes++;
                    }
                    if (getActivityHandler().updateAvailability(connector, available, result)) {
                        availabilityUpdates++;
                    }
                }
                incrementOutcomeProgress(ItemProcessingOutcomeType.SUCCESS);
            }
            ConnectorAdvisoryReconciler reconciler =
                    new ConnectorAdvisoryReconciler(getActivityHandler(), evaluator);

            int concreteResources = 0;
            int abstractResources = 0;
            int resourcesWithResolutionErrors = 0;
            int resolvedConnectorReferences = 0;
            int resourceAdvisoryUpdates = 0;
            for (PrismObject<ResourceType> resourceObject : resources) {
                if (!canRun()) {
                    return standardRunResult();
                }
                ResourceType resource = resourceObject.asObjectable();
                if (ResourceTypeUtil.isAbstract(resource)) {
                    abstractResources++;
                    incrementOutcomeProgress(ItemProcessingOutcomeType.SKIP);
                    continue;
                }

                concreteResources++;
                OperationResult resourceResult = result.createMinorSubresult(OP_RESOLVE_RESOURCE_CONNECTORS);
                resourceResult.addParam("resourceOid", resource.getOid());
                try {
                    var references = getActivityHandler().resolveConnectorReferences(resource, resourceResult);
                    resolvedConnectorReferences += references.size();
                    references.forEach(reference ->
                            LOGGER.debug("Resolved connector reference on resource {}: holder={}, path={}, connectorOid={}",
                                    resource.getOid(), reference.holderRef(), reference.path(), reference.connectorOid()));
                    ConnectorAdvisoryReconciler.ReconciliationResult reconciliationResult = reconciler.reconcile(
                            resource.getOid(), resource.getVersion(), references, resourceResult);
                    if (reconciliationResult.isUpdated()) {
                        resourceAdvisoryUpdates++;
                    }
                    if (reconciliationResult.isReadyForCaseReconciliation()) {
                        getActivityHandler().reconcileCases(
                                resource.getOid(), connectorsByOid, runningTask, resourceResult);
                    }
                    resourceResult.addReturn("resolvedConnectorReferenceCount", references.size());
                    resourceResult.recordSuccess();
                    incrementOutcomeProgress(ItemProcessingOutcomeType.SUCCESS);
                } catch (CommonException | RuntimeException e) {
                    resourcesWithResolutionErrors++;
                    String message = "Couldn't resolve connector references for resource " + resource.getOid();
                    LOGGER.warn("{}: {}", message, e.getMessage());
                    resourceResult.recordPartialError(message, e);
                    incrementOutcomeProgress(ItemProcessingOutcomeType.FAILURE);
                } finally {
                    resourceResult.close();
                }
            }

            if (!canRun()) {
                return standardRunResult();
            }
            getActivityHandler().closeCasesForDeletedResources(runningTask, result);

            String summary = ("Connector advisory refresh: connectorObjects=%d, nodes=%d, aliveNodes=%d, "
                    + "ignoredNodes=%d, inventoryEntries=%d, availableOnAllNodes=%d, "
                    + "availableOnSomeNodes=%d, unavailable=%d, remoteConnectors=%d, "
                    + "localConnectorsWithoutAliveNodes=%d, availabilityUpdates=%d, resources=%d, "
                    + "concreteResources=%d, abstractResources=%d, resourcesWithResolutionErrors=%d, "
                    + "resolvedConnectorReferences=%d, resourceAdvisoryUpdates=%d")
                    .formatted(
                            connectors.size(), nodes.size(), aliveNodes, ignoredNodes, inventoryEntries,
                            availableOnAllNodes, availableOnSomeNodes, unavailable, remoteConnectors,
                            localConnectorsWithoutAliveNodes, availabilityUpdates, resources.size(),
                            concreteResources, abstractResources, resourcesWithResolutionErrors,
                            resolvedConnectorReferences, resourceAdvisoryUpdates);
            LOGGER.info(summary);
            result.addReturn("diagnosticSummary", summary);
            result.addReturn("connectorCount", connectors.size());
            result.addReturn("nodeCount", nodes.size());
            result.addReturn("aliveNodeCount", aliveNodes);
            result.addReturn("availableOnAllNodesCount", availableOnAllNodes);
            result.addReturn("availableOnSomeNodesCount", availableOnSomeNodes);
            result.addReturn("unavailableCount", unavailable);
            result.addReturn("localConnectorsWithoutAliveNodesCount", localConnectorsWithoutAliveNodes);
            result.addReturn("availabilityUpdateCount", availabilityUpdates);
            result.addReturn("resourceCount", resources.size());
            result.addReturn("concreteResourceCount", concreteResources);
            result.addReturn("abstractResourceCount", abstractResources);
            result.addReturn("resourcesWithResolutionErrorsCount", resourcesWithResolutionErrors);
            result.addReturn("resolvedConnectorReferenceCount", resolvedConnectorReferences);
            result.addReturn("resourceAdvisoryUpdateCount", resourceAdvisoryUpdates);

            return standardRunResult();
        } finally {
            runningTask.setExecutionSupport(null);
        }
    }

    private void incrementOutcomeProgress(ItemProcessingOutcomeType outcome) {
        incrementProgress(new QualifiedItemProcessingOutcomeType().outcome(outcome));
    }
}
