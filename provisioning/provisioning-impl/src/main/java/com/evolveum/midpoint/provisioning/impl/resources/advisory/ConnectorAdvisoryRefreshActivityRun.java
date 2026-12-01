/*
 * Copyright (C) 2010-2026 Evolveum and contributors
 *
 * Licensed under the EUPL-1.2 or later.
 */

package com.evolveum.midpoint.provisioning.impl.resources.advisory;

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
import com.evolveum.midpoint.xml.ns._public.common.common_3.QualifiedItemProcessingOutcomeType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ResourceType;

/** Computes cluster-wide availability and maintains connector advisories on concrete resources. */
final class ConnectorAdvisoryRefreshActivityRun extends LocalActivityRun<ConnectorAdvisoryRefreshWorkDefinition, ConnectorAdvisoryRefreshActivityHandler, AbstractActivityWorkStateType> {

    private static final Trace LOGGER = TraceManager.getTrace(ConnectorAdvisoryRefreshActivityRun.class);

    private static final String OP_REFRESH_RESOURCE_ADVISORIES = ConnectorAdvisoryRefreshActivityRun.class.getName() + ".refreshResourceAdvisories";

    ConnectorAdvisoryRefreshActivityRun(@NotNull ActivityRunInstantiationContext<ConnectorAdvisoryRefreshWorkDefinition, ConnectorAdvisoryRefreshActivityHandler> context) {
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

            ConnectorAdvisoryRefreshActivityHandler.AvailabilitySnapshot availabilitySnapshot = getActivityHandler().createAvailabilitySnapshot(connectors, nodes);
            for (int i = 0; i < nodes.size(); i++) {
                if (!canRun()) {
                    return standardRunResult();
                }
                incrementOutcomeProgress(ItemProcessingOutcomeType.SUCCESS);
            }

            int aliveNodes = availabilitySnapshot.aliveNodes();
            ConnectorAdvisoryEvaluator evaluator = availabilitySnapshot.evaluator();

            int availableOnAllNodes = 0;
            int availableOnSomeNodes = 0;
            int unavailable = 0;
            int availabilityUpdates = 0;
            if (aliveNodes == 0) {
                LOGGER.warn("No UP and alive nodes found; local connector availability will not be updated");
            }
            for (PrismObject<ConnectorType> connectorObject : connectors) {
                if (!canRun()) {
                    return standardRunResult();
                }
                ConnectorType connector = connectorObject.asObjectable();
                if (connector.getConnectorHostRef() == null && aliveNodes > 0) {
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
            int resourcesWithRefreshErrors = 0;
            int resourceAdvisoryUpdates = 0;
            for (PrismObject<ResourceType> resourceObject : resources) {
                if (!canRun()) {
                    return standardRunResult();
                }
                ResourceType resource = resourceObject.asObjectable();
                if (ResourceTypeUtil.isAbstract(resource)) {
                    incrementOutcomeProgress(ItemProcessingOutcomeType.SKIP);
                    continue;
                }

                OperationResult resourceResult = result.createMinorSubresult(OP_REFRESH_RESOURCE_ADVISORIES);
                resourceResult.addParam("resourceOid", resource.getOid());
                try {
                    ConnectorAdvisoryRefreshActivityHandler.ResourceRefreshResult refreshResult = getActivityHandler().refreshResource(
                            resourceObject, availabilitySnapshot, runningTask, resourceResult);
                    if (refreshResult.advisoriesUpdated()) {
                        resourceAdvisoryUpdates++;
                    }
                    resourceResult.recordSuccess();
                    incrementOutcomeProgress(ItemProcessingOutcomeType.SUCCESS);
                } catch (CommonException | RuntimeException e) {
                    resourcesWithRefreshErrors++;
                    String message = "Couldn't refresh connector advisories for resource " + resource.getOid();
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
                    + "availableOnAllNodes=%d, availableOnSomeNodes=%d, unavailable=%d, "
                    + "availabilityUpdates=%d, resources=%d, resourcesWithRefreshErrors=%d, "
                    + "resourceAdvisoryUpdates=%d")
                    .formatted(
                            connectors.size(), nodes.size(), aliveNodes,
                            availableOnAllNodes, availableOnSomeNodes, unavailable,
                            availabilityUpdates, resources.size(), resourcesWithRefreshErrors,
                            resourceAdvisoryUpdates);
            LOGGER.info(summary);
            result.addReturn("connectorCount", connectors.size());
            result.addReturn("nodeCount", nodes.size());
            result.addReturn("aliveNodeCount", aliveNodes);
            result.addReturn("availableOnAllNodesCount", availableOnAllNodes);
            result.addReturn("availableOnSomeNodesCount", availableOnSomeNodes);
            result.addReturn("unavailableCount", unavailable);
            result.addReturn("availabilityUpdateCount", availabilityUpdates);
            result.addReturn("resourceCount", resources.size());
            result.addReturn("resourcesWithRefreshErrorsCount", resourcesWithRefreshErrors);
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
