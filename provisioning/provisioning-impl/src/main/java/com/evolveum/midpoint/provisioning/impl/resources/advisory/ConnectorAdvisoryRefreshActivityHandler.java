/*
 * Copyright (C) 2010-2026 Evolveum and contributors
 *
 * Licensed under the EUPL-1.2 or later.
 */

package com.evolveum.midpoint.provisioning.impl.resources.advisory;

import static com.evolveum.midpoint.schema.GetOperationOptions.readOnly;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.jetbrains.annotations.NotNull;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import com.evolveum.midpoint.prism.PrismObject;
import com.evolveum.midpoint.prism.delta.ItemDelta;
import com.evolveum.midpoint.prism.PrismContext;
import com.evolveum.midpoint.provisioning.api.ConnectorAdvisoryRefreshService;
import com.evolveum.midpoint.provisioning.impl.resources.ResourceManager;
import com.evolveum.midpoint.repo.api.PreconditionViolationException;
import com.evolveum.midpoint.repo.api.RepositoryService;
import com.evolveum.midpoint.repo.api.VersionPrecondition;
import com.evolveum.midpoint.repo.common.activity.handlers.ActivityHandler;
import com.evolveum.midpoint.repo.common.activity.handlers.ActivityHandlerRegistry;
import com.evolveum.midpoint.repo.common.activity.run.AbstractActivityRun;
import com.evolveum.midpoint.repo.common.activity.run.ActivityRunInstantiationContext;
import com.evolveum.midpoint.schema.result.OperationResult;
import com.evolveum.midpoint.schema.util.ResourceTypeUtil;
import com.evolveum.midpoint.task.api.Task;
import com.evolveum.midpoint.task.api.TaskManager;
import com.evolveum.midpoint.util.exception.CommonException;
import com.evolveum.midpoint.util.exception.ConfigurationException;
import com.evolveum.midpoint.util.exception.ObjectAlreadyExistsException;
import com.evolveum.midpoint.util.exception.ObjectNotFoundException;
import com.evolveum.midpoint.util.exception.SchemaException;
import com.evolveum.midpoint.util.logging.Trace;
import com.evolveum.midpoint.util.logging.TraceManager;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ConnectorAdvisoryRefreshWorkDefinitionType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ConnectorType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.NodeLocalConnectorType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.NodeType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ResourceType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.SystemObjectsType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.WorkDefinitionsType;

/** Activity handler for the connector advisory refresh. */
@Component
public class ConnectorAdvisoryRefreshActivityHandler
        implements ActivityHandler<ConnectorAdvisoryRefreshWorkDefinition, ConnectorAdvisoryRefreshActivityHandler>,
        ConnectorAdvisoryRefreshService {

    private static final Trace LOGGER = TraceManager.getTrace(ConnectorAdvisoryRefreshActivityHandler.class);

    @Autowired private ActivityHandlerRegistry handlerRegistry;
    @Autowired @Qualifier("cacheRepositoryService") private RepositoryService repositoryService;
    @Autowired private TaskManager taskManager;
    @Autowired private PrismContext prismContext;
    @Autowired private ResourceManager resourceManager;
    @Autowired private ConnectorAdvisoryCaseReconciler caseReconciler;

    record AvailabilitySnapshot(
            Map<String, ConnectorType> connectorsByOid,
            ConnectorAdvisoryEvaluator evaluator,
            int aliveNodes) {
    }

    record ResourceRefreshResult(boolean advisoriesUpdated) {
    }

    @PostConstruct
    public void register() {
        handlerRegistry.register(
                ConnectorAdvisoryRefreshWorkDefinitionType.COMPLEX_TYPE,
                WorkDefinitionsType.F_CONNECTOR_ADVISORY_REFRESH,
                ConnectorAdvisoryRefreshWorkDefinition.class,
                ConnectorAdvisoryRefreshWorkDefinition::new,
                this);
    }

    @PreDestroy
    public void unregister() {
        handlerRegistry.unregister(
                ConnectorAdvisoryRefreshWorkDefinitionType.COMPLEX_TYPE,
                ConnectorAdvisoryRefreshWorkDefinition.class);
    }

    @Override
    public AbstractActivityRun<ConnectorAdvisoryRefreshWorkDefinition, ConnectorAdvisoryRefreshActivityHandler, ?> createActivityRun
            (@NotNull ActivityRunInstantiationContext<ConnectorAdvisoryRefreshWorkDefinition, ConnectorAdvisoryRefreshActivityHandler> context, @NotNull OperationResult result) {
        return new ConnectorAdvisoryRefreshActivityRun(context);
    }

    @Override
    public String getIdentifierPrefix() {
        return "connector-advisory-refresh";
    }

    @Override
    public String getDefaultArchetypeOid() {
        return SystemObjectsType.ARCHETYPE_SYSTEM_TASK.value();
    }

    List<PrismObject<ConnectorType>> getConnectors(OperationResult result) throws SchemaException {
        return repositoryService.searchObjects(ConnectorType.class, null, readOnly(), result);
    }

    List<PrismObject<NodeType>> getNodes(OperationResult result) throws SchemaException {
        return repositoryService.searchObjects(NodeType.class, null, readOnly(), result);
    }

    List<PrismObject<ResourceType>> getResources(OperationResult result) throws SchemaException {
        return repositoryService.searchObjects(ResourceType.class, null, readOnly(), result);
    }

    AvailabilitySnapshot createAvailabilitySnapshot(List<PrismObject<ConnectorType>> connectors, List<PrismObject<NodeType>> nodes) {
        Map<String, ConnectorType> connectorsByOid = new HashMap<>();
        connectors.forEach(connector ->
                connectorsByOid.put(connector.getOid(), connector.asObjectable()));

        int aliveNodes = 0;
        Map<String, Integer> connectorNodeCounts = new HashMap<>();
        for (PrismObject<NodeType> nodeObject : nodes) {
            NodeType node = nodeObject.asObjectable();
            if (!isUpAndAlive(node)) {
                continue;
            }
            aliveNodes++;
            Set<String> connectorsOnNode = new HashSet<>();
            for (NodeLocalConnectorType entry : node.getLocalConnector()) {
                if (entry.getConnectorRef() != null && entry.getConnectorRef().getOid() != null) {
                    connectorsOnNode.add(entry.getConnectorRef().getOid());
                }
            }
            connectorsOnNode.forEach(connectorOid -> connectorNodeCounts.merge(connectorOid, 1, Integer::sum));
        }
        return new AvailabilitySnapshot(
                connectorsByOid,
                new ConnectorAdvisoryEvaluator(connectorsByOid, connectorNodeCounts, aliveNodes),
                aliveNodes);
    }

    @Override
    public void refreshResource(@NotNull String resourceOid, @NotNull Task task, @NotNull OperationResult result) throws CommonException {
        AvailabilitySnapshot snapshot = createAvailabilitySnapshot(getConnectors(result), getNodes(result));
        PrismObject<ResourceType> resourceObject = getResource(resourceOid, result);
        if (ResourceTypeUtil.isAbstract(resourceObject.asObjectable())) {
            result.addReturn("connectorAdvisoryRefreshSkippedAbstractResource", true);
            return;
        }
        refreshResource(resourceObject, snapshot, task, result);
    }

    ResourceRefreshResult refreshResource(PrismObject<ResourceType> resourceObject, AvailabilitySnapshot snapshot,
            Task task, OperationResult result) throws CommonException {
        ResourceType resource = resourceObject.asObjectable();
        var references = resolveConnectorReferences(resource, result);
        references.forEach(reference ->
                LOGGER.debug("Resolved connector reference on resource {}: holder={}, path={}, connectorOid={}",
                        resource.getOid(), reference.holderRef(), reference.path(), reference.connectorOid()));
        ConnectorAdvisoryReconciler.ReconciliationResult reconciliationResult =
                new ConnectorAdvisoryReconciler(this, snapshot.evaluator())
                        .reconcile(resource.getOid(), resource.getVersion(), references, result);
        if (reconciliationResult.isReadyForCaseReconciliation()) {
            reconcileCases(resource.getOid(), snapshot.connectorsByOid(), task, result);
        }
        return new ResourceRefreshResult(reconciliationResult.isUpdated());
    }

    PrismObject<ResourceType> getResource(String oid, OperationResult result) throws SchemaException, ObjectNotFoundException {
        return repositoryService.getObject(ResourceType.class, oid, readOnly(), result);
    }

    List<ResourceManager.ResolvedConnectorReference> resolveConnectorReferences(ResourceType resource, OperationResult result) throws SchemaException, ConfigurationException, ObjectNotFoundException {
        return resourceManager.resolveConnectorReferences(resource, result);
    }

    boolean isUpAndAlive(NodeType node) {
        return taskManager.isUpAndAlive(node);
    }

    PrismContext getPrismContext() {
        return prismContext;
    }

    boolean updateAvailability(ConnectorType connector, boolean available, OperationResult result) throws SchemaException, ObjectNotFoundException, ObjectAlreadyExistsException {
        if (Objects.equals(connector.isAvailable(), available)) {
            return false;
        }
        var modifications = prismContext.deltaFor(ConnectorType.class)
                .item(ConnectorType.F_AVAILABLE)
                .replace(available)
                .asItemDeltas();
        repositoryService.modifyObject(ConnectorType.class, connector.getOid(), modifications, result);
        return true;
    }

    void modifyResource(PrismObject<ResourceType> resource, List<ItemDelta<?, ?>> modifications, OperationResult result)
            throws SchemaException, ObjectNotFoundException, ObjectAlreadyExistsException, PreconditionViolationException {
        repositoryService.modifyObject(
                ResourceType.class,
                resource.getOid(),
                modifications,
                new VersionPrecondition<>(resource),
                null,
                result);
    }

    void reconcileCases(String resourceOid, Map<String, ConnectorType> connectorsByOid, Task task, OperationResult result) throws CommonException {
        caseReconciler.reconcile(resourceOid, connectorsByOid, task, result);
    }

    void closeCasesForDeletedResources(Task task, OperationResult result) throws CommonException {
        caseReconciler.closeCasesForDeletedResources(task, result);
    }
}
