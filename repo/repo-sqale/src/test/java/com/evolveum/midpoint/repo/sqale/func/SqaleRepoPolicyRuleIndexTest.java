/*
 *
 *  Copyright (C) 2010- 2026 Evolveum and contributors
 *
 *   Licensed under the EUPL-1.2 or later.
 *
 */

package com.evolveum.midpoint.repo.sqale.func;

import com.evolveum.midpoint.prism.PrismContext;
import com.evolveum.midpoint.prism.query.ObjectFilter;
import com.evolveum.midpoint.prism.query.ObjectQuery;
import com.evolveum.midpoint.repo.api.RepoModifyOptions;
import com.evolveum.midpoint.repo.sqale.SqaleRepoBaseTest;
import com.evolveum.midpoint.repo.sqale.qmodel.assignment.MAssignment;
import com.evolveum.midpoint.repo.sqale.qmodel.assignment.QAssignment;
import com.evolveum.midpoint.repo.sqale.qmodel.assignment.QAssignmentMapping;
import com.evolveum.midpoint.repo.sqale.qmodel.common.MContainerType;
import com.evolveum.midpoint.repo.sqale.qmodel.object.MObjectType;
import com.evolveum.midpoint.repo.sqale.qmodel.policy.*;
import com.evolveum.midpoint.repo.sqale.qmodel.ref.QObjectReference;
import com.evolveum.midpoint.repo.sqale.qmodel.ref.QObjectReferenceMapping;
import com.evolveum.midpoint.repo.sqale.qmodel.task.MTask;
import com.evolveum.midpoint.repo.sqlbase.JdbcSession;
import com.evolveum.midpoint.schema.policy.IndexedRef;
import com.evolveum.midpoint.schema.result.OperationResult;

import com.evolveum.midpoint.util.exception.SchemaException;
import com.evolveum.midpoint.util.exception.SystemException;
import com.evolveum.midpoint.xml.ns._public.common.common_3.*;

import org.testng.annotations.BeforeClass;
import org.testng.annotations.Test;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class SqaleRepoPolicyRuleIndexTest extends SqaleRepoBaseTest {

    private static final long ROLE1_INDUCEMENT_WITH_RULE_ID = 10L;
    private static final long ROLE1_INDUCEMENT_WITHOUT_RULE_ID = 11L;

    private static final String ROLE_X_OID = "aaaaaaaa-1111-0000-0000-000000000001";
    private static final String ROLE_Y_OID = "aaaaaaaa-1111-0000-0000-000000000002";
    private static final String TARGET_MARK_OID = "aaaaaaaa-1111-0000-0000-000000000004";
    private static final String ARCHETYPE_OID = "7b1c9e4a-3f2d-4a8b-9c61-5e0d2f8a1b34";

    private String role1Oid; // inducement: exclusion of X (in "and") + enforcement, markRef; inducement without rule
    private String role2Oid;
    private String role3Oid;
    private String policy1Oid;
    private String mark1Oid;
    private String task1Oid; // activity policies, also nested and tailored; policyRef to policy1 and role X
    private String task2Oid;
    private String task3Oid;

    @BeforeClass
    public void initObjects() throws Exception {
        OperationResult result = createOperationResult();

        role1Oid = repositoryService.addObject(
                new RoleType()
                        .name("role-1")
                        .inducement(new AssignmentType()
                                .id(ROLE1_INDUCEMENT_WITH_RULE_ID)
                                .policyRule(new PolicyRuleType()
                                        .policyConstraints(new PolicyConstraintsType()
                                                .and(new PolicyConstraintsType()
                                                        .exclusion(new ExclusionPolicyConstraintType()
                                                                .targetRef(ROLE_X_OID, RoleType.COMPLEX_TYPE))))
                                        .markRef(TARGET_MARK_OID, MarkType.COMPLEX_TYPE)
                                        .policyActions(new PolicyActionsType()
                                                .enforcement(new EnforcementPolicyActionType()))))
                        .inducement(new AssignmentType()
                                .id(ROLE1_INDUCEMENT_WITHOUT_RULE_ID)
                                .targetRef(ROLE_Y_OID, RoleType.COMPLEX_TYPE))
                        .asPrismObject(),
                null, result);

        // rule without actions in an inducement + rule with requirement in an assignment
        role2Oid = repositoryService.addObject(
                new RoleType()
                        .name("role-2")
                        .inducement(new AssignmentType()
                                .policyRule(new PolicyRuleType()
                                        .policyConstraints(new PolicyConstraintsType()
                                                .modification(new ModificationPolicyConstraintType()))))
                        .assignment(new AssignmentType()
                                .policyRule(new PolicyRuleType()
                                        .policyConstraints(new PolicyConstraintsType()
                                                .requirement(new ExclusionPolicyConstraintType()
                                                        .targetRef(ROLE_X_OID, RoleType.COMPLEX_TYPE)))
                                        .policyActions(new PolicyActionsType()
                                                .notification(new NotificationPolicyActionType()))))
                        .asPrismObject(),
                null, result);

// no policy rules at all
        role3Oid = repositoryService.addObject(
                new RoleType()
                        .name("role-3")
                        .inducement(new AssignmentType()
                                .targetRef(ROLE_X_OID, RoleType.COMPLEX_TYPE))
                        .asPrismObject(),
                null, result);

// policy: two exclusions in one rule (role target and archetype target), two actions
        policy1Oid = repositoryService.addObject(
                new PolicyType()
                        .name("policy-1")
                        .inducement(new AssignmentType()
                                .policyRule(new PolicyRuleType()
                                        .policyConstraints(new PolicyConstraintsType()
                                                .exclusion(new ExclusionPolicyConstraintType()
                                                        .targetRef(ROLE_Y_OID, RoleType.COMPLEX_TYPE))
                                                .exclusion(new ExclusionPolicyConstraintType()
                                                        .targetArchetypeRef(ARCHETYPE_OID, ArchetypeType.COMPLEX_TYPE)))
                                        .policyActions(new PolicyActionsType()
                                                .enforcement(new EnforcementPolicyActionType())
                                                .notification(new NotificationPolicyActionType()))))
                        .asPrismObject(),
                null, result);

        mark1Oid = repositoryService.addObject(
                new MarkType()
                        .name("mark-1")
                        .policyRule(new GlobalPolicyRuleType()
                                .id(1L)
                                .markRef(TARGET_MARK_OID, MarkType.COMPLEX_TYPE)
                                .policyConstraints(new PolicyConstraintsType()
                                        .exclusion(new ExclusionPolicyConstraintType()
                                                .targetRef(ROLE_X_OID, RoleType.COMPLEX_TYPE)))
                                .policyActions(new PolicyActionsType()
                                        .enforcement(new EnforcementPolicyActionType())))
                        .policyRule(new GlobalPolicyRuleType()
                                .id(2L)
                                .policyConstraints(new PolicyConstraintsType()
                                        .modification(new ModificationPolicyConstraintType())))
                        .asPrismObject(),
                null, result);

        task1Oid = repositoryService.addObject(
                new TaskType()
                        .name("task-1")
                        .activity(new ActivityDefinitionType()
                                .policies(new ActivityPoliciesType()
                                        .policy(new PolicyRuleType()
                                                .id(100L)
                                                .policyConstraints(new PolicyConstraintsType()
                                                        .alwaysTrue(new AlwaysTruePolicyConstraintType()))
                                                .policyActions(new PolicyActionsType()
                                                        .suspendTask(new SuspendTaskPolicyActionType())))
                                        .policyRef(policy1Oid, PolicyType.COMPLEX_TYPE))
                                .composition(new ActivityCompositionType()
                                        .activity(new ActivityDefinitionType()
                                                .id(10L)
                                                .identifier("nested")
                                                .policies(new ActivityPoliciesType()
                                                        .policy(new PolicyRuleType()
                                                                .id(101L)
                                                                .policyConstraints(new PolicyConstraintsType()
                                                                        .exclusion(new ExclusionPolicyConstraintType()
                                                                                .targetRef(ROLE_X_OID, RoleType.COMPLEX_TYPE))))
                                                        .policyRef(policy1Oid, PolicyType.COMPLEX_TYPE)   // duplicate
                                                        .policyRef(ROLE_X_OID, RoleType.COMPLEX_TYPE))))
                                .tailoring(new ActivitiesTailoringType()
                                        .change(new ActivityTailoringType()
                                                .reference("resourceObjects")
                                                .policies(new ActivityPoliciesDefinitionTailoringType()
                                                        .policy(new PolicyRuleType()
                                                                .id(102L)
                                                                .policyConstraints(new PolicyConstraintsType()
                                                                        .modification(new ModificationPolicyConstraintType())))))
                                        .change(new ActivityTailoringType()
                                                .reference("remainingShadows")
                                                .executionMode(ExecutionModeType.PREVIEW))))   // change without policies
                        .asPrismObject(),
                null, result);

        // task without activity at all (legacy style)
        task2Oid = repositoryService.addObject(
                new TaskType()
                        .name("task-2")
                        .handlerUri("http://example.com/handler")
                        .asPrismObject(),
                null, result);

// task with activity but without any policies
        task3Oid = repositoryService.addObject(
                new TaskType()
                        .name("task-3")
                        .activity(new ActivityDefinitionType()
                                .composition(new ActivityCompositionType()
                                        .activity(new ActivityDefinitionType()
                                                .id(10L)
                                                .identifier("first"))))
                        .asPrismObject(),
                null, result);

    }

    @Test
    public void test100InducementRuleIsIndexedOnAssignmentRow() {

        QAssignment<?> a = QAssignmentMapping.getInducementMapping().defaultAlias();

        MAssignment withRule = selectOne(a,
                a.ownerOid.eq(UUID.fromString(role1Oid)), a.cid.eq(ROLE1_INDUCEMENT_WITH_RULE_ID));
        // "and" is not listed, only the constraint nested in it
        assertThat(withRule.policyRuleConstraints)
                .containsExactly(cachedUriId(PolicyConstraintsType.F_AND),cachedUriId(PolicyConstraintsType.F_EXCLUSION));
        assertThat(withRule.policyRuleActions)
                .containsExactly(cachedUriId(PolicyActionsType.F_ENFORCEMENT));

        MAssignment withoutRule = selectOne(a,
                a.ownerOid.eq(UUID.fromString(role1Oid)), a.cid.eq(ROLE1_INDUCEMENT_WITHOUT_RULE_ID));
        assertThat(withoutRule.policyRuleConstraints).isNull();
        assertThat(withoutRule.policyRuleActions).isNull();
    }

    @Test
    public void test110RuleWithoutActionsHasEmptyActions() {
        QAssignment<?> a = QAssignmentMapping.getInducementMapping().defaultAlias();
        MAssignment row = selectOne(a,
                a.ownerOid.eq(UUID.fromString(role2Oid)),
                a.containerType.eq(MContainerType.INDUCEMENT));

        assertThat(row.policyRuleConstraints)
                .containsExactly(cachedUriId(PolicyConstraintsType.F_MODIFICATION));
        assertThat(row.policyRuleActions).isNotNull().isEmpty();   // empty, not null: there is a rule
    }

    @Test
    public void test115RuleInAssignmentIsIndexed() {
        QAssignment<?> a = QAssignmentMapping.getAssignmentMapping().defaultAlias();
        MAssignment row = selectOne(a,
                a.ownerOid.eq(UUID.fromString(role2Oid)),
                a.containerType.eq(MContainerType.ASSIGNMENT));

        assertThat(row.policyRuleConstraints)
                .containsExactly(cachedUriId(PolicyConstraintsType.F_REQUIREMENT));
        assertThat(row.policyRuleActions)
                .containsExactly(cachedUriId(PolicyActionsType.F_NOTIFICATION));
        assertThat(ruleRefs(role2Oid, row.cid))
                .singleElement()
                .matches(r -> r.policyReferenceType == MPolicyReferenceType.REQUIREMENT_TARGET
                        && r.targetOid.equals(UUID.fromString(ROLE_X_OID)));
    }

    @Test
    public void test125RoleAndArchetypeTargetsInOneRule() {
        QAssignment<?> a = QAssignmentMapping.getInducementMapping().defaultAlias();
        MAssignment row = selectOne(a, a.ownerOid.eq(UUID.fromString(policy1Oid)));

        // two exclusions, but the constraint type is listed once
        assertThat(row.policyRuleConstraints)
                .containsExactly(cachedUriId(PolicyConstraintsType.F_EXCLUSION));
        assertThat(row.policyRuleActions).containsExactlyInAnyOrder(
                cachedUriId(PolicyActionsType.F_ENFORCEMENT), cachedUriId(PolicyActionsType.F_NOTIFICATION));
        assertThat(ruleRefs(policy1Oid, row.cid))
                .extracting(r -> r.policyReferenceType)
                .containsExactlyInAnyOrder(
                        MPolicyReferenceType.EXCLUSION_TARGET,
                        MPolicyReferenceType.EXCLUSION_TARGET_ARCHETYPE);
    }

    @Test
    public void test130ObjectWithoutRulesHasNoIndex() {
        QAssignment<?> a = QAssignmentMapping.getInducementMapping().defaultAlias();
        MAssignment row = selectOne(a, a.ownerOid.eq(UUID.fromString(role3Oid)));

        assertThat(row.policyRuleConstraints).isNull();
        assertThat(row.policyRuleActions).isNull();
        QAssignmentPolicyRuleReference r = QAssignmentPolicyRuleReferenceMapping.get().defaultAlias();
        assertThat(count(r, r.ownerOid.eq(UUID.fromString(role3Oid)))).isZero();
    }

    private List<MAssignmentPolicyRuleReference> ruleRefs(String ownerOid, long cid) {
        QAssignmentPolicyRuleReference r = QAssignmentPolicyRuleReferenceMapping.get().defaultAlias();
        return select(r,
                r.ownerOid.eq(UUID.fromString(ownerOid)),
                r.assignmentCid.eq(cid));
    }

    // Into SqaleRepoPolicyRuleIndexTest (block 3 range).
    // Composite constraints (and, or, not, transition), ref and collectionStats are indexed by name,
    // together with the constraints nested in them.
    @Test
    public void test135CompositeRefAndCollectionStatsConstraintsAreIndexed() throws Exception {
        OperationResult result = createOperationResult();

        given("a role whose inducement rule uses composite constraints, ref and nested collectionStats");
        repositoryService.addObject(
                new RoleType()
                        .name("role-135")
                        .inducement(new AssignmentType()
                                .policyRule(new PolicyRuleType()
                                        .policyConstraints(new PolicyConstraintsType()
                                                .and(new PolicyConstraintsType()
                                                        .exclusion(new ExclusionPolicyConstraintType()))
                                                .not(new PolicyConstraintsType()
                                                        .modification(new ModificationPolicyConstraintType()))
                                                .transition(new TransitionPolicyConstraintType()
                                                        .constraints(new PolicyConstraintsType()
                                                                .objectState(new StatePolicyConstraintType())))
                                                .or(new PolicyConstraintsType()
                                                        .collectionStats(new CollectionStatsPolicyConstraintType()))
                                                .ref(new PolicyConstraintReferenceType().name("named-constraint")))))
                        .asPrismObject(),
                null, result);

        expect("the composite names, ref and collectionStats are searchable, as are the nested constraints");
        for (String constraint : List.of(
                "and", "or", "not", "transition", "ref", "collectionStats",
                "exclusion", "modification", "objectState")) {
            assertThat(searchNames(RoleType.class,
                    "name = \"role-135\" and indexedPolicyRules/policyRule/constraint = \"" + constraint + "\""))
                    .as("constraint " + constraint)
                    .containsExactly("role-135");
        }
        assertThatOperationResult(result).isSuccess();
    }

    @Test
    public void test200MarkRulesAreStoredInPolicyRuleTable() {
        QPolicyRule<?> p = QPolicyRuleMapping.get().defaultAlias();
        assertThat(count(p, p.ownerOid.eq(UUID.fromString(mark1Oid)))).isEqualTo(2);

        MPolicyRule rule1 = policyRuleRow(mark1Oid, 1);
        assertThat(rule1.ownerType).isEqualTo(MObjectType.MARK);
        assertThat(rule1.policyRuleConstraints)
                .containsExactly(cachedUriId(PolicyConstraintsType.F_EXCLUSION));
        assertThat(rule1.policyRuleActions)
                .containsExactly(cachedUriId(PolicyActionsType.F_ENFORCEMENT));

        MPolicyRule rule2 = policyRuleRow(mark1Oid, 2);
        assertThat(rule2.policyRuleConstraints)
                .containsExactly(cachedUriId(PolicyConstraintsType.F_MODIFICATION));
        assertThat(rule2.policyRuleActions).isNotNull().isEmpty();
    }

    @Test
    public void test210MarkRuleReferencesAreStored() {
        assertThat(policyRuleRefs(mark1Oid, 1))
                .extracting(r -> r.policyReferenceType)
                .containsExactlyInAnyOrder(
                        MPolicyReferenceType.EXCLUSION_TARGET,
                        MPolicyReferenceType.MARK);
        assertThat(policyRuleRefs(mark1Oid, 2)).isEmpty();
    }

    private MAssignment inducementRow(String ownerOid, long cid) {
        QAssignment<?> a = QAssignmentMapping.getInducementMapping().defaultAlias();
        return selectOne(a, a.ownerOid.eq(UUID.fromString(ownerOid)), a.cid.eq(cid));
    }

    @Test
    public void test300TaskPoliciesFromWholeActivityTreeAreStored() {
        QPolicyRule<?> p = QPolicyRuleMapping.get().defaultAlias();
        assertThat(select(p, p.ownerOid.eq(UUID.fromString(task1Oid))))
                .extracting(r -> r.cid)
                .containsExactlyInAnyOrder(100L, 101L, 102L);   // root, composition, tailoring; policyRef adds no row

        MPolicyRule root = policyRuleRow(task1Oid, 100);
        assertThat(root.ownerType).isEqualTo(MObjectType.TASK);
        assertThat(root.policyRuleConstraints)
                .containsExactly(cachedUriId(PolicyConstraintsType.F_ALWAYS_TRUE));
        assertThat(root.policyRuleActions)
                .containsExactly(cachedUriId(PolicyActionsType.F_SUSPEND_TASK));

        MPolicyRule tailored = policyRuleRow(task1Oid, 102);
        assertThat(tailored.policyRuleConstraints)
                .containsExactly(cachedUriId(PolicyConstraintsType.F_MODIFICATION));
        assertThat(tailored.policyRuleActions).isNotNull().isEmpty();
    }

    @Test
    public void test310TaskPolicyRuleReferencesAreStored() {
        assertThat(policyRuleRefs(task1Oid, 101))
                .singleElement()
                .matches(r -> r.policyReferenceType == MPolicyReferenceType.EXCLUSION_TARGET
                        && r.targetOid.equals(UUID.fromString(ROLE_X_OID)));
        assertThat(policyRuleRefs(task1Oid, 100)).isEmpty();
    }

    @Test
    public void test320TaskPolicyRefsAreStoredOnce() {
        QObjectReference<MTask> r = QObjectReferenceMapping.getForTaskPolicy().defaultAlias();
        assertThat(select(r, r.ownerOid.eq(UUID.fromString(task1Oid))))
                .extracting(ref -> ref.targetOid.toString())
                .containsExactlyInAnyOrder(policy1Oid, ROLE_X_OID);   // policy1Oid is twice in the task, once here
    }

    @Test
    public void test400ModificationInsideRuleReindexesIt() throws Exception {
        OperationResult result = createOperationResult();

        when("an action is added and the exclusion target is changed");
        repositoryService.modifyObject(RoleType.class, role1Oid,
                prismContext.deltaFor(RoleType.class)
                        .item(RoleType.F_INDUCEMENT, ROLE1_INDUCEMENT_WITH_RULE_ID,
                                AssignmentType.F_POLICY_RULE, PolicyRuleType.F_POLICY_ACTIONS, PolicyActionsType.F_RECORD)
                        .replace(new RecordPolicyActionType())
                        .item(RoleType.F_INDUCEMENT, ROLE1_INDUCEMENT_WITH_RULE_ID,
                                AssignmentType.F_POLICY_RULE, PolicyRuleType.F_POLICY_CONSTRAINTS)
                        .replace(new PolicyConstraintsType()
                                .exclusion(new ExclusionPolicyConstraintType()
                                        .targetRef(ROLE_Y_OID, RoleType.COMPLEX_TYPE)))
                        .asItemDeltas(),
                result);

        then("columns and references follow the rule");
        MAssignment row = inducementRow(role1Oid, ROLE1_INDUCEMENT_WITH_RULE_ID);
        assertThat(row.policyRuleActions).containsExactlyInAnyOrder(
                cachedUriId(PolicyActionsType.F_ENFORCEMENT), cachedUriId(PolicyActionsType.F_RECORD));
        assertThat(ruleRefs(role1Oid, ROLE1_INDUCEMENT_WITH_RULE_ID))
                .anyMatch(r -> r.policyReferenceType == MPolicyReferenceType.EXCLUSION_TARGET
                        && r.targetOid.equals(UUID.fromString(ROLE_Y_OID)))
                .noneMatch(r -> r.targetOid.equals(UUID.fromString(ROLE_X_OID)))
                .anyMatch(r -> r.policyReferenceType == MPolicyReferenceType.MARK);   // markRef was not touched
    }

    @Test
    public void test330TasksWithoutPoliciesHaveNoIndex() {
        assertThat(taskPolicyRuleCids(task2Oid)).isEmpty();      // no activity
        assertThat(taskPolicyRefTargets(task2Oid)).isEmpty();
        assertThat(taskPolicyRuleCids(task3Oid)).isEmpty();      // activity without policies
        assertThat(taskPolicyRefTargets(task3Oid)).isEmpty();
    }

    @Test
    public void test492AddingPolicyToTaskWithoutPoliciesCreatesIndex() throws Exception {
        OperationResult result = createOperationResult();

        when("a policy is added to the nested activity of task-3");
        repositoryService.modifyObject(TaskType.class, task3Oid,
                prismContext.deltaFor(TaskType.class)
                        .item(TaskType.F_ACTIVITY,
                                ActivityDefinitionType.F_COMPOSITION,
                                ActivityCompositionType.F_ACTIVITY, 10L,
                                ActivityDefinitionType.F_POLICIES)
                        .replace(new ActivityPoliciesType()
                                .policy(new PolicyRuleType()
                                        .id(300L)
                                        .policyConstraints(new PolicyConstraintsType()
                                                .alwaysTrue(new AlwaysTruePolicyConstraintType())))
                                .policyRef(policy1Oid, PolicyType.COMPLEX_TYPE))
                        .asItemDeltas(),
                result);

        then("the index of task-3 is created");
        assertThatOperationResult(result).isSuccess();
        assertThat(taskPolicyRuleCids(task3Oid)).containsExactly(300L);
        assertThat(taskPolicyRefTargets(task3Oid)).containsExactly(policy1Oid);
    }

    @Test
    public void test494RemovingActivityClearsTaskIndex() throws Exception {
        OperationResult result = createOperationResult();

        given("task-3 has an index");
        assertThat(taskPolicyRuleCids(task3Oid)).isNotEmpty();

        when("the whole activity is removed");
        repositoryService.modifyObject(TaskType.class, task3Oid,
                prismContext.deltaFor(TaskType.class)
                        .item(TaskType.F_ACTIVITY)
                        .replace()
                        .asItemDeltas(),
                result);

        then("the index of task-3 is empty");
        assertThatOperationResult(result).isSuccess();
        assertThat(taskPolicyRuleCids(task3Oid)).isEmpty();
        assertThat(taskPolicyRefTargets(task3Oid)).isEmpty();
    }

    @Test
    public void test410AddingRuleToInducementIndexesIt() throws Exception {
        OperationResult result = createOperationResult();

        given("inducement 11 of role-1 without policy rule");
        assertThat(inducementRow(role1Oid, 11).policyRuleConstraints).isNull();
        assertThat(ruleRefs(role1Oid, 11)).isEmpty();

        when("policy rule is added to the inducement");
        repositoryService.modifyObject(RoleType.class, role1Oid,
                prismContext.deltaFor(RoleType.class)
                        .item(RoleType.F_INDUCEMENT, 11L, AssignmentType.F_POLICY_RULE)
                        .replace(new PolicyRuleType()
                                .policyConstraints(new PolicyConstraintsType()
                                        .exclusion(new ExclusionPolicyConstraintType()
                                                .targetRef(ROLE_Y_OID, RoleType.COMPLEX_TYPE)))
                                .policyActions(new PolicyActionsType()
                                        .notification(new NotificationPolicyActionType())))
                        .asItemDeltas(),
                result);

        then("index columns and references are filled");
        assertThatOperationResult(result).isSuccess();

        MAssignment row = inducementRow(role1Oid, 11);
        assertThat(row.policyRuleConstraints)
                .containsExactly(cachedUriId(PolicyConstraintsType.F_EXCLUSION));
        assertThat(row.policyRuleActions)
                .containsExactly(cachedUriId(PolicyActionsType.F_NOTIFICATION));
        assertThat(ruleRefs(role1Oid, 11))
                .singleElement()
                .matches(r -> r.policyReferenceType == MPolicyReferenceType.EXCLUSION_TARGET
                        && r.targetOid.equals(UUID.fromString(ROLE_Y_OID)));

        and("the other inducement is untouched");
        assertThat(ruleRefs(role1Oid, 10)).hasSize(2);   // EXCLUSION_TARGET X + MARK
    }

    @Test
    public void test420RemovingRuleClearsTheIndex() throws Exception {
        OperationResult result = createOperationResult();

        given("inducement 10 of role-1 with policy rule");
        assertThat(inducementRow(role1Oid, 10).policyRuleConstraints).isNotNull();
        assertThat(ruleRefs(role1Oid, 10)).isNotEmpty();

        when("policy rule is removed from the inducement");
        repositoryService.modifyObject(RoleType.class, role1Oid,
                prismContext.deltaFor(RoleType.class)
                        .item(RoleType.F_INDUCEMENT, 10L, AssignmentType.F_POLICY_RULE)
                        .replace()
                        .asItemDeltas(),
                result);

        then("index columns are null and references are gone");
        assertThatOperationResult(result).isSuccess();

        MAssignment row = inducementRow(role1Oid, 10);
        assertThat(row.policyRuleConstraints).isNull();
        assertThat(row.policyRuleActions).isNull();
        assertThat(ruleRefs(role1Oid, 10)).isEmpty();

        and("the inducement itself still exists");
        assertThat(row).isNotNull();
    }

    @Test
    public void test430AddingInducementWithRuleIndexesIt() throws Exception {
        OperationResult result = createOperationResult();

        when("new inducement with policy rule is added to role-3");
        repositoryService.modifyObject(RoleType.class, role3Oid,
                prismContext.deltaFor(RoleType.class)
                        .item(RoleType.F_INDUCEMENT)
                        .add(new AssignmentType()
                                .id(5L)
                                .policyRule(new PolicyRuleType()
                                        .markRef(TARGET_MARK_OID, MarkType.COMPLEX_TYPE)
                                        .policyConstraints(new PolicyConstraintsType()
                                                .hasAssignment(new HasAssignmentPolicyConstraintType()
                                                        .targetRef(ROLE_X_OID, RoleType.COMPLEX_TYPE)))
                                        .policyActions(new PolicyActionsType()
                                                .enforcement(new EnforcementPolicyActionType()))))
                        .asItemDeltas(),
                result);

        then("new inducement is indexed");
        assertThatOperationResult(result).isSuccess();

        MAssignment row = inducementRow(role3Oid, 5);
        assertThat(row.policyRuleConstraints)
                .containsExactly(cachedUriId(PolicyConstraintsType.F_HAS_ASSIGNMENT));
        assertThat(row.policyRuleActions)
                .containsExactly(cachedUriId(PolicyActionsType.F_ENFORCEMENT));
        assertThat(ruleRefs(role3Oid, 5))
                .extracting(r -> r.policyReferenceType)
                .containsExactlyInAnyOrder(
                        MPolicyReferenceType.HAS_ASSIGNMENT_TARGET,
                        MPolicyReferenceType.MARK);

        and("the original inducement without rule stays unindexed");
        MAssignment original = inducementRow(role3Oid, 1);
        assertThat(original.policyRuleConstraints).isNull();
        assertThat(ruleRefs(role3Oid, 1)).isEmpty();
    }

    @Test
    public void test440ChangeInsideMarkRuleReindexesIt() throws Exception {
        OperationResult result = createOperationResult();

        when("actions of mark rule 2 are replaced");
        repositoryService.modifyObject(MarkType.class, mark1Oid,
                prismContext.deltaFor(MarkType.class)
                        .item(MarkType.F_POLICY_RULE, 2L, PolicyRuleType.F_POLICY_ACTIONS)
                        .replace(new PolicyActionsType()
                                .notification(new NotificationPolicyActionType()))
                        .asItemDeltas(),
                result);

        then("rule 2 has the new action, rule 1 is untouched");
        assertThatOperationResult(result).isSuccess();
        assertThat(policyRuleRow(mark1Oid, 2).policyRuleActions)
                .containsExactly(cachedUriId(PolicyActionsType.F_NOTIFICATION));
        assertThat(policyRuleRefs(mark1Oid, 1)).hasSize(2);
    }

    @Test
    public void test450AddingMarkRuleIndexesIt() throws Exception {
        OperationResult result = createOperationResult();

        when("new rule is added to the mark");
        repositoryService.modifyObject(MarkType.class, mark1Oid,
                prismContext.deltaFor(MarkType.class)
                        .item(MarkType.F_POLICY_RULE)
                        .add(new GlobalPolicyRuleType()
                                .id(5L)
                                .policyConstraints(new PolicyConstraintsType()
                                        .hasAssignment(new HasAssignmentPolicyConstraintType()
                                                .targetRef(ROLE_Y_OID, RoleType.COMPLEX_TYPE))))
                        .asItemDeltas(),
                result);

        then("new row and its reference exist");
        assertThatOperationResult(result).isSuccess();
        MPolicyRule row = policyRuleRow(mark1Oid, 5);
        assertThat(row).isNotNull();
        assertThat(row.policyRuleConstraints)
                .containsExactly(cachedUriId(PolicyConstraintsType.F_HAS_ASSIGNMENT));
        assertThat(policyRuleRefs(mark1Oid, 5))
                .singleElement()
                .matches(r -> r.policyReferenceType == MPolicyReferenceType.HAS_ASSIGNMENT_TARGET
                        && r.targetOid.equals(UUID.fromString(ROLE_Y_OID)));
    }

    @Test
    public void test460RemovingMarkRuleDeletesItsIndex() throws Exception {
        OperationResult result = createOperationResult();

        when("rule 1 is removed from the mark");
        repositoryService.modifyObject(MarkType.class, mark1Oid,
                prismContext.deltaFor(MarkType.class)
                        .item(MarkType.F_POLICY_RULE)
                        .delete(new GlobalPolicyRuleType().id(1L))
                        .asItemDeltas(),
                result);

        then("row and references of rule 1 are gone, others stay");
        assertThatOperationResult(result).isSuccess();
        assertThat(policyRuleRow(mark1Oid, 1)).isNull();
        assertThat(policyRuleRefs(mark1Oid, 1)).isEmpty();
        assertThat(policyRuleRow(mark1Oid, 2)).isNotNull();
    }

    @Test
    public void test470ChangeDeepInActivityTreeRebuildsTaskIndex() throws Exception {
        OperationResult result = createOperationResult();

        when("actions of the rule in the nested activity are replaced");
        repositoryService.modifyObject(TaskType.class, task1Oid,
                prismContext.deltaFor(TaskType.class)
                        .item(TaskType.F_ACTIVITY,
                                ActivityDefinitionType.F_COMPOSITION,
                                ActivityCompositionType.F_ACTIVITY, 10L,
                                ActivityDefinitionType.F_POLICIES,
                                ActivityPoliciesType.F_POLICY, 101L,
                                PolicyRuleType.F_POLICY_ACTIONS)
                        .replace(new PolicyActionsType()
                                .notification(new NotificationPolicyActionType()))
                        .asItemDeltas(),
                result);

        then("rule 101 has the new action, the rest of the index is the same");
        assertThatOperationResult(result).isSuccess();
        assertThat(policyRuleRow(task1Oid, 101).policyRuleActions)
                .containsExactly(cachedUriId(PolicyActionsType.F_NOTIFICATION));
        assertThat(taskPolicyRuleCids(task1Oid)).containsExactlyInAnyOrder(100L, 101L, 102L);
        assertThat(policyRuleRefs(task1Oid, 101))
                .extracting(r -> r.policyReferenceType)
                .containsExactly(MPolicyReferenceType.EXCLUSION_TARGET);
        assertThat(taskPolicyRefTargets(task1Oid)).containsExactlyInAnyOrder(policy1Oid, ROLE_X_OID);
    }

    @Test
    public void test480ReplacingWholeActivityRebuildsTaskIndex() throws Exception {
        OperationResult result = createOperationResult();

        when("the whole activity is replaced by a different one");
        repositoryService.modifyObject(TaskType.class, task1Oid,
                prismContext.deltaFor(TaskType.class)
                        .item(TaskType.F_ACTIVITY)
                        .replace(new ActivityDefinitionType()
                                .policies(new ActivityPoliciesType()
                                        .policy(new PolicyRuleType()
                                                .id(200L)
                                                .policyConstraints(new PolicyConstraintsType()
                                                        .modification(new ModificationPolicyConstraintType())))
                                        .policyRef(ROLE_Y_OID, RoleType.COMPLEX_TYPE)))
                        .asItemDeltas(),
                result);

        then("only the new rule and the new policyRef are indexed");
        assertThatOperationResult(result).isSuccess();
        assertThat(taskPolicyRuleCids(task1Oid)).containsExactly(200L);
        assertThat(policyRuleRefs(task1Oid, 101)).isEmpty();     // refs of the old rule are gone
        assertThat(taskPolicyRefTargets(task1Oid)).containsExactly(ROLE_Y_OID);
    }

    @Test
    public void test490ChangeOutsideActivityKeepsTaskIndex() throws Exception {
        OperationResult result = createOperationResult();

        given("current task index");
        List<Long> cidsBefore = taskPolicyRuleCids(task1Oid);
        List<String> refsBefore = taskPolicyRefTargets(task1Oid);
        assertThat(cidsBefore).isNotEmpty();

        when("an item outside activity is changed");
        repositoryService.modifyObject(TaskType.class, task1Oid,
                prismContext.deltaFor(TaskType.class)
                        .item(TaskType.F_EXECUTION_STATE)
                        .replace(TaskExecutionStateType.SUSPENDED)
                        .asItemDeltas(),
                result);

        then("the index is the same");
        assertThatOperationResult(result).isSuccess();
        assertThat(taskPolicyRuleCids(task1Oid)).containsExactlyInAnyOrderElementsOf(cidsBefore);
        assertThat(taskPolicyRefTargets(task1Oid)).containsExactlyInAnyOrderElementsOf(refsBefore);
    }

    @Test
    public void test600TaskWithRuleIsFound() throws Exception {
        assertThat(searchNames(TaskType.class, "indexedPolicyRules/policyRule exists"))
                .contains("task-1")
                .doesNotContain("task-2", "task-3");
    }

    @Test
    public void test605RolesWithRulesAreFound() throws Exception {
        assertThat(searchNames(AbstractRoleType.class, "indexedPolicyRules/policyRule exists"))
                .contains("role-1", "role-2", "role-3", "policy-1");   // inducement and assignment rules
    }

    @Test
    public void test610SearchByConstraint() throws Exception {
        assertThat(searchNames(AbstractRoleType.class, "indexedPolicyRules/policyRule/constraint = \"exclusion\""))
                .contains("role-1", "policy-1")
                .doesNotContain("role-2", "role-3");     // requirement and hasAssignment are other constraints
    }

    @Test
    public void test615SearchMarkByConstraint() throws Exception {
        assertThat(searchNames(MarkType.class, "indexedPolicyRules/policyRule/constraint = \"hasAssignment\""))
                .contains("mark-1");                      // rule from m_policy_rule, through the view
    }

    @Test
    public void test620SearchByAction() throws Exception {
        assertThat(searchNames(AbstractRoleType.class, "indexedPolicyRules/policyRule/action = \"enforcement\""))
                .contains("role-3", "policy-1")
                .doesNotContain("role-1", "role-2");     // role-1 has only notification since test410/420
    }

    @Test
    public void test630RuleWithoutEnforcement() throws Exception {
        assertThat(searchNames(AbstractRoleType.class,
                "indexedPolicyRules/policyRule matches (not (action = \"enforcement\"))"))
                .contains("role-1", "role-2")
                .doesNotContain("role-3", "policy-1");   // their only rule has enforcement
    }

    @Test
    public void test640ConditionsApplyToOneRule() throws Exception {
        assertThat(searchNames(AbstractRoleType.class,
                "indexedPolicyRules/policyRule matches (constraint = \"exclusion\" and action = \"enforcement\")"))
                .contains("policy-1")
                .doesNotContain("role-1", "role-3");     // role-1: exclusion without enforcement; role-3: the reverse
    }

    @Test
    public void test645SearchByLocation() throws Exception {
        // rule with exclusion in an inducement, not in an assignment
        assertThat(searchNames(AbstractRoleType.class,
                "indexedPolicyRules/policyRule matches (location = \"inducement\" and constraint = \"exclusion\")"))
                .contains("role-1", "policy-1");
        assertThat(searchNames(AbstractRoleType.class,
                "indexedPolicyRules/policyRule matches (location = \"assignment\")"))
                .contains("role-2")                         // requirement in an assignment
                .doesNotContain("role-1", "role-3", "policy-1");
    }

    @Test
    public void test650ExclusionTargetIsNotRequirementTarget() throws Exception {
        assertThat(searchNames(AbstractRoleType.class,
                "indexedPolicyRules/policyRule/exclusion/targetRef matches (oid = \"" + ROLE_Y_OID + "\")"))
                .contains("role-1", "policy-1")
                .doesNotContain("role-2", "role-3");

        assertThat(searchNames(AbstractRoleType.class,
                "indexedPolicyRules/policyRule/requirement/targetRef matches (oid = \"" + ROLE_X_OID + "\")"))
                .contains("role-2")
                .doesNotContain("role-1", "role-3");      // role-3 refers to X too, but by hasAssignment
    }

    @Test
    public void test655HasAssignmentTarget() throws Exception {
        assertThat(searchNames(AbstractRoleType.class,
                "indexedPolicyRules/policyRule/hasAssignment/targetRef matches (oid = \"" + ROLE_X_OID + "\")"))
                .contains("role-3")
                .doesNotContain("role-2");                // requirement of the same target
    }

    @Test
    public void test657ArchetypeTarget() throws Exception {
        assertThat(searchNames(AbstractRoleType.class,
                "indexedPolicyRules/policyRule/exclusion/targetArchetypeRef matches (oid = \"" + ARCHETYPE_OID + "\")"))
                .contains("policy-1")
                .doesNotContain("role-1");
    }

    @Test
    public void test660MarkRef() throws Exception {
        assertThat(searchNames(AbstractRoleType.class,
                "indexedPolicyRules/policyRule/markRef matches (oid = \"" + TARGET_MARK_OID + "\")"))
                .contains("role-3")                       // inducement added in test430
                .doesNotContain("role-1");                // its mark was removed with the rule in test420
    }

    @Test
    public void test662MarkRuleTarget() throws Exception {
        assertThat(searchNames(MarkType.class,
                "indexedPolicyRules/policyRule/hasAssignment/targetRef matches (oid = \"" + ROLE_Y_OID + "\")"))
                .contains("mark-1");                      // rule 5 from test450, through m_ref_policy_rule
    }

    @Test
    public void test665ReferenceAndActionOnOneRule() throws Exception {
        assertThat(searchNames(AbstractRoleType.class,
                "indexedPolicyRules/policyRule matches (action = \"enforcement\""
                        + " and exclusion/targetRef matches (oid = \"" + ROLE_Y_OID + "\"))"))
                .contains("policy-1")
                .doesNotContain("role-1");                // exclusion of Y, but only notification
    }

    @Test
    public void test670SearchTaskActivityRule() throws Exception {
        assertThat(searchNames(TaskType.class,
                "indexedPolicyRules/policyRule matches (location = \"activity\" and constraint = \"modification\")"))
                .contains("task-1")                         // rule 200 after test480
                .doesNotContain("task-2", "task-3");
    }

    @Test
    public void test675SearchMarkRuleByLocation() throws Exception {
        assertThat(searchNames(MarkType.class,
                "indexedPolicyRules/policyRule matches (location = \"mark\" and constraint = \"hasAssignment\")"))
                .contains("mark-1");
        assertThat(searchNames(MarkType.class,
                "indexedPolicyRules/policyRule matches (location = \"activity\")"))
                .doesNotContain("mark-1");                  // a mark has no activity rules
    }

    @Test
    public void test680TaskByPolicyRef() throws Exception {
        assertThat(searchNames(TaskType.class,
                "indexedPolicyRules/policyRef matches (oid = \"" + ROLE_Y_OID + "\")"))
                .contains("task-1")                       // policyRef to Y after test480
                .doesNotContain("task-2", "task-3");

        assertThat(searchNames(AbstractRoleType.class,
                "indexedPolicyRules/policyRef matches (oid = \"" + ROLE_Y_OID + "\")"))
                .isEmpty();                               // roles have no activity policyRef
    }

    @Test
    public void test690UnknownConstraintFindsNothing() throws Exception {
        assertThat(searchNames(AbstractRoleType.class,
                "indexedPolicyRules/policyRule/constraint = \"noSuchConstraint\""))
                .isEmpty();
    }


    @Test
    public void test695SearchTasksByRulesOfReferencedPolicy() throws Exception {
        OperationResult result = createOperationResult();

        given("a policy with an exclusion rule in an inducement and a policy without it");
        String sodPolicyOid = repositoryService.addObject(
                new PolicyType()
                        .name("policy-695-sod")
                        .inducement(new AssignmentType()
                                .policyRule(new PolicyRuleType()
                                        .policyConstraints(new PolicyConstraintsType()
                                                .exclusion(new ExclusionPolicyConstraintType()
                                                        .targetRef(UUID.randomUUID().toString(), RoleType.COMPLEX_TYPE)))
                                        .policyActions(new PolicyActionsType()
                                                .enforcement(new EnforcementPolicyActionType()))))
                        .asPrismObject(),
                null, result);
        String otherPolicyOid = repositoryService.addObject(
                new PolicyType()
                        .name("policy-695-other")
                        .inducement(new AssignmentType()
                                .policyRule(new PolicyRuleType()
                                        .policyConstraints(new PolicyConstraintsType()
                                                .modification(new ModificationPolicyConstraintType()))))
                        .asPrismObject(),
                null, result);

        and("tasks referencing them through activity policyRef, one of them in a nested activity");
        repositoryService.addObject(
                new TaskType()
                        .name("task-695-sod")
                        .activity(new ActivityDefinitionType()
                                .composition(new ActivityCompositionType()
                                        .activity(new ActivityDefinitionType()
                                                .policies(new ActivityPoliciesType()
                                                        .policyRef(sodPolicyOid, PolicyType.COMPLEX_TYPE)))))
                        .asPrismObject(),
                null, result);
        repositoryService.addObject(
                new TaskType()
                        .name("task-695-other")
                        .activity(new ActivityDefinitionType()
                                .policies(new ActivityPoliciesType()
                                        .policyRef(otherPolicyOid, PolicyType.COMPLEX_TYPE)))
                        .asPrismObject(),
                null, result);
        repositoryService.addObject(
                new TaskType()
                        .name("task-695-none")
                        .asPrismObject(),
                null, result);

        when("tasks are searched by the constraint of the referenced policy's rules");
        List<String> byConstraint = searchNames(TaskType.class,
                "name startsWith \"task-695\""
                        + " and indexedPolicyRules/policyRef/@/indexedPolicyRules/policyRule/constraint = \"exclusion\"");

        and("by several conditions on the same rule of the referenced policy");
        List<String> byRule = searchNames(TaskType.class,
                "name startsWith \"task-695\""
                        + " and indexedPolicyRules/policyRef/@/indexedPolicyRules/policyRule matches ("
                        + "location = \"inducement\" and constraint = \"exclusion\" and action = \"enforcement\")");

        and("tasks whose referenced policies have no exclusion rule");
        List<String> negated = searchNames(TaskType.class,
                "name startsWith \"task-695\""
                        + " and not (indexedPolicyRules/policyRef/@/indexedPolicyRules/policyRule/constraint = \"exclusion\")");

        then("only the task referencing the SoD policy is found, also through a nested activity");
        assertThatOperationResult(result).isSuccess();
        assertThat(byConstraint).containsExactly("task-695-sod");
        assertThat(byRule).containsExactly("task-695-sod");
        assertThat(negated).containsExactlyInAnyOrder("task-695-other", "task-695-none");
    }

    @Test
    public void test697RuleWithoutActionsIsFoundAsNotEnforcing() throws Exception {
        OperationResult result = createOperationResult();

        given("a role with an inducement rule that has constraints but no actions");
        repositoryService.addObject(
                new RoleType()
                        .name("role-697-no-actions")
                        .inducement(new AssignmentType()
                                .policyRule(new PolicyRuleType()
                                        .policyConstraints(new PolicyConstraintsType()
                                                .modification(new ModificationPolicyConstraintType()))))
                        .asPrismObject(),
                null, result);

        and("a role with an enforcing inducement rule");
        repositoryService.addObject(
                new RoleType()
                        .name("role-697-enforcing")
                        .inducement(new AssignmentType()
                                .policyRule(new PolicyRuleType()
                                        .policyConstraints(new PolicyConstraintsType()
                                                .modification(new ModificationPolicyConstraintType()))
                                        .policyActions(new PolicyActionsType()
                                                .enforcement(new EnforcementPolicyActionType()))))
                        .asPrismObject(),
                null, result);

        and("a mark with a rule without actions (stored in m_policy_rule)");
        repositoryService.addObject(
                new MarkType()
                        .name("mark-697-no-actions")
                        .policyRule(new GlobalPolicyRuleType()
                                .policyConstraints(new PolicyConstraintsType()
                                        .modification(new ModificationPolicyConstraintType())))
                        .asPrismObject(),
                null, result);

        when("rules that do not enforce are searched");
        String notEnforcing = "indexedPolicyRules/policyRule matches (not (action = \"enforcement\"))";
        List<String> roles = searchNames(RoleType.class, "name startsWith \"role-697\" and " + notEnforcing);
        List<String> marks = searchNames(MarkType.class, "name startsWith \"mark-697\" and " + notEnforcing);

        and("rules without any action are searched");
        String noAction = "indexedPolicyRules/policyRule matches (not (action exists))";
        List<String> rolesNoAction = searchNames(RoleType.class, "name startsWith \"role-697\" and " + noAction);

        then("the rules without actions are found, the enforcing one is not");
        assertThatOperationResult(result).isSuccess();
        assertThat(roles).containsExactly("role-697-no-actions");
        assertThat(marks).containsExactly("mark-697-no-actions");
        assertThat(rolesNoAction).containsExactly("role-697-no-actions");
    }

    @Test
    public void test700ReplacingWrapperIsRejected() {
        assertThatThrownBy(() -> repositoryService.modifyObject(RoleType.class, role1Oid,
                prismContext.deltaFor(RoleType.class)
                        .item(RoleType.F_INDEXED_POLICY_RULES)
                        .replace(new IndexedPolicyRulesType())
                        .asItemDeltas(),
                createOperationResult()))
                .isInstanceOf(SystemException.class)
                .hasMessageContaining("maintained by the repository");
    }

    @Test
    public void test710AddingRuleUnderWrapperIsRejected() {
        assertThatThrownBy(() -> repositoryService.modifyObject(RoleType.class, role1Oid,
                prismContext.deltaFor(RoleType.class)
                        .item(RoleType.F_INDEXED_POLICY_RULES, IndexedPolicyRulesType.F_POLICY_RULE)
                        .add(new IndexedPolicyRuleType())
                        .asItemDeltas(),
                createOperationResult()))
                .isInstanceOf(SystemException.class)
                .hasMessageContaining("maintained by the repository");
    }

    @Test
    public void test720AddingObjectWithWrapperIsRejected() throws Exception {
        RoleType role = new RoleType()
                .name("role-with-wrapper")
                .indexedPolicyRules(new IndexedPolicyRulesType()
                        .policyRule(new IndexedPolicyRuleType()
                                .constraint(PolicyConstraintsType.F_EXCLUSION)));

        assertThatThrownBy(() -> repositoryService.addObject(role.asPrismObject(), null, createOperationResult()))
                .isInstanceOf(SchemaException.class)
                .hasMessageContaining("maintained by the repository");

        and("nothing was stored");
        assertThat(searchNames(RoleType.class, "name = \"role-with-wrapper\"")).isEmpty();
    }

    @Test
    public void test730WrapperIsNeverReturnedButCanBeSearched() throws Exception {
        OperationResult result = createOperationResult();

        when("objects with indexed rules are read");
        RoleType role = repositoryService.getObject(RoleType.class, role1Oid, null, result).asObjectable();
        TaskType task = repositoryService.getObject(TaskType.class, task1Oid, null, result).asObjectable();
        MarkType mark = repositoryService.getObject(MarkType.class, mark1Oid, null, result).asObjectable();

        then("the wrapper is not part of the object");
        assertThat(role.getIndexedPolicyRules()).isNull();
        assertThat(task.getIndexedPolicyRules()).isNull();      // QTaskMapping now calls super
        assertThat(mark.getIndexedPolicyRules()).isNull();

        and("the objects can still be searched by it");
        assertThat(searchNames(AbstractRoleType.class, "indexedPolicyRules/policyRule exists"))
                .contains("role-1");
        assertThat(searchNames(TaskType.class, "indexedPolicyRules/policyRule exists"))
                .contains("task-1");
    }

    @Test
    public void test740ReindexRestoresRemovedIndex() throws Exception {
        OperationResult result = createOperationResult();

        given("policy-1 whose index was removed, as for an object stored before the upgrade");
        QAssignment<?> a = QAssignmentMapping.getInducementMapping().defaultAlias();
        QAssignmentPolicyRuleReference r = QAssignmentPolicyRuleReferenceMapping.get().defaultAlias();
        try (JdbcSession jdbcSession = startTransaction()) {
            jdbcSession.newUpdate(a)
                    .setNull(a.policyRuleConstraints)
                    .setNull(a.policyRuleActions)
                    .where(a.ownerOid.eq(UUID.fromString(policy1Oid)))
                    .execute();
            jdbcSession.newDelete(r).where(r.ownerOid.eq(UUID.fromString(policy1Oid))).execute();
            jdbcSession.commit();
        }
        assertThat(searchNames(PolicyType.class, "indexedPolicyRules/policyRule exists"))
                .doesNotContain("policy-1");

        when("the object is reindexed");
        repositoryService.modifyObject(PolicyType.class, policy1Oid, List.of(),
                RepoModifyOptions.createForceReindex(), result);

        then("the index is back");
        assertThat(searchNames(PolicyType.class,
                "indexedPolicyRules/policyRule/exclusion/targetRef matches (oid = \"" + ROLE_Y_OID + "\")"))
                .contains("policy-1");
    }

    @Test
    public void test900DeletingObjectDeletesItsIndex() throws Exception {
        OperationResult result = createOperationResult();

        given("policy-1 with an indexed inducement rule");
        QAssignmentPolicyRuleReference r = QAssignmentPolicyRuleReferenceMapping.get().defaultAlias();
        assertThat(count(r, r.ownerOid.eq(UUID.fromString(policy1Oid)))).isPositive();

        when("the object is deleted");
        repositoryService.deleteObject(PolicyType.class, policy1Oid, result);

        then("its assignment rows and rule references are gone");
        assertThatOperationResult(result).isSuccess();
        QAssignment<?> a = QAssignmentMapping.getInducementMapping().defaultAlias();
        assertThat(count(a, a.ownerOid.eq(UUID.fromString(policy1Oid)))).isZero();
        assertThat(count(r, r.ownerOid.eq(UUID.fromString(policy1Oid)))).isZero();
    }

    @Test
    public void test910DeletingMarkDeletesItsIndex() throws Exception {
        OperationResult result = createOperationResult();

        given("mark-1 with indexed policy rules");
        QPolicyRule<?> p = QPolicyRuleMapping.get().defaultAlias();
        assertThat(count(p, p.ownerOid.eq(UUID.fromString(mark1Oid)))).isPositive();

        when("the mark is deleted");
        repositoryService.deleteObject(MarkType.class, mark1Oid, result);

        then("its policy rule rows and their references are gone");
        assertThatOperationResult(result).isSuccess();
        QPolicyRuleReference pr = QPolicyRuleReferenceMapping.get().defaultAlias();
        assertThat(count(p, p.ownerOid.eq(UUID.fromString(mark1Oid)))).isZero();
        assertThat(count(pr, pr.ownerOid.eq(UUID.fromString(mark1Oid)))).isZero();
    }

    private MPolicyRule policyRuleRow(String ownerOid, long cid) {
        QPolicyRule<?> p = QPolicyRuleMapping.get().defaultAlias();
        return selectOneNullable(p,
                p.ownerOid.eq(UUID.fromString(ownerOid)),
                p.cid.eq(cid));
    }

    private List<MPolicyRuleReference> policyRuleRefs(String ownerOid, long cid) {
        QPolicyRuleReference r = QPolicyRuleReferenceMapping.get().defaultAlias();
        return select(r,
                r.ownerOid.eq(UUID.fromString(ownerOid)),
                r.policyRuleCid.eq(cid));
    }
    private List<Long> taskPolicyRuleCids(String taskOid) {
        QPolicyRule<?> p = QPolicyRuleMapping.get().defaultAlias();
        return select(p, p.ownerOid.eq(UUID.fromString(taskOid))).stream()
                .map(r -> r.cid)
                .toList();
    }

    private List<String> taskPolicyRefTargets(String taskOid) {
        QObjectReference<MTask> r = QObjectReferenceMapping.getForTaskPolicy().defaultAlias();
        return select(r, r.ownerOid.eq(UUID.fromString(taskOid))).stream()
                .map(ref -> ref.targetOid.toString())
                .toList();
    }
    private List<String> searchNames(Class<? extends ObjectType> type, String axiomQuery) throws Exception {
        ObjectFilter filter = prismContext.createQueryParser().parseFilter(type, axiomQuery);
        ObjectQuery query = prismContext.queryFactory().createQuery(filter);
        return repositoryService.searchObjects(type, query, null, createOperationResult()).stream()
                .map(o -> o.getName().getOrig())
                .toList();
    }


}
