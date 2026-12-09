/*
 * Copyright (C) 2010-2026 Evolveum and contributors
 *
 * Licensed under the EUPL-1.2 or later.
 */

package com.evolveum.midpoint.model.intest;

import static com.evolveum.midpoint.schema.constants.SchemaConstants.MODEL_APPROVAL_OUTCOME_APPROVE;
import static com.evolveum.midpoint.schema.constants.SchemaConstants.MODEL_APPROVAL_OUTCOME_REJECT;
import static com.evolveum.midpoint.schema.util.cases.ConnectorAdvisoryCaseUtil.OUTCOME_ACKNOWLEDGE;
import static com.evolveum.midpoint.schema.util.cases.ConnectorAdvisoryCaseUtil.OUTCOME_RESOLVED;
import static com.evolveum.midpoint.schema.util.cases.ConnectorAdvisoryCaseUtil.OUTCOME_SUPERSEDED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.annotation.DirtiesContext.ClassMode;
import org.springframework.test.context.ContextConfiguration;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;

import com.evolveum.midpoint.model.api.CaseService;
import com.evolveum.midpoint.prism.PrismObject;
import com.evolveum.midpoint.prism.path.ItemPath;
import com.evolveum.midpoint.prism.xml.XmlTypeConverter;
import com.evolveum.midpoint.provisioning.api.ConnectorAdvisoryRefreshService;
import com.evolveum.midpoint.schema.constants.TestResourceOpNames;
import com.evolveum.midpoint.schema.result.OperationResult;
import com.evolveum.midpoint.schema.util.WorkItemId;
import com.evolveum.midpoint.schema.util.cases.CaseTypeUtil;
import com.evolveum.midpoint.task.api.Task;
import com.evolveum.midpoint.test.DummyResourceContoller;
import com.evolveum.midpoint.util.exception.CommonException;
import com.evolveum.midpoint.util.exception.ObjectNotFoundException;
import com.evolveum.midpoint.xml.ns._public.common.common_3.AbstractWorkItemOutputType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ArchetypeType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.CaseType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.CaseWorkItemType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ConnectorAdvisoryKindType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ConnectorAdvisoryProposalType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ConnectorAdvisorySeverityType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ConnectorInstanceSpecificationType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ConnectorType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.NodeLocalConnectorType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.NodeOperationalStateType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.NodeType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ObjectReferenceType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ObjectType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ResourceConnectorAdvisoryType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ResourceType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.SuperResourceDeclarationType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.SystemObjectsType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.TaskType;
import com.evolveum.prism.xml.ns._public.types_3.PolyStringType;

/**
 * Integration tests for the connector advisory lifecycle.
 *
 * Covers advisory evaluation and reconciliation, connector availability,
 * case creation and lifecycle, upgrade and downgrade execution, and handling
 * of rejected, acknowledged, or stale advisories.
 *
 * Also verifies idempotency, case supersession, resource deletion and
 * abstract-resource cleanup, failed connector validation, and partial
 * failures during scheduled advisory refresh.
 */
@ContextConfiguration(locations = {
        "classpath:ctx-model-intest-test-main.xml",
        "classpath:ctx-cases.xml"
})
@DirtiesContext(classMode = ClassMode.AFTER_CLASS)
public class TestConnectorAdvisoryLifecycle extends AbstractConfiguredModelIntegrationTest {

    private static final File TEST_DIR = new File("src/test/resources/connector-advisory");
    private static final File ARCHETYPE_CONNECTOR_ADVISORY_CASE = new File(TEST_DIR, "archetype-connector-advisory-case.xml");
    private static final File TASK_REFRESH = new File(TEST_DIR, "task-refresh.xml");

    @Autowired private ConnectorAdvisoryRefreshService advisoryRefreshService;
    @Autowired private CaseService caseService;

    private final Set<String> resourcesToDelete = new HashSet<>();
    private final Set<String> tasksToDelete = new HashSet<>();
    private final Set<String> connectorsToDelete = new HashSet<>();
    private final Set<String> nodesToDelete = new HashSet<>();
    private final Map<String, Boolean> connectorAvailabilityToRestore = new HashMap<>();

    private String connectorDummyOid;
    private String connectorDummyFakeOid;
    private List<NodeLocalConnectorType> originalLocalConnectorInventory;

    @Override
    public void initSystem(Task initTask, OperationResult initResult) throws Exception {
        super.initSystem(initTask, initResult);
        repoAddObjectFromFile(ARCHETYPE_CONNECTOR_ADVISORY_CASE, ArchetypeType.class, initResult);

        DummyResourceContoller.create(null).extendSchemaPirate();

        for (PrismObject<ConnectorType> connectorObject : repositoryService.searchObjects(ConnectorType.class, null, null, initResult)) {
            ConnectorType connector = connectorObject.asObjectable();
            if (CONNECTOR_DUMMY_TYPE.equals(connector.getConnectorType())) {
                if ("1.0.fake".equals(connector.getConnectorVersion())) {
                    connectorDummyFakeOid = connector.getOid();
                } else if (CONNECTOR_DUMMY_VERSION.equals(connector.getConnectorVersion())) {
                    connectorDummyOid = connector.getOid();
                }
            }
        }
        assertThat(connectorDummyFakeOid).as("dummy connector 1.0.fake").isNotNull();
        assertThat(connectorDummyOid).as("dummy connector 2.0").isNotNull();
    }

    @BeforeMethod
    public void prepareTestState() {
        resourcesToDelete.clear();
        tasksToDelete.clear();
        connectorsToDelete.clear();
        nodesToDelete.clear();
        connectorAvailabilityToRestore.clear();
        originalLocalConnectorInventory = null;
    }

    @AfterMethod(alwaysRun = true)
    public void cleanUpTestState() throws Exception {
        OperationResult result = createOperationResult("cleanUpConnectorAdvisoryLifecycle");

        for (String resourceOid : resourcesToDelete) {
            for (PrismObject<CaseType> caseObject : searchAdvisoryCases(resourceOid, result)) {
                deleteIfPresent(CaseType.class, caseObject.getOid(), result);
            }
        }
        for (String taskOid : tasksToDelete) {
            suspendAndDeleteTasks(taskOid);
        }
        for (String resourceOid : resourcesToDelete) {
            deleteIfPresent(ResourceType.class, resourceOid, result);
        }
        for (String nodeOid : nodesToDelete) {
            deleteIfPresent(NodeType.class, nodeOid, result);
        }
        restoreLocalConnectorInventory(result);
        restoreConnectorAvailability(result);
        for (String connectorOid : connectorsToDelete) {
            deleteIfPresent(ConnectorType.class, connectorOid, result);
        }
        result.computeStatusIfUnknown();
    }

    @Test
    public void test100FullUpgradeLifecycle() throws Exception {
        String resourceOid = addFakeResource("upgrade lifecycle");

        when("the full connector advisory refresh runs");
        runRefreshTask(false);

        then("an upgrade advisory and linked case are created");
        ResourceConnectorAdvisoryType upgrade = getSingleAdvisory(resourceOid, ConnectorAdvisoryKindType.UPGRADEAVAILABLE);
        assertThat(upgrade.getCurrent().getConnectorRef().getOid()).isEqualTo(connectorDummyFakeOid);
        assertThat(upgrade.getCurrent().getVersion()).isEqualTo("1.0.fake");
        assertThat(upgrade.getProposed().getConnectorRef().getOid()).isEqualTo(connectorDummyOid);
        assertThat(upgrade.getProposed().getVersion()).isEqualTo(CONNECTOR_DUMMY_VERSION);
        assertThat(upgrade.getSeverity()).isEqualTo(ConnectorAdvisorySeverityType.LOW);
        CaseType upgradeCase = getLinkedOpenCase(resourceOid, upgrade);

        when("the upgrade proposal is approved through CaseService");
        Task task = getTestTask();
        OperationResult approvalResult = task.getResult();
        completeCase(upgradeCase, MODEL_APPROVAL_OUTCOME_APPROVE, task, approvalResult);

        then("the proposed connector was tested and activated");
        assertSuccess(approvalResult);
        assertThat(hasSuccessfulConnectorTest(approvalResult, connectorDummyOid))
                .as("successful Test Connection for proposed connector")
                .isTrue();
        ResourceType upgraded = getResource(resourceOid, approvalResult);
        assertThat(upgraded.getConnectorRef().getOid()).isEqualTo(connectorDummyOid);
        assertThat(upgraded.getConnectorDowngrade()).singleElement().satisfies(downgrade -> {
            assertThat(downgrade.getPath().getItemPath().equivalent(ResourceType.F_CONNECTOR_REF)).isTrue();
            assertThat(downgrade.getPreviousConnectorRef().getOid()).isEqualTo(connectorDummyFakeOid);
            assertThat(downgrade.getCurrentConnectorRef().getOid()).isEqualTo(connectorDummyOid);
            assertThat(downgrade.getUpgradeTimestamp()).isNotNull();
        });
        assertCaseClosed(upgradeCase.getOid(), MODEL_APPROVAL_OUTCOME_APPROVE, approvalResult);

        and("the targeted post-decision refresh creates a downgrade advisory and case");
        ResourceConnectorAdvisoryType downgrade = getSingleAdvisory(resourceOid, ConnectorAdvisoryKindType.DOWNGRADEAVAILABLE);
        assertThat(downgrade.getSeverity()).isNull();
        assertThat(downgrade.getCurrent().getConnectorRef().getOid()).isEqualTo(connectorDummyOid);
        assertThat(downgrade.getProposed().getConnectorRef().getOid()).isEqualTo(connectorDummyFakeOid);
        String downgradeCaseOid = getLinkedOpenCase(resourceOid, downgrade).getOid();
        Long downgradeId = downgrade.getId();

        when("the resource is refreshed again");
        refreshResource(resourceOid);

        then("the advisory and case are reused");
        ResourceConnectorAdvisoryType downgradeAfter = getSingleAdvisory(resourceOid, ConnectorAdvisoryKindType.DOWNGRADEAVAILABLE);
        assertThat(downgradeAfter.getId()).isEqualTo(downgradeId);
        assertThat(downgradeAfter.getCaseRef().getOid()).isEqualTo(downgradeCaseOid);
        assertThat(getResource(resourceOid, createOperationResult()).getConnectorAdvisory()).hasSize(1);
        assertThat(searchAdvisoryCases(resourceOid, createOperationResult())).hasSize(2);
    }

    @Test
    public void test200RejectIgnoresOnlyMatchingAdvisory() throws Exception {
        String resourceOid = addFakeResource("two advisories", true);
        refreshResource(resourceOid);

        ResourceType resource = getResource(resourceOid, createOperationResult());
        assertThat(resource.getConnectorAdvisory()).hasSize(2);
        ResourceConnectorAdvisoryType mainAdvisory = advisoryForPath(resource, ResourceType.F_CONNECTOR_REF);
        ResourceConnectorAdvisoryType additionalAdvisory = resource.getConnectorAdvisory().stream()
                .filter(advisory -> advisory != mainAdvisory)
                .findFirst()
                .orElseThrow();
        CaseType mainCase = getLinkedOpenCase(resourceOid, mainAdvisory);
        String additionalCaseOid = getLinkedOpenCase(resourceOid, additionalAdvisory).getOid();

        when("the main-connector proposal is rejected");
        Task task = getTestTask();
        OperationResult result = task.getResult();
        completeCase(mainCase, MODEL_APPROVAL_OUTCOME_REJECT, task, result);

        then("only the represented advisory is ignored");
        assertSuccess(result);
        ResourceType after = getResource(resourceOid, result);
        ResourceConnectorAdvisoryType mainAfter = advisoryForPath(after, ResourceType.F_CONNECTOR_REF);
        ResourceConnectorAdvisoryType additionalAfter = after.getConnectorAdvisory().stream()
                .filter(advisory -> !advisory.getPath().getItemPath().equivalent(ResourceType.F_CONNECTOR_REF))
                .findFirst()
                .orElseThrow();
        assertThat(mainAfter.isIgnored()).isTrue();
        assertThat(additionalAfter.isIgnored()).isNotEqualTo(Boolean.TRUE);
        assertCaseClosed(mainCase.getOid(), MODEL_APPROVAL_OUTCOME_REJECT, result);
        assertThat(getCase(additionalCaseOid, result)).matches(aCase -> !CaseTypeUtil.isClosed(aCase));

        when("the resource is refreshed repeatedly");
        refreshResource(resourceOid);
        refreshResource(resourceOid);

        then("ignore state and both case identities are stable");
        ResourceType stable = getResource(resourceOid, result);
        assertThat(advisoryForPath(stable, ResourceType.F_CONNECTOR_REF).isIgnored()).isTrue();
        assertThat(searchAdvisoryCases(resourceOid, result)).hasSize(2);
        assertThat(getCase(additionalCaseOid, result)).matches(aCase -> !CaseTypeUtil.isClosed(aCase));
    }

    @Test
    public void test300NewerProposalSupersedesCase() throws Exception {
        String resourceOid = addFakeResource("superseded proposal");
        refreshResource(resourceOid);

        ResourceConnectorAdvisoryType initial = getSingleAdvisory(resourceOid, ConnectorAdvisoryKindType.UPGRADEAVAILABLE);
        String initialCaseOid = getLinkedOpenCase(resourceOid, initial).getOid();
        assertThat(initial.getProposed().getVersion()).isEqualTo(CONNECTOR_DUMMY_VERSION);

        when("a compatible 3.0 connector becomes available on the local node");
        String connectorV3Oid = addSyntheticAvailableConnector("3.0");
        refreshResource(resourceOid);

        then("the proposal and its case are superseded");
        ResourceConnectorAdvisoryType replacement = getSingleAdvisory(resourceOid, ConnectorAdvisoryKindType.UPGRADEAVAILABLE);
        assertThat(replacement.getProposed().getVersion()).isEqualTo("3.0");
        assertThat(replacement.getProposed().getConnectorRef().getOid()).isEqualTo(connectorV3Oid);
        String replacementCaseOid = getLinkedOpenCase(resourceOid, replacement).getOid();
        assertThat(replacementCaseOid).isNotEqualTo(initialCaseOid);
        assertCaseClosed(initialCaseOid, OUTCOME_SUPERSEDED, createOperationResult());

        when("the same state is refreshed again");
        Long replacementId = replacement.getId();
        refreshResource(resourceOid);

        then("no additional advisory or case is created");
        ResourceConnectorAdvisoryType stable = getSingleAdvisory(resourceOid, ConnectorAdvisoryKindType.UPGRADEAVAILABLE);
        assertThat(stable.getId()).isEqualTo(replacementId);
        assertThat(stable.getCaseRef().getOid()).isEqualTo(replacementCaseOid);
        assertThat(searchAdvisoryCases(resourceOid, createOperationResult())).hasSize(2);
    }

    @Test
    public void test400AbstractResourceRemovesAdvisoriesAndResolvesCases() throws Exception {
        String resourceOid = addFakeResource("becomes abstract");
        refreshResource(resourceOid);
        ResourceConnectorAdvisoryType advisory = getSingleAdvisory(resourceOid, ConnectorAdvisoryKindType.UPGRADEAVAILABLE);
        String caseOid = getLinkedOpenCase(resourceOid, advisory).getOid();

        when("the resource becomes abstract and is refreshed");
        OperationResult result = createOperationResult();
        repositoryService.modifyObject(
                ResourceType.class,
                resourceOid,
                prismContext.deltaFor(ResourceType.class)
                        .item(ResourceType.F_ABSTRACT).replace(true)
                        .asItemDeltas(),
                result);
        refreshResource(resourceOid);

        then("managed advisories are removed and their case is resolved");
        assertThat(getResource(resourceOid, result).getConnectorAdvisory()).isEmpty();
        assertCaseClosed(caseOid, OUTCOME_RESOLVED, result);

        when("the abstract resource is refreshed again");
        refreshResource(resourceOid);

        then("the cleanup remains stable");
        assertThat(getResource(resourceOid, result).getConnectorAdvisory()).isEmpty();
        assertThat(searchAdvisoryCases(resourceOid, result)).hasSize(1);
    }

    @Test
    public void test500StaleAdvisoryPreventsApproval() throws Exception {
        String resourceOid = addFakeResource("stale approval");
        refreshResource(resourceOid);
        ResourceConnectorAdvisoryType advisory = getSingleAdvisory(resourceOid, ConnectorAdvisoryKindType.UPGRADEAVAILABLE);
        CaseType aCase = getLinkedOpenCase(resourceOid, advisory);

        given("the represented advisory changes after the case was created");
        OperationResult result = createOperationResult();
        repositoryService.modifyObject(
                ResourceType.class,
                resourceOid,
                prismContext.deltaFor(ResourceType.class)
                        .item(ResourceType.F_CONNECTOR_ADVISORY, advisory.getId(),
                                ResourceConnectorAdvisoryType.F_PROPOSED, ConnectorAdvisoryProposalType.F_VERSION)
                        .replace("2.0-stale")
                        .asItemDeltas(),
                result);

        when("the stale case is approved");
        Task task = getTestTask();
        OperationResult approvalResult = task.getResult();

        then("approval fails without changing the resource");
        assertThatThrownBy(() -> completeCase(aCase, MODEL_APPROVAL_OUTCOME_APPROVE, task, approvalResult))
                .isInstanceOf(CommonException.class);
        ResourceType after = getResource(resourceOid, result);
        assertThat(after.getConnectorRef().getOid()).isEqualTo(connectorDummyFakeOid);
        assertThat(after.getConnectorDowngrade()).isEmpty();
        assertThat(getCase(aCase.getOid(), result)).matches(current -> !CaseTypeUtil.isClosed(current));
    }

    @Test
    public void test600PartialFailureProducesSummaryAndKeepsProcessing() throws Exception {
        String validResourceOid = addFakeResource("valid summary resource");
        String invalidResourceOid = addFakeResource("invalid summary resource");
        OperationResult setupResult = createOperationResult();
        repositoryService.modifyObject(
                ResourceType.class,
                invalidResourceOid,
                prismContext.deltaFor(ResourceType.class)
                        .item(ResourceType.F_SUPER)
                        .replace(new SuperResourceDeclarationType()
                                .resourceRef(UUID.randomUUID().toString(), ResourceType.COMPLEX_TYPE))
                        .asItemDeltas(),
                setupResult);
        assertSuccess(setupResult);

        when("the full refresh encounters the invalid resource");
        Task refreshTask = runRefreshTask(true);

        then("the valid resource was still reconciled");
        assertThat(getResource(validResourceOid, setupResult).getConnectorAdvisory())
                .anyMatch(advisory -> advisory.getKind() == ConnectorAdvisoryKindType.UPGRADEAVAILABLE);

        and("the task exposes the partial failure in its summary");
        OperationResult taskResult = refreshTask.getResult();
        assertThat(taskResult.getMessage())
                .contains("Resources evaluated: 2")
                .contains("resources with refresh errors: 1")
                .contains("resources whose advisory reconciliation reported updates: 1")
                .contains("Connector availability records updated:");
    }

    @Test
    public void test700SuccessfulDowngradeApprovalAndExecution() throws Exception {
        String resourceOid = addFakeResource("successful downgrade");
        refreshResource(resourceOid);

        ResourceConnectorAdvisoryType upgrade = getSingleAdvisory(resourceOid, ConnectorAdvisoryKindType.UPGRADEAVAILABLE);
        Task upgradeTask = getTestTask();
        OperationResult upgradeResult = upgradeTask.getResult();
        completeCase(getLinkedOpenCase(resourceOid, upgrade), MODEL_APPROVAL_OUTCOME_APPROVE, upgradeTask, upgradeResult);
        assertSuccess(upgradeResult);

        ResourceConnectorAdvisoryType downgrade = getSingleAdvisory(resourceOid, ConnectorAdvisoryKindType.DOWNGRADEAVAILABLE);
        CaseType downgradeCase = getLinkedOpenCase(resourceOid, downgrade);

        when("the downgrade proposal is approved through CaseService");
        Task downgradeTask = getTestTask();
        OperationResult downgradeResult = downgradeTask.getResult();
        completeCase(downgradeCase, MODEL_APPROVAL_OUTCOME_APPROVE, downgradeTask, downgradeResult);

        then("the previous connector was tested and restored");
        assertSuccess(downgradeResult);
        assertThat(hasSuccessfulConnectorTest(downgradeResult, connectorDummyFakeOid))
                .as("successful Test Connection for downgrade connector")
                .isTrue();
        ResourceType downgraded = getResource(resourceOid, downgradeResult);
        assertThat(downgraded.getConnectorRef().getOid()).isEqualTo(connectorDummyFakeOid);
        assertThat(downgraded.getConnectorDowngrade())
                .as("consumed downgrade metadata, without a reverse entry")
                .isEmpty();
        assertCaseClosed(downgradeCase.getOid(), MODEL_APPROVAL_OUTCOME_APPROVE, downgradeResult);
    }

    @Test
    public void test800UnavailableConnectorCreatesHighSeverityCase() throws Exception {
        String resourceOid = addFakeResource("unavailable connector");

        given("the available connector initially has an upgrade proposal");
        refreshResource(resourceOid);
        ResourceConnectorAdvisoryType initialUpgrade = getSingleAdvisory(resourceOid, ConnectorAdvisoryKindType.UPGRADEAVAILABLE);
        String initialUpgradeCaseOid = getLinkedOpenCase(resourceOid, initialUpgrade).getOid();

        when("the configured connector disappears from the local node inventory");
        removeLocalConnectors(Set.of(connectorDummyFakeOid));
        refreshResource(resourceOid);

        then("an actionable high-severity unavailable advisory and case are created");
        ResourceConnectorAdvisoryType advisory = getSingleAdvisory(resourceOid, ConnectorAdvisoryKindType.CONNECTORUNAVAILABLE);
        assertThat(advisory.getSeverity()).isEqualTo(ConnectorAdvisorySeverityType.HIGH);
        assertThat(advisory.getCurrent().getConnectorRef().getOid()).isEqualTo(connectorDummyFakeOid);
        assertThat(advisory.getProposed().getConnectorRef().getOid()).isEqualTo(connectorDummyOid);
        CaseType unavailableCase = getLinkedOpenCase(resourceOid, advisory);
        assertThat(unavailableCase.getConnectorAdvisoryContext().getAdvisory().getKind())
                .isEqualTo(ConnectorAdvisoryKindType.CONNECTORUNAVAILABLE);
        assertCaseClosed(initialUpgradeCaseOid, OUTCOME_RESOLVED, createOperationResult());

        when("the configured connector becomes available again");
        OperationResult restoreResult = createOperationResult();
        restoreLocalConnectorInventory(restoreResult);
        assertSuccess(restoreResult);
        refreshResource(resourceOid);

        then("the unavailable advisory resolves and the upgrade advisory returns");
        ResourceConnectorAdvisoryType restoredUpgrade = getSingleAdvisory(resourceOid, ConnectorAdvisoryKindType.UPGRADEAVAILABLE);
        assertThat(restoredUpgrade.getSeverity()).isEqualTo(ConnectorAdvisorySeverityType.LOW);
        assertThat(restoredUpgrade.getProposed().getConnectorRef().getOid()).isEqualTo(connectorDummyOid);
        getLinkedOpenCase(resourceOid, restoredUpgrade);
        assertCaseClosed(unavailableCase.getOid(), OUTCOME_RESOLVED, createOperationResult());
    }

    @Test
    public void test850PartialAvailabilitySeverityAndCandidateRequirements() throws Exception {
        String resourceOid = addFakeResource("partial connector availability");

        given("the current connector is on all nodes but the newer connector is only local");
        String secondNodeOid = addAliveNodeWithConnectors(Set.of(connectorDummyFakeOid));
        refreshResource(resourceOid);

        then("the partially available upgrade candidate is not proposed");
        assertThat(getResource(resourceOid, createOperationResult()).getConnectorAdvisory()).isEmpty();

        when("the current connector becomes partial without a fully available replacement");
        replaceNodeConnectorInventory(secondNodeOid, Set.of());
        refreshResource(resourceOid);

        then("an informational high-severity partial-availability advisory is created");
        ResourceConnectorAdvisoryType informational = getSingleAdvisory(resourceOid, ConnectorAdvisoryKindType.CONNECTORPARTIALLYAVAILABLE);
        assertThat(informational.getSeverity()).isEqualTo(ConnectorAdvisorySeverityType.HIGH);
        assertThat(informational.getProposed()).isNull();
        CaseType informationalCase = getLinkedOpenCase(resourceOid, informational);

        when("the newer connector becomes available everywhere");
        replaceNodeConnectorInventory(secondNodeOid, Set.of(connectorDummyOid));
        refreshResource(resourceOid);

        then("the partial advisory becomes actionable with a replacement proposal");
        ResourceConnectorAdvisoryType advisory = getSingleAdvisory(resourceOid, ConnectorAdvisoryKindType.CONNECTORPARTIALLYAVAILABLE);
        assertThat(advisory.getSeverity()).isEqualTo(ConnectorAdvisorySeverityType.HIGH);
        assertThat(advisory.getCurrent().getConnectorRef().getOid()).isEqualTo(connectorDummyFakeOid);
        assertThat(advisory.getProposed().getConnectorRef().getOid()).isEqualTo(connectorDummyOid);
        CaseType partialCase = getLinkedOpenCase(resourceOid, advisory);
        assertThat(partialCase.getConnectorAdvisoryContext().getAdvisory().getKind())
                .isEqualTo(ConnectorAdvisoryKindType.CONNECTORPARTIALLYAVAILABLE);
        assertCaseClosed(informationalCase.getOid(), OUTCOME_SUPERSEDED, createOperationResult());

        when("both connectors become available on both nodes");
        replaceNodeConnectorInventory(secondNodeOid, Set.of(connectorDummyFakeOid, connectorDummyOid));
        refreshResource(resourceOid);

        then("the partial advisory resolves and the ordinary upgrade advisory is created");
        ResourceConnectorAdvisoryType upgrade = getSingleAdvisory(resourceOid, ConnectorAdvisoryKindType.UPGRADEAVAILABLE);
        assertThat(upgrade.getSeverity()).isEqualTo(ConnectorAdvisorySeverityType.LOW);
        assertThat(upgrade.getProposed().getConnectorRef().getOid()).isEqualTo(connectorDummyOid);
        getLinkedOpenCase(resourceOid, upgrade);
        assertCaseClosed(partialCase.getOid(), OUTCOME_RESOLVED, createOperationResult());
    }

    @Test
    public void test900InformationalAdvisoryCanBeAcknowledged() throws Exception {
        String resourceOid = addFakeResource("acknowledged unavailable connector");

        given("neither the configured connector nor a compatible replacement is available");
        removeLocalConnectors(Set.of(connectorDummyFakeOid, connectorDummyOid));
        refreshResource(resourceOid);
        ResourceConnectorAdvisoryType advisory = getSingleAdvisory(resourceOid, ConnectorAdvisoryKindType.CONNECTORUNAVAILABLE);
        assertThat(advisory.getProposed()).isNull();
        assertThat(advisory.getSeverity()).isEqualTo(ConnectorAdvisorySeverityType.HIGH);
        CaseType advisoryCase = getLinkedOpenCase(resourceOid, advisory);

        when("the informational advisory is acknowledged");
        Task task = getTestTask();
        OperationResult result = task.getResult();
        completeCase(advisoryCase, OUTCOME_ACKNOWLEDGE, task, result);

        then("the case closes without changing or ignoring the advisory");
        assertSuccess(result);
        assertCaseClosed(advisoryCase.getOid(), OUTCOME_ACKNOWLEDGE, result);
        ResourceType acknowledged = getResource(resourceOid, result);
        assertThat(acknowledged.getConnectorRef().getOid()).isEqualTo(connectorDummyFakeOid);
        assertThat(getSingleAdvisory(resourceOid, ConnectorAdvisoryKindType.CONNECTORUNAVAILABLE).isIgnored())
                .isNotEqualTo(Boolean.TRUE);

        when("the same unavailable state is refreshed repeatedly");
        refreshResource(resourceOid);
        refreshResource(resourceOid);

        then("the acknowledged case is reused instead of recreated");
        ResourceConnectorAdvisoryType stable = getSingleAdvisory(resourceOid, ConnectorAdvisoryKindType.CONNECTORUNAVAILABLE);
        assertThat(stable.getCaseRef().getOid()).isEqualTo(advisoryCase.getOid());
        assertThat(searchAdvisoryCases(resourceOid, createOperationResult())).hasSize(1);
    }

    @Test
    public void test1000FailedTestConnectionPreventsReplacement() throws Exception {
        String resourceOid = addFakeResource("failed proposed connector test");
        String brokenConnectorOid = addSyntheticAvailableConnector("3.0-broken", true);
        refreshResource(resourceOid);
        ResourceConnectorAdvisoryType advisory = getSingleAdvisory(resourceOid, ConnectorAdvisoryKindType.UPGRADEAVAILABLE);
        assertThat(advisory.getProposed().getConnectorRef().getOid()).isEqualTo(brokenConnectorOid);
        CaseType advisoryCase = getLinkedOpenCase(resourceOid, advisory);

        when("the proposal whose connector cannot be loaded is approved");
        Task task = getTestTask();
        OperationResult result = task.getResult();

        then("pre-change Test Connection fails without persisting replacement state");
        assertThatThrownBy(() -> completeCase(advisoryCase, MODEL_APPROVAL_OUTCOME_APPROVE, task, result))
                .isInstanceOf(CommonException.class);
        OperationResult verificationResult = createOperationResult();
        ResourceType unchanged = getResource(resourceOid, verificationResult);
        assertThat(unchanged.getConnectorRef().getOid()).isEqualTo(connectorDummyFakeOid);
        assertThat(unchanged.getConnectorDowngrade()).isEmpty();
        assertThat(getCase(advisoryCase.getOid(), verificationResult))
                .matches(current -> !CaseTypeUtil.isClosed(current));
    }

    @Test
    public void test1100DeletedResourceClosesAdvisoryCase() throws Exception {
        String resourceOid = addFakeResource("deleted advisory resource");
        refreshResource(resourceOid);
        ResourceConnectorAdvisoryType advisory = getSingleAdvisory(resourceOid, ConnectorAdvisoryKindType.UPGRADEAVAILABLE);
        String caseOid = getLinkedOpenCase(resourceOid, advisory).getOid();

        when("the resource is deleted and the full refresh reconciles orphaned cases");
        OperationResult result = createOperationResult();
        repositoryService.deleteObject(ResourceType.class, resourceOid, result);
        assertSuccess(result);
        runRefreshTask(false);

        then("the orphaned advisory case is resolved");
        assertCaseClosed(caseOid, OUTCOME_RESOLVED, createOperationResult());
    }

    private String addFakeResource(String name) throws Exception {
        return addFakeResource(name, false);
    }

    private String addFakeResource(String name, boolean withAdditionalConnector) throws Exception {
        String oid = UUID.randomUUID().toString();
        PrismObject<ResourceType> resourceObject = prismContext.parseObject(new File(RESOURCE_DUMMY_FAKE_FILENAME));
        resourceObject.setOid(oid);
        ResourceType resource = resourceObject.asObjectable();
        resource.setName(new PolyStringType(name));
        resource.setConnectorRef(new ObjectReferenceType()
                .oid(connectorDummyFakeOid)
                .type(ConnectorType.COMPLEX_TYPE));
        if (withAdditionalConnector) {
            resource.getAdditionalConnector().add(
                    new ConnectorInstanceSpecificationType()
                            .name("secondary")
                            .connectorRef(connectorDummyFakeOid, ConnectorType.COMPLEX_TYPE));
        }
        OperationResult result = createOperationResult();
        repositoryService.addObject(resourceObject, null, result);
        resourcesToDelete.add(oid);
        assertSuccess(result);
        return oid;
    }

    private void refreshResource(String resourceOid) throws CommonException {
        Task task = getTestTask();
        OperationResult result = task.getResult();
        advisoryRefreshService.refreshResource(resourceOid, task, result);
        assertSuccess(result);
    }

    private Task runRefreshTask(boolean errorOk) throws Exception {
        String taskOid = UUID.randomUUID().toString();
        PrismObject<TaskType> taskObject = prismContext.parseObject(TASK_REFRESH);
        taskObject.setOid(taskOid);
        taskObject.asObjectable().setName(new PolyStringType("Connector advisory refresh " + taskOid));
        OperationResult result = createOperationResult();
        rememberConnectorAvailability(result);
        taskManager.addTask(taskObject, result);
        tasksToDelete.add(taskOid);
        assertSuccess(result);
        return waitForTaskFinish(taskOid, 0, DEFAULT_TASK_WAIT_TIMEOUT, errorOk);
    }

    private void rememberConnectorAvailability(OperationResult result) throws CommonException {
        for (PrismObject<ConnectorType> connectorObject : repositoryService.searchObjects(ConnectorType.class, null, null, result)) {
            if (!connectorAvailabilityToRestore.containsKey(connectorObject.getOid())) {
                connectorAvailabilityToRestore.put(
                        connectorObject.getOid(), connectorObject.asObjectable().isAvailable());
            }
        }
    }

    private ResourceType getResource(String oid, OperationResult result) throws CommonException {
        return repositoryService.getObject(ResourceType.class, oid, null, result).asObjectable();
    }

    private ResourceConnectorAdvisoryType getSingleAdvisory(String resourceOid, ConnectorAdvisoryKindType kind) throws CommonException {
        List<ResourceConnectorAdvisoryType> matching = getResource(resourceOid, createOperationResult())
                .getConnectorAdvisory().stream()
                .filter(advisory -> advisory.getKind() == kind)
                .toList();
        assertThat(matching).as("%s advisories on %s", kind, resourceOid).hasSize(1);
        return matching.get(0);
    }

    private ResourceConnectorAdvisoryType advisoryForPath(ResourceType resource, ItemPath path) {
        return resource.getConnectorAdvisory().stream()
                .filter(advisory -> advisory.getPath() != null && advisory.getPath().getItemPath().equivalent(path))
                .findFirst()
                .orElseThrow();
    }

    private List<PrismObject<CaseType>> searchAdvisoryCases(String resourceOid, OperationResult result) throws CommonException {
        return repositoryService.searchObjects(
                CaseType.class,
                prismContext.queryFor(CaseType.class)
                        .item(CaseType.F_OBJECT_REF).ref(resourceOid)
                        .and().item(CaseType.F_ARCHETYPE_REF)
                        .ref(SystemObjectsType.ARCHETYPE_CONNECTOR_ADVISORY_CASE.value())
                        .build(),
                null,
                result);
    }

    private CaseType getLinkedOpenCase(String resourceOid, ResourceConnectorAdvisoryType advisory) throws CommonException {
        assertThat(advisory.getCaseRef()).isNotNull();
        CaseType aCase = getCase(advisory.getCaseRef().getOid(), createOperationResult());
        assertThat(aCase.getObjectRef().getOid()).isEqualTo(resourceOid);
        assertThat(CaseTypeUtil.isClosed(aCase)).isFalse();
        assertThat(aCase.getConnectorAdvisoryContext()).isNotNull();
        return aCase;
    }

    private CaseType getCase(String oid, OperationResult result) throws CommonException {
        return repositoryService.getObject(CaseType.class, oid, null, result).asObjectable();
    }

    private void completeCase(CaseType aCase, String outcome, Task task, OperationResult result) throws CommonException {
        CaseWorkItemType workItem = aCase.getWorkItem().stream()
                .filter(item -> item.getCloseTimestamp() == null)
                .findFirst()
                .orElseThrow();
        caseService.completeWorkItem(
                WorkItemId.of(workItem),
                new AbstractWorkItemOutputType().outcome(outcome),
                task,
                result);
    }

    private void assertCaseClosed(String caseOid, String outcome, OperationResult result) throws CommonException {
        CaseType aCase = getCase(caseOid, result);
        assertThat(CaseTypeUtil.isClosed(aCase)).isTrue();
        assertThat(aCase.getOutcome()).isEqualTo(outcome);
    }

    private boolean hasSuccessfulConnectorTest(OperationResult result, String connectorOid) {
        if (TestResourceOpNames.CONNECTOR_TEST.getOperation().equals(result.getOperation())
                && connectorOid.equals(result.getParamSingle(OperationResult.PARAM_OID))
                && result.isSuccess()) {
            return result.getSubresults().stream()
                    .anyMatch(subresult ->
                            TestResourceOpNames.CONNECTOR_CONNECTION.getOperation().equals(subresult.getOperation())
                                    && subresult.isSuccess());
        }
        return result.getSubresults().stream()
                .anyMatch(subresult -> hasSuccessfulConnectorTest(subresult, connectorOid));
    }

    private String addSyntheticAvailableConnector(String version) throws Exception {
        return addSyntheticAvailableConnector(version, false);
    }

    private String addSyntheticAvailableConnector(String version, boolean unusable) throws Exception {
        OperationResult result = createOperationResult();
        PrismObject<ConnectorType> connector = repositoryService
                .getObject(ConnectorType.class, connectorDummyOid, null, result)
                .clone();
        String oid = UUID.randomUUID().toString();
        connector.setOid(oid);
        connector.setVersion(null);
        connector.asObjectable().setName(new PolyStringType("Dummy Connector " + version));
        connector.asObjectable().setConnectorVersion(version);
        if (unusable) {
            connector.asObjectable().setConnectorBundle("nonexistent.connector.bundle");
        }
        repositoryService.addObject(connector, null, result);
        connectorsToDelete.add(oid);

        NodeType node = rememberLocalConnectorInventory(result);
        List<NodeLocalConnectorType> inventory = new ArrayList<>(node.getLocalConnector().stream()
                .map(NodeLocalConnectorType::clone)
                .toList());
        inventory.add(new NodeLocalConnectorType()
                .connectorRef(oid, ConnectorType.COMPLEX_TYPE)
                .timestamp(clock.currentTimeXMLGregorianCalendar()));
        replaceLocalConnectorInventory(inventory, result);
        assertSuccess(result);
        return oid;
    }

    private void removeLocalConnectors(Set<String> connectorOids) throws Exception {
        OperationResult result = createOperationResult();
        NodeType node = rememberLocalConnectorInventory(result);
        List<NodeLocalConnectorType> inventory = node.getLocalConnector().stream()
                .filter(entry -> entry.getConnectorRef() == null
                        || !connectorOids.contains(entry.getConnectorRef().getOid()))
                .map(NodeLocalConnectorType::clone)
                .toList();
        replaceLocalConnectorInventory(inventory, result);
        assertSuccess(result);
    }

    private String addAliveNodeWithConnectors(Set<String> connectorOids) throws Exception {
        String oid = UUID.randomUUID().toString();
        NodeType node = new NodeType()
                .name("Connector advisory node " + oid)
                .nodeIdentifier(oid)
                .operationalState(NodeOperationalStateType.UP)
                .lastCheckInTime(XmlTypeConverter.createXMLGregorianCalendar());
        node.setOid(oid);
        connectorOids.stream()
                .sorted()
                .map(connectorOid -> new NodeLocalConnectorType()
                        .connectorRef(connectorOid, ConnectorType.COMPLEX_TYPE)
                        .timestamp(clock.currentTimeXMLGregorianCalendar()))
                .forEach(node.getLocalConnector()::add);

        OperationResult result = createOperationResult();
        repositoryService.addObject(node.asPrismObject(), null, result);
        nodesToDelete.add(oid);
        assertSuccess(result);
        return oid;
    }

    private void replaceNodeConnectorInventory(String nodeOid, Set<String> connectorOids) throws Exception {
        List<NodeLocalConnectorType> inventory = connectorOids.stream()
                .sorted()
                .map(connectorOid -> new NodeLocalConnectorType()
                        .connectorRef(connectorOid, ConnectorType.COMPLEX_TYPE)
                        .timestamp(clock.currentTimeXMLGregorianCalendar()))
                .toList();
        OperationResult result = createOperationResult();
        repositoryService.modifyObject(
                NodeType.class,
                nodeOid,
                prismContext.deltaFor(NodeType.class)
                        .item(NodeType.F_LOCAL_CONNECTOR)
                        .replaceRealValues(inventory)
                        .asItemDeltas(),
                result);
        assertSuccess(result);
    }

    private NodeType rememberLocalConnectorInventory(OperationResult result) throws Exception {
        NodeType node = repositoryService
                .getObject(NodeType.class, taskManager.getLocalNodeOid(), null, result)
                .asObjectable();
        if (originalLocalConnectorInventory == null) {
            originalLocalConnectorInventory = node.getLocalConnector().stream()
                    .map(NodeLocalConnectorType::clone)
                    .toList();
        }
        return node;
    }

    private void replaceLocalConnectorInventory(List<NodeLocalConnectorType> inventory, OperationResult result) throws Exception {
        repositoryService.modifyObject(
                NodeType.class,
                taskManager.getLocalNodeOid(),
                prismContext.deltaFor(NodeType.class)
                        .item(NodeType.F_LOCAL_CONNECTOR)
                        .replaceRealValues(inventory)
                        .asItemDeltas(),
                result);
    }

    private void restoreLocalConnectorInventory(OperationResult result) throws Exception {
        if (originalLocalConnectorInventory == null) {
            return;
        }
        repositoryService.modifyObject(
                NodeType.class,
                taskManager.getLocalNodeOid(),
                prismContext.deltaFor(NodeType.class)
                        .item(NodeType.F_LOCAL_CONNECTOR)
                        .replaceRealValues(
                                originalLocalConnectorInventory.stream()
                                        .map(NodeLocalConnectorType::clone)
                                        .toList())
                        .asItemDeltas(),
                result);
        originalLocalConnectorInventory = null;
    }

    private void restoreConnectorAvailability(OperationResult result) throws Exception {
        for (Map.Entry<String, Boolean> entry : connectorAvailabilityToRestore.entrySet()) {
            var deltaBuilder = prismContext.deltaFor(ConnectorType.class)
                    .item(ConnectorType.F_AVAILABLE);
            repositoryService.modifyObject(
                    ConnectorType.class,
                    entry.getKey(),
                    entry.getValue() != null
                            ? deltaBuilder.replace(entry.getValue()).asItemDeltas()
                            : deltaBuilder.replace().asItemDeltas(),
                    result);
        }
        connectorAvailabilityToRestore.clear();
    }

    private <T extends ObjectType> void deleteIfPresent(Class<T> type, String oid, OperationResult result) throws Exception {
        try {
            repositoryService.deleteObject(type, oid, result);
        } catch (ObjectNotFoundException e) {
            result.muteLastSubresultError();
        }
    }
}
