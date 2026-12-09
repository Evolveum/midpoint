/*
 * Copyright (c) 2023 Evolveum and contributors
 *
 * Licensed under the EUPL-1.2 or later.
 */

package com.evolveum.midpoint.gui.impl.component.input.expression;

import javax.xml.namespace.QName;

import com.evolveum.midpoint.gui.api.component.BasePanel;
import com.evolveum.midpoint.gui.api.page.PageBase;
import com.evolveum.midpoint.gui.impl.component.message.FeedbackLabels;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ExpressionType;

import org.apache.commons.lang3.StringUtils;
import org.apache.wicket.Component;
import org.apache.wicket.MarkupContainer;
import org.apache.wicket.ajax.AjaxRequestTarget;
import org.apache.wicket.ajax.form.AjaxFormComponentUpdatingBehavior;
import org.apache.wicket.behavior.AttributeAppender;
import org.apache.wicket.feedback.ContainerFeedbackMessageFilter;
import org.apache.wicket.markup.html.WebMarkupContainer;
import org.apache.wicket.markup.html.basic.Label;
import org.apache.wicket.markup.html.form.TextField;
import org.apache.wicket.model.IModel;
import org.apache.wicket.model.LambdaModel;
import org.jetbrains.annotations.NotNull;

public class EvaluatorExpressionPanel extends BasePanel<ExpressionType> {

    private static final long serialVersionUID = 1L;

    private static final String ID_VALUE_CONTAINER = "valueContainer";
    private static final String ID_DESCRIPTION_LABEL = "descriptionLabel";
    private static final String ID_DESCRIPTION_INPUT = "descriptionInput";
    private static final String ID_FEEDBACK = "feedback";

    /**
     * Type of the object the expression is evaluated against. Null when the context does not tell us.
     */
    private final IModel<QName> expressionTargetTypeModel;

    public EvaluatorExpressionPanel(String id, IModel<ExpressionType> model) {
        this(id, model, null);
    }

    public EvaluatorExpressionPanel(String id, IModel<ExpressionType> model, IModel<QName> expressionTargetTypeModel) {
        super(id, LambdaModel.of(model::getObject, expressionType -> EvaluatorExpressionPanel.setExpression(expressionType, model)));
        this.expressionTargetTypeModel = expressionTargetTypeModel;
    }

    private static void setExpression(ExpressionType newExpressionType, IModel<ExpressionType> model) {

        ExpressionType originalExpressionType = model.getObject();

        if (originalExpressionType != null && StringUtils.isNotEmpty(originalExpressionType.getDescription())) {
            if (newExpressionType == null) {
                newExpressionType = new ExpressionType();
            }
            newExpressionType.setDescription(originalExpressionType.getDescription());
        }
        model.setObject(newExpressionType);
    }

    /**
     * Type of the object the expression is evaluated against, for panels that need to know the
     * schema they work with.
     *
     * @return the type, or null when the context does not tell us and the panel has to manage
     * without it.
     */
    protected QName getExpressionTargetType() {
        return expressionTargetTypeModel != null ? expressionTargetTypeModel.getObject() : null;
    }

    @Override
    protected void onInitialize() {
        super.onInitialize();

        setOutputMarkupId(true);

        WebMarkupContainer parent = new WebMarkupContainer(ID_VALUE_CONTAINER);
        parent.setOutputMarkupId(true);
        add(parent);

        IModel<String> descriptionModel = LambdaModel.of(
                () -> getModelObject() != null ? getModelObject().getDescription() : null,
                EvaluatorExpressionPanel.this::setDescription);
        parent.add(new Label(ID_DESCRIPTION_LABEL, createStringResource("ScriptExpressionEvaluatorType.description")));
        parent.add(createDescriptionField(descriptionModel));

        FeedbackLabels feedback = new FeedbackLabels(ID_FEEDBACK);
        feedback.setFilter(new ContainerFeedbackMessageFilter(parent));
        feedback.setOutputMarkupPlaceholderTag(true);
        parent.add(feedback);

        initLayout(parent);
    }

    private void setDescription(String description) {
        ExpressionType expression = getModelObject();
        if (expression == null && StringUtils.isNotEmpty(description)) {
            // Preserve a description entered before the script evaluator is created.
            expression = new ExpressionType();
            getModel().setObject(expression);
        }

        if (expression != null) {
            expression.setDescription(description);
        }
    }

    /**
     * Creates an editable text field for the documentation property of the expression.
     */
    private @NotNull Component createDescriptionField(IModel<String> model) {
        TextField<String> documentationField = new TextField<>(ID_DESCRIPTION_INPUT, model);
        documentationField.setOutputMarkupId(true);
        documentationField.add(AttributeAppender.append("class", "form-control form-control-sm mb-2"));

        documentationField.add(new AjaxFormComponentUpdatingBehavior("blur") {
            @Override
            protected void onUpdate(AjaxRequestTarget ajaxRequestTarget) {
                // The model is updated before this callback. Avoid rerendering the
                // unchanged field, as replacing it causes visible flickering.
            }
        });

        return documentationField;
    }

    protected void initLayout(MarkupContainer valueContainer){

    }

    public IModel<String> getValueContainerLabelModel(PageBase pageBase){
        return pageBase.createStringResource("EvaluatorExpressionPanel.label");
    }
    protected final Component getValueContainer() {
        return get(ID_VALUE_CONTAINER);
    }

    protected FeedbackLabels getFeedback() {
        return (FeedbackLabels) get(createComponentPath(ID_VALUE_CONTAINER, ID_FEEDBACK));
    }
}
