/*
 * Copyright (C) 2022 Evolveum and contributors
 *
 * Licensed under the EUPL-1.2 or later.
 */

package com.evolveum.midpoint.gui.impl.component.wizard;

import com.evolveum.midpoint.gui.impl.page.admin.assignmentholder.AssignmentHolderDetailsModel;
import com.evolveum.midpoint.prism.Containerable;

import org.apache.wicket.ajax.AjaxRequestTarget;
import org.apache.wicket.behavior.AttributeAppender;
import org.apache.wicket.event.IEvent;
import org.apache.wicket.markup.html.WebMarkupContainer;
import org.apache.wicket.model.IModel;

import com.evolveum.midpoint.gui.api.component.wizard.BasicWizardStepPanel;
import com.evolveum.midpoint.gui.api.util.WebComponentUtil;
import com.evolveum.midpoint.gui.impl.event.FormComponentUpdatingEvent;
import com.evolveum.midpoint.web.component.message.FeedbackAlerts;
import com.evolveum.midpoint.web.component.util.VisibleEnableBehaviour;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ContainerPanelConfigurationType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.GuiObjectDetailsPageType;

/**
 * @author lskublik
 */
public abstract class AbstractWizardStepPanel<AHDM extends AssignmentHolderDetailsModel>
        extends BasicWizardStepPanel {

    private static final String ID_FEEDBACK_CONTAINER = "feedbackContainer";
    private static final String ID_FEEDBACK = "feedback";

    private AHDM detailsModel;
    private WizardPanelHelper<? extends Containerable, AHDM> helper;

    public AbstractWizardStepPanel(){
    }

    public AbstractWizardStepPanel(AHDM model){
        this.detailsModel = model;
    }

    public AbstractWizardStepPanel(WizardPanelHelper<? extends Containerable, AHDM> helper) {
        this.helper = helper;

    }

    @Override
    protected void onInitialize() {
        super.onInitialize();
        initFeedbackContainer();
    }

    private void initFeedbackContainer() {
        WebMarkupContainer feedbackContainer = new WebMarkupContainer(ID_FEEDBACK_CONTAINER);
        feedbackContainer.setOutputMarkupId(true);
        feedbackContainer.setOutputMarkupPlaceholderTag(true);
        feedbackContainer.add(AttributeAppender.append("class", "text-break"));
        add(feedbackContainer);

        FeedbackAlerts feedbackList = new FeedbackAlerts(ID_FEEDBACK);
        feedbackList.setOutputMarkupId(true);
        feedbackList.setOutputMarkupPlaceholderTag(true);
        feedbackContainer.add(feedbackList);
    }

    public AHDM getDetailsModel() {
        if (helper != null) {
            return helper.getDetailsModel();
        }
        return detailsModel;
    }

    public WizardPanelHelper<? extends Containerable, AHDM> getHelper() {
        return helper;
    }

    protected void onSubmitPerformed(AjaxRequestTarget target) {
        target.add(getFeedback());
    }

    @Override
    public String appendCssToWizard() {
        return "mt-5 mx-auto col-8";
    }

    protected IModel<String> getFormTitle() {
        return getTitle();
    }

    protected WebMarkupContainer getFeedback() {
        return (WebMarkupContainer) get(ID_FEEDBACK_CONTAINER);
    }

    @Override
    protected void updateFeedbackPanels(AjaxRequestTarget target) {
        target.add(getFeedback());
    }

    @Override
    public void onEvent(IEvent<?> event) {
        super.onEvent(event);

        if (event.getPayload() instanceof FormComponentUpdatingEvent updatingEvent
                && contains(updatingEvent.component(), true)) {
            updatingEvent.AjaxRequestTarget().add(getFeedback());
        }
    }

    @Override
    public VisibleEnableBehaviour getStepsBehaviour() {
        if (getWizard().getSteps().size() <= 1) {
            return VisibleEnableBehaviour.ALWAYS_INVISIBLE;
        }
        return super.getStepsBehaviour();
    }

    protected ContainerPanelConfigurationType getContainerConfiguration(String panelType) {
        return WebComponentUtil.getContainerConfiguration(
                (GuiObjectDetailsPageType) getDetailsModel().getObjectDetailsPageConfiguration().getObject(),
                panelType);
    }
}
