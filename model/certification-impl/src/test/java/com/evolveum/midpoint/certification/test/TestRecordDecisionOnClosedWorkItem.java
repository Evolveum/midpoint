/*
 * Copyright (c) 2010-2026 Evolveum and contributors
 *
 * Licensed under the EUPL-1.2 or later.
 */

package com.evolveum.midpoint.certification.test;

import static org.assertj.core.api.Assertions.assertThat;

import static com.evolveum.midpoint.xml.ns._public.common.common_3.AccessCertificationCampaignStateType.*;
import static com.evolveum.midpoint.xml.ns._public.common.common_3.AccessCertificationResponseType.*;

import java.io.File;
import java.util.List;
import javax.xml.datatype.XMLGregorianCalendar;

import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ContextConfiguration;
import org.testng.annotations.Test;

import com.evolveum.midpoint.certification.api.CertificationManager;
import com.evolveum.midpoint.certification.api.OutcomeUtils;
import com.evolveum.midpoint.prism.PrismObject;
import com.evolveum.midpoint.schema.result.OperationResult;
import com.evolveum.midpoint.schema.result.OperationResultStatus;
import com.evolveum.midpoint.task.api.Task;
import com.evolveum.midpoint.test.util.TestUtil;
import com.evolveum.midpoint.util.SingleLocalizableMessage;
import com.evolveum.midpoint.xml.ns._public.common.common_3.*;

/**
 * A decision must not be recorded on a work item that is no longer open for decisions. Otherwise, a reviewer could
 * e.g. turn a `noResponse` outcome into `accept` (or flip an existing decision) in the window between an early stage
 * close and remediation.
 *
 * Covered: stage closed before its deadline, with an unanswered work item (test120) and an already answered one (test130).
 *
 * Such a decision must be rejected with a warning and a user-friendly message, not with an exception
 * (which would end up as a generic HTTP 500 / error page).
 */
@ContextConfiguration(locations = { "classpath:ctx-certification-test-main.xml" })
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
public class TestRecordDecisionOnClosedWorkItem extends AbstractCertificationTest {

    /** One stage, P14D, administrator is the reviewer of every case. */
    private static final File CERT_DEF_FILE = new File(COMMON_DIR, "certification-of-eroot-user-assignments.xml");

    private static final String OPERATION_RECORD_DECISION = CertificationManager.class.getName() + ".recordDecision";
    private static final String KEY_CANNOT_RECORD_DECISION_ON_CLOSED_WORK_ITEM =
            "AccCertCaseOperationsHelper.cannotRecordDecisionOnClosedWorkItem";

    private AccessCertificationDefinitionType certificationDefinition;
    private String campaignOid;

    @Override
    public void initSystem(Task initTask, OperationResult initResult) throws Exception {
        super.initSystem(initTask, initResult);
        certificationDefinition = repoAddObjectFromFile(
                CERT_DEF_FILE, AccessCertificationDefinitionType.class, initResult).asObjectable();
    }

    /** Campaign is open, one case is answered, the other one (jack -> ERoot) is left unanswered. */
    @Test
    public void test100OpenStageAndAnswerOneCase() throws Exception {
        Task task = getTestTask();
        OperationResult result = task.getResult();
        login(userAdministrator.asPrismObject());

        given("campaign with the first stage open");
        campaignOid = certificationService.createCampaign(certificationDefinition.getOid(), task, result).getOid();
        XMLGregorianCalendar startedAfter = clock.currentTimeXMLGregorianCalendar();
        certificationService.openNextStage(campaignOid, task, result);
        result.computeStatus();
        TestUtil.assertInProgressOrSuccess(result);
        List<PrismObject<TaskType>> tasks = getFirstStageTasks(campaignOid, startedAfter, result);
        assertThat(tasks).as("first stage tasks").hasSize(1);
        waitForTaskFinish(tasks.get(0).getOid());

        when("decision is recorded for jack -> CEO only");
        List<AccessCertificationCaseType> caseList = getCampaignWithCases(campaignOid).getCase();
        recordDecision(campaignOid, findCase(caseList, USER_JACK_OID, ROLE_CEO_OID), ACCEPT, "in time", null, task, result);

        then("jack -> CEO is accepted, jack -> ERoot has no response yet");
        caseList = getCampaignWithCases(campaignOid).getCase();
        assertCaseOutcome(caseList, USER_JACK_OID, ROLE_CEO_OID, ACCEPT, ACCEPT, null);
        assertCaseOutcome(caseList, USER_JACK_OID, ORG_EROOT_OID, NO_RESPONSE, NO_RESPONSE, null);
    }

    /** Stage closed before its deadline; the unanswered case ends up as `noResponse`. */
    @Test
    public void test110CloseStageBeforeDeadline() throws Exception {
        Task task = getTestTask();
        OperationResult result = task.getResult();
        login(userAdministrator.asPrismObject());

        when("the only stage is closed manually, before its deadline");
        XMLGregorianCalendar startedAfter = clock.currentTimeXMLGregorianCalendar();
        certificationService.closeCurrentStage(campaignOid, task, result);
        result.computeStatus();
        TestUtil.assertInProgressOrSuccess(result);
        List<PrismObject<TaskType>> tasks = getCloseStageTask(campaignOid, startedAfter, result);
        assertThat(tasks).as("close stage tasks").hasSize(1);
        waitForTaskFinish(tasks.get(0).getOid());

        then("the stage is done and the unanswered work item is closed as noResponse");
        AccessCertificationCampaignType campaign = getCampaignWithCases(campaignOid);
        assertStateAndStage(campaign, REVIEW_STAGE_DONE, 1);
        AccessCertificationCaseType unanswered = findCase(campaign.getCase(), USER_JACK_OID, ORG_EROOT_OID);
        assertThat(unanswered.getWorkItem()).as("work items").hasSize(1);
        assertThat(unanswered.getWorkItem().get(0).getCloseTimestamp()).as("work item close timestamp").isNotNull();
        assertCaseOutcome(campaign.getCase(), USER_JACK_OID, ORG_EROOT_OID, NO_RESPONSE, NO_RESPONSE, 1);
    }

    /** The reviewer tries to answer the closed (unanswered) work item. It must be rejected and nothing may change. */
    @Test
    public void test120RecordDecisionOnClosedUnansweredWorkItemIsRejected() throws Exception {
        Task task = getTestTask();
        OperationResult result = task.getResult();
        login(userAdministrator.asPrismObject());

        given("the unanswered jack -> ERoot case with its work item closed by the early stage close");
        AccessCertificationCaseType unanswered =
                findCase(getCampaignWithCases(campaignOid).getCase(), USER_JACK_OID, ORG_EROOT_OID);
        AccessCertificationWorkItemType closedWorkItem = unanswered.getWorkItem().get(0);

        when("the reviewer tries to accept the closed work item (late answer)");
        certificationService.recordDecision(
                campaignOid, unanswered.getId(), closedWorkItem.getId(), ACCEPT, "late answer", task, result);

        then("the decision is rejected with a warning and a user-friendly message, not with an exception");
        assertDecisionRejectedAsClosed(result);

        and("the case outcome stays noResponse and the work item has no output nor performer");
        AccessCertificationCaseType after =
                findCase(getCampaignWithCases(campaignOid).getCase(), USER_JACK_OID, ORG_EROOT_OID);
        assertCaseOutcome(List.of(after), USER_JACK_OID, ORG_EROOT_OID, NO_RESPONSE, NO_RESPONSE, 1);
        AccessCertificationWorkItemType workItemAfter = after.getWorkItem().get(0);
        assertThat(workItemAfter.getOutput()).as("work item output").isNull();
        assertThat(workItemAfter.getPerformerRef()).as("work item performer").isNull();
    }

    /** The reviewer tries to change an existing decision after the stage was closed. It must be rejected. */
    @Test
    public void test130ChangeDecisionOnClosedAnsweredWorkItemIsRejected() throws Exception {
        Task task = getTestTask();
        OperationResult result = task.getResult();
        login(userAdministrator.asPrismObject());

        given("the accepted jack -> CEO case with its work item closed by the early stage close");
        AccessCertificationCaseType answered =
                findCase(getCampaignWithCases(campaignOid).getCase(), USER_JACK_OID, ROLE_CEO_OID);
        assertThat(answered.getWorkItem()).as("work items").hasSize(1);
        AccessCertificationWorkItemType closedWorkItem = answered.getWorkItem().get(0);
        assertThat(closedWorkItem.getCloseTimestamp()).as("work item close timestamp").isNotNull();
        XMLGregorianCalendar outputChangedBefore = closedWorkItem.getOutputChangeTimestamp();

        when("the reviewer tries to change the decision from accept to revoke");
        certificationService.recordDecision(
                campaignOid, answered.getId(), closedWorkItem.getId(), REVOKE, "changed my mind", task, result);

        then("the change is rejected with a warning and a user-friendly message, not with an exception");
        assertDecisionRejectedAsClosed(result);

        and("the case outcome stays accept and the original decision is kept untouched");
        AccessCertificationCaseType after =
                findCase(getCampaignWithCases(campaignOid).getCase(), USER_JACK_OID, ROLE_CEO_OID);
        assertCaseOutcome(List.of(after), USER_JACK_OID, ROLE_CEO_OID, ACCEPT, ACCEPT, 1);
        AccessCertificationWorkItemType workItemAfter = after.getWorkItem().get(0);
        assertThat(workItemAfter.getOutput()).as("work item output").isNotNull();
        assertThat(workItemAfter.getOutput().getOutcome()).as("work item outcome").isEqualTo(OutcomeUtils.toUri(ACCEPT));
        assertThat(workItemAfter.getOutput().getComment()).as("work item comment").isEqualTo("in time");
        assertThat(workItemAfter.getOutputChangeTimestamp()).as("output change timestamp").isEqualTo(outputChangedBefore);
    }

    /**
     * Checks that `recordDecision` returned normally with a warning and the "closed work item" user-friendly message,
     * i.e. it was rejected gracefully and not by an exception.
     */
    private void assertDecisionRejectedAsClosed(OperationResult result) {
        result.computeStatus();
        assertThat(result.getStatus()).as("overall result status").isEqualTo(OperationResultStatus.WARNING);
        OperationResult recordDecisionResult = result.findSubresult(OPERATION_RECORD_DECISION);
        assertThat(recordDecisionResult).as("recordDecision operation result").isNotNull();
        assertThat(recordDecisionResult.getStatus())
                .as("recordDecision operation result status")
                .isEqualTo(OperationResultStatus.WARNING);
        assertThat(recordDecisionResult.getUserFriendlyMessage())
                .as("recordDecision user-friendly message")
                .isInstanceOfSatisfying(SingleLocalizableMessage.class,
                        message -> assertThat(message.getKey())
                                .as("user-friendly message key")
                                .isEqualTo(KEY_CANNOT_RECORD_DECISION_ON_CLOSED_WORK_ITEM));
    }
}
