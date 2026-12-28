/*
 * Copyright (C) 2010-2026 Evolveum and contributors
 *
 * Licensed under the EUPL-1.2 or later.
 */

package com.evolveum.midpoint.model.impl.actions;

import static com.evolveum.midpoint.security.api.AuthorizationConstants.*;

import java.util.List;
import java.util.Locale;

import org.jetbrains.annotations.NotNull;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import com.evolveum.midpoint.common.LocalizationService;
import com.evolveum.midpoint.model.api.ActionService;
import com.evolveum.midpoint.model.api.ModelService;
import com.evolveum.midpoint.model.api.ServerInformation;
import com.evolveum.midpoint.model.api.ServerInformation.BuildInformation;
import com.evolveum.midpoint.model.api.ServerInformation.ClusterInformation;
import com.evolveum.midpoint.model.api.ServerInformation.Section;
import com.evolveum.midpoint.repo.api.RepositoryService;
import com.evolveum.midpoint.repo.common.SystemObjectCache;
import com.evolveum.midpoint.repo.common.subscription.SubscriptionState;
import com.evolveum.midpoint.repo.common.subscription.SubscriptionStateCache;
import com.evolveum.midpoint.schema.AccessDecision;
import com.evolveum.midpoint.schema.result.OperationResult;
import com.evolveum.midpoint.schema.util.ObjectTypeUtil;
import com.evolveum.midpoint.schema.util.SystemConfigurationTypeUtil;
import com.evolveum.midpoint.security.enforcer.api.SecurityEnforcer;
import com.evolveum.midpoint.task.api.Task;
import com.evolveum.midpoint.task.api.TaskManager;
import com.evolveum.midpoint.util.CheckedFunction;
import com.evolveum.midpoint.util.exception.CommonException;
import com.evolveum.midpoint.util.exception.SchemaException;
import com.evolveum.midpoint.util.exception.SecurityViolationException;
import com.evolveum.midpoint.util.logging.LoggingUtils;
import com.evolveum.midpoint.util.logging.Trace;
import com.evolveum.midpoint.util.logging.TraceManager;
import com.evolveum.midpoint.xml.ns._public.common.common_3.*;

/**
 * Collects the {@link ServerInformation}, with regard to the authorizations of the logged-in user.
 *
 * @see ActionService#getServerInformation(Task, OperationResult)
 */
@Component
class ServerInformationProvider {

    private static final Trace LOGGER = TraceManager.getTrace(ServerInformationProvider.class);

    private static final String OP_PREFIX = ServerInformationProvider.class.getName() + ".";
    private static final String OP_GET_BUILD = OP_PREFIX + "getBuild";
    private static final String OP_GET_CLUSTER = OP_PREFIX + "getCluster";
    private static final String OP_GET_DEPLOYMENT = OP_PREFIX + "getDeployment";
    private static final String OP_GET_SUBSCRIPTION = OP_PREFIX + "getSubscription";
    private static final String OP_GET_REPOSITORY = OP_PREFIX + "getRepository";
    private static final String OP_GET_CURRENT_USER = OP_PREFIX + "getCurrentUser";

    /** The same authorizations as the About page has. */
    private static final List<String> ABOUT_ACTIONS =
            List.of(AUTZ_GUI_ALL_URL, AUTZ_UI_CONFIGURATION_ALL_URL, AUTZ_UI_CONFIGURATION_ABOUT_URL);

    @Autowired private ModelService modelService;
    @Autowired @Qualifier("repositoryService") private RepositoryService repositoryService;
    @Autowired private TaskManager taskManager;
    @Autowired private SecurityEnforcer securityEnforcer;
    @Autowired private SystemObjectCache systemObjectCache;
    @Autowired private SubscriptionStateCache subscriptionStateCache;
    @Autowired private LocalizationService localizationService;

    @NotNull ServerInformation getServerInformation(@NotNull Task task, @NotNull OperationResult result) {
        var build = getSection(OP_GET_BUILD, result, r -> getBuild());
        var cluster = getSection(OP_GET_CLUSTER, result, r -> getCluster(task, r));
        var deployment = getSection(OP_GET_DEPLOYMENT, result, r -> getDeployment(task, r));
        var subscription = getSection(OP_GET_SUBSCRIPTION, result, r -> getSubscription(deployment, r));
        var repository = getSection(OP_GET_REPOSITORY, result, r -> {
            authorizeAbout(task, r);
            return Section.available(repositoryService.getRepositoryDiag());
        });
        var currentUser = getSection(OP_GET_CURRENT_USER, result, r -> getCurrentUser());
        return new ServerInformation(build, cluster, deployment, subscription, repository, currentUser);
    }

    /** Obtains a single section, converting exceptions to the respective availability. */
    private <T> @NotNull Section<T> getSection(
            String operation, OperationResult parentResult, CheckedFunction<OperationResult, Section<T>> provider) {
        OperationResult result = parentResult.createSubresult(operation);
        try {
            return provider.apply(result);
        } catch (SecurityViolationException e) {
            LOGGER.debug("Not authorized for {}: {}", operation, e.getMessage());
            // Missing authorization is an expected situation, so it should not be reported as an error, even in nested results
            result.muteErrorsRecursively();
            result.recordHandledError(e);
            return Section.notAuthorized();
        } catch (CommonException | RuntimeException e) {
            LoggingUtils.logUnexpectedException(LOGGER, "Couldn't obtain server information ({})", e, operation);
            result.recordException(e);
            return Section.error();
        } finally {
            result.close();
        }
    }

    private Section<BuildInformation> getBuild() {
        return Section.available(
                new BuildInformation(
                        getSystemProperty("midpoint.system.version"),
                        getSystemProperty("midpoint.system.build"),
                        getSystemProperty("midpoint.system.branch"),
                        getSystemProperty("midpoint.system.buildTimestamp")));
    }

    /** The `midpoint-system.properties` file is one of the sources of {@link LocalizationService}. */
    private String getSystemProperty(String key) {
        return localizationService.translate(key, null, Locale.getDefault());
    }

    private Section<ClusterInformation> getCluster(Task task, OperationResult result) throws CommonException {
        List<NodeType> nodes = modelService.searchObjects(NodeType.class, null, null, task, result).stream()
                .map(node -> node.asObjectable())
                .toList();
        if (nodes.isEmpty()) {
            // The local node is always registered, so there is at least one node that is hidden from the caller.
            return Section.notAuthorized();
        }
        String localNodeId = taskManager.getNodeId();
        NodeType localNode = nodes.stream()
                .filter(node -> localNodeId.equals(node.getNodeIdentifier()))
                .findFirst()
                .orElse(null);
        return Section.available(new ClusterInformation(localNode, nodes));
    }

    private Section<DeploymentInformationType> getDeployment(Task task, OperationResult result) throws CommonException {
        SystemConfigurationType systemConfig = systemObjectCache.getSystemConfigurationBean(result);
        if (systemConfig == null) {
            return Section.available(null);
        }
        DeploymentInformationType deploymentInformation = modelService
                .getObject(SystemConfigurationType.class, systemConfig.getOid(), null, task, result)
                .asObjectable()
                .getDeploymentInformation();
        if (deploymentInformation == null && systemConfig.getDeploymentInformation() != null) {
            return Section.notAuthorized();
        }
        return Section.available(deploymentInformation);
    }

    private Section<SubscriptionState> getSubscription(
            Section<DeploymentInformationType> deployment, OperationResult result) throws SchemaException {
        if (!deployment.isAvailable()) {
            return new Section<>(deployment.availability(), null);
        }
        String fullSubscriptionId =
                SystemConfigurationTypeUtil.getSubscriptionId(systemObjectCache.getSystemConfigurationBean(result));
        String subscriptionId = deployment.value() != null ? deployment.value().getSubscriptionIdentifier() : null;
        if (fullSubscriptionId != null && subscriptionId == null) {
            return Section.notAuthorized();
        }
        return Section.available(subscriptionStateCache.getSubscriptionState(result));
    }

    private Section<ObjectReferenceType> getCurrentUser() {
        var principal = securityEnforcer.getMidPointPrincipal();
        return Section.available(
                principal != null ? ObjectTypeUtil.createObjectRef(principal.getFocus()) : null);
    }

    /**
     * TODO is it an appropriate way to authorize the information from About page?
     */
    private void authorizeAbout(Task task, OperationResult result) throws CommonException {
        var decision = securityEnforcer.decideAccess(securityEnforcer.getMidPointPrincipal(), ABOUT_ACTIONS, task, result);
        if (decision != AccessDecision.ALLOW) {
            throw new SecurityViolationException("Not authorized to see the implementation details of the server");
        }
    }
}
