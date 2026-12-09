/*
 * Copyright (c) 2023 Evolveum and contributors
 *
 * Licensed under the EUPL-1.2 or later.
 */

package com.evolveum.midpoint.gui.impl.component.input.expression;

import com.evolveum.midpoint.gui.api.page.PageBase;
import com.evolveum.midpoint.gui.api.prism.wrapper.PrismPropertyWrapper;
import com.evolveum.midpoint.gui.api.util.WebComponentUtil;
import com.evolveum.midpoint.schema.SchemaConstantsGenerated;
import com.evolveum.midpoint.schema.expression.ExpressionEvaluatorProfile;
import com.evolveum.midpoint.schema.expression.ExpressionProfile;
import com.evolveum.midpoint.util.exception.SchemaException;
import com.evolveum.midpoint.util.logging.Trace;
import com.evolveum.midpoint.util.logging.TraceManager;
import com.evolveum.midpoint.web.component.AceEditor;
import com.evolveum.midpoint.web.component.input.DropDownChoicePanel;
import com.evolveum.midpoint.web.component.util.VisibleBehaviour;
import com.evolveum.midpoint.web.page.admin.reports.component.SimpleAceEditorPanel;
import com.evolveum.midpoint.web.util.ExpressionUtil;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ExpressionType;

import javax.xml.namespace.QName;

import com.evolveum.midpoint.xml.ns._public.common.common_3.ScriptExpressionEvaluatorType;

import org.apache.commons.lang3.StringUtils;
import org.apache.wicket.Component;
import org.apache.wicket.MarkupContainer;
import org.apache.wicket.ajax.AjaxRequestTarget;
import org.apache.wicket.ajax.form.AjaxFormComponentUpdatingBehavior;
import org.apache.wicket.behavior.AttributeAppender;
import org.apache.wicket.markup.html.WebMarkupContainer;
import org.apache.wicket.markup.html.basic.Label;
import org.apache.wicket.model.IModel;
import org.apache.wicket.model.Model;
import org.jetbrains.annotations.Nullable;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class ScriptExpressionPanel extends EvaluatorExpressionPanel {

    private static final Trace LOGGER = TraceManager.getTrace(ScriptExpressionPanel.class);

    private static final String ID_CODE_INPUT = "codeInput";
    private static final String ID_CODE_LABEL = "codeLabel";
    private static final String ID_LANGUAGE_INPUT = "languageInput";
    private static final String ID_LANGUAGE_LABEL = "languageLabel";
    private static final String ID_INFO_DISABLED_LANGUAGE = "infoDisabledLanguage";
    private static final String ID_INFO_DISABLED_SCRIPT_EVALUATOR = "infoDisabledScriptEvaluator";
    private static final String C_DATA_PREFIX = "<![CDATA[";
    private static final String C_DATA_SUFFIX = "]]>";

    private ExpressionUtil.Language disabledDefaultLanguage;
    private IModel<PrismPropertyWrapper<ExpressionType>> property;
    private List<ExpressionUtil.Language> allowedLanguageByProfiles;

    public ScriptExpressionPanel(String id, IModel<ExpressionType> model, IModel<PrismPropertyWrapper<ExpressionType>> property) {
        this(id, model, property, null);
    }

    public ScriptExpressionPanel(
            String id,
            IModel<ExpressionType> model,
            IModel<PrismPropertyWrapper<ExpressionType>> property,
            IModel<QName> expressionTargetTypeModel) {
        super(id, model, expressionTargetTypeModel);
        this.property = property;
    }

    @Override
    public IModel<String> getValueContainerLabelModel(PageBase pageBase) {
        return pageBase.createStringResource("ScriptExpressionPanel.label");
    }

    protected void initLayout(MarkupContainer parent) {
        allowedLanguageByProfiles = initAllowedLanguageByProfiles();

        IModel<ExpressionUtil.Language> languageModel = createLanguageModel();

        SimpleAceEditorPanel codePanel = createCodeInputPanel(languageModel);

        parent.add(new Label(ID_LANGUAGE_LABEL, createStringResource("ScriptExpressionEvaluatorType.language")));

        WebMarkupContainer disabledLanguageInfoPanel = createDisabledLanguageInfoPanel(languageModel);
        parent.add(disabledLanguageInfoPanel);

        WebMarkupContainer disabledScriptInfoPanel = createDisabledScriptInfoPanel();
        parent.add(disabledScriptInfoPanel);

        parent.add(createLanguageInputPanel(languageModel, codePanel, disabledLanguageInfoPanel, disabledScriptInfoPanel));

        parent.add(new Label(ID_CODE_LABEL, createStringResource("ScriptExpressionEvaluatorType.code")));

        parent.add(codePanel);
    }

    /**
     * Returns languages allowed by the expression profile, or null if no profile could be determined (no restriction).
     * An empty list means that the profile forbids all script languages.
     */
    private @Nullable List<ExpressionUtil.Language> initAllowedLanguageByProfiles() {
        ExpressionProfile expressionProfile = ExpressionUtil.getExpressionProfile(getModelObject(), property, getPageBase());

        if (expressionProfile != null) {
            ExpressionEvaluatorProfile expressionEvaluatorProfile = expressionProfile
                    .getEvaluatorProfile(SchemaConstantsGenerated.C_SCRIPT);
            return Arrays.stream(ExpressionUtil.Language.class.getEnumConstants())
                    .filter(language -> expressionEvaluatorProfile
                            .getScriptLanguageExpressionProfile(language.getLanguage())
                            .isNotCompletelyForbidden())
                    .toList();
        }

        return null;
    }

    private WebMarkupContainer createDisabledLanguageInfoPanel(IModel<ExpressionUtil.Language> languageModel) {
        WebMarkupContainer infoPanel = new WebMarkupContainer(ID_INFO_DISABLED_LANGUAGE);
        infoPanel.setOutputMarkupId(true);
        infoPanel.add(new VisibleBehaviour(() -> {
            ExpressionUtil.Language currentLanguage = languageModel.getObject();
            return disabledDefaultLanguage != null && currentLanguage == disabledDefaultLanguage;
        }));
        return infoPanel;
    }

    private WebMarkupContainer createDisabledScriptInfoPanel() {
        WebMarkupContainer infoPanel = new WebMarkupContainer(ID_INFO_DISABLED_SCRIPT_EVALUATOR);
        infoPanel.setOutputMarkupId(true);
        infoPanel.add(new VisibleBehaviour(() -> {
            ExpressionProfile expressionProfile = ExpressionUtil.getExpressionProfile(getModelObject(), property, getPageBase());
            return expressionProfile != null
                    && !expressionProfile.getEvaluatorProfile(SchemaConstantsGenerated.C_SCRIPT).isNotCompletelyForbidden();
        }));
        return infoPanel;
    }

    private IModel<ExpressionUtil.Language> createLanguageModel() {
        ScriptExpressionWrapper evaluator = getEvaluatorValue();
        ExpressionUtil.Language defaultLanguage = evaluator.language;
        if (defaultLanguage == null) {
            defaultLanguage = ExpressionUtil.getDefaultLanguage(
                    getPageBase().getSystemObjectCache(), StringUtils.isBlank(evaluator.code));
        }

        return Model.of(defaultLanguage);
    }

    private Component createLanguageInputPanel(
            IModel<ExpressionUtil.Language> languageModel, SimpleAceEditorPanel codePanel, WebMarkupContainer... infoPanels) {

        IModel<List<ExpressionUtil.Language>> choices = getLanguageChoices(languageModel);

        DropDownChoicePanel<ExpressionUtil.Language> languagePanel =
                WebComponentUtil.createEnumPanel(
                        ID_LANGUAGE_INPUT,
                        choices,
                        languageModel,
                        ScriptExpressionPanel.this,
                        false);

        languagePanel.getBaseFormComponent().add(new AjaxFormComponentUpdatingBehavior("blur") {

            @Override
            protected void onUpdate(AjaxRequestTarget target) {
                ExpressionUtil.Language languageValue = languagePanel.getBaseFormComponent().getConvertedInput();
                updateEvaluatorValue(languageValue);
                target.add(getFeedback());

                codePanel.getEditor().updateMode(target, AceEditor.Mode.forLanguage(languageValue.getLanguage()));
            }
        });
        languagePanel.getBaseFormComponent().add(new AjaxFormComponentUpdatingBehavior("change") {
            @Override
            protected void onUpdate(AjaxRequestTarget target) {
                target.add(infoPanels);
                target.add(infoPanels[0].getParent());
            }
        });

        if (choices.getObject().size() == 1) {
            languagePanel.getBaseFormComponent().add(AttributeAppender.append("readonly", ""));
        }

        languagePanel.setOutputMarkupId(true);
        return languagePanel;
    }

    private IModel<List<ExpressionUtil.Language>> getLanguageChoices(IModel<ExpressionUtil.Language> languageModel) {
        List<ExpressionUtil.Language> list = getAllowedLanguage();

        if (!list.contains(languageModel.getObject())) {
            disabledDefaultLanguage = languageModel.getObject();
            list.add(languageModel.getObject());
        }

        return Model.ofList(list);
    }

    private List<ExpressionUtil.Language> getAllowedLanguage() {
        boolean safeLanguagesOnly = getMidpointConfiguration().isSafeScriptingLanguagesOnly();

        List<ExpressionUtil.Language> list = new ArrayList<>();
        Arrays.stream(ExpressionUtil.Language.class.getEnumConstants())
                .filter(language -> !safeLanguagesOnly || language.isSafeLanguage())
                .filter(language -> allowedLanguageByProfiles == null || allowedLanguageByProfiles.contains(language))
                .forEach(list::add);
        return list;
    }

    private SimpleAceEditorPanel createCodeInputPanel(IModel<ExpressionUtil.Language> languageModel) {

        IModel<String> model = new IModel<>() {

            @Override
            public String getObject() {
                ScriptExpressionWrapper evaluatorWrapper = getEvaluatorValue();
                String code = evaluatorWrapper.code;

                if (ExpressionUtil.Language.VELOCITY.equals(evaluatorWrapper.language)) {
                    if (code.startsWith(C_DATA_PREFIX)) {
                        code = code.substring(C_DATA_PREFIX.length());
                    }
                    if (code.endsWith(C_DATA_SUFFIX)) {
                        code = code.substring(0, code.length() - C_DATA_SUFFIX.length());
                    }
                }

                return code;
            }

            @Override
            public void setObject(String value) {
                updateEvaluatorValue(value, languageModel.getObject());
            }
        };

        SimpleAceEditorPanel editorPanel = new SimpleAceEditorPanel(ID_CODE_INPUT, model, 200) {

            protected AceEditor createEditor(String id, IModel<String> model, int minSize) {
                AceEditor editor = new AceEditor(id, model);
                editor.setReadonly(false);
                editor.setMinHeight(minSize);
                editor.setResizeToMaxHeight(false);

                ExpressionUtil.Language lang = languageModel.getObject();
                if (lang != null) {
                    editor.setModeForDataLanguage(lang.getLanguage());
                } else {
                    editor.setMode(AceEditor.Mode.GROOVY); // TODO what if the system default is MEL?
                }
                add(editor);
                return editor;
            }
        };
        ((AceEditor) editorPanel.getBaseFormComponent()).setConvertEmptyInputStringToNull(false);
        editorPanel.add(AttributeAppender.append("class", "d-flex flex-column w-100 border rounded"));

        editorPanel.getBaseFormComponent().add(new AjaxFormComponentUpdatingBehavior("blur") {
            @Override
            protected void onUpdate(AjaxRequestTarget target) {
                target.add(getFeedback());
            }
        });

        return editorPanel;
    }

    private void updateEvaluatorValue(ExpressionUtil.Language language) {
        ScriptExpressionWrapper wrapper = getEvaluatorValue();
        if ((language == null && wrapper.language == null) || language.equals(wrapper.language)) {
            return;
        }
        try {
            ScriptExpressionEvaluatorType evaluator = wrapper.language(language).toEvaluator();
            ExpressionType expression = ExpressionUtil.updateScriptExpressionValue(getModelObject(), evaluator);
            getModel().setObject(expression);
        } catch (SchemaException ex) {
            LOGGER.error("Couldn't update generate expression values: {}", ex.getLocalizedMessage());
            getPageBase().error("Couldn't update generate expression values: " + ex.getLocalizedMessage());
        }
    }

    private void updateEvaluatorValue(String code, ExpressionUtil.Language language) {
        try {
            ScriptExpressionWrapper wrapper = getEvaluatorValue()
                    .code(code)
                    .language(language);

            ExpressionType expression = ExpressionUtil.updateScriptExpressionValue(
                    getModelObject(), wrapper.toEvaluator());

            getModel().setObject(expression);
        } catch (SchemaException ex) {
            LOGGER.error("Couldn't update script expression values: {}", ex.getLocalizedMessage());
            getPageBase().error("Couldn't update script expression values: " + ex.getLocalizedMessage());
        }
    }

    //don't remove it, used by class and method name
    public static String getInfoDescription(ExpressionType expression, PageBase pageBase) {
        return getEvaluatorCode(expression, pageBase);
    }

    private ScriptExpressionWrapper getEvaluatorValue() {
        try {
            ScriptExpressionEvaluatorType evaluator = ExpressionUtil.getScriptExpressionValue(getModelObject());
            if (evaluator == null) {
                return new ScriptExpressionWrapper();
            }
            return new ScriptExpressionWrapper(evaluator);
        } catch (SchemaException ex) {
            LOGGER.error("Couldn't get script expression value: {}", ex.getLocalizedMessage());
            getPageBase().error("Couldn't get script expression value: " + ex.getLocalizedMessage());
        }
        return null;
    }

    private static String getEvaluatorCode(ExpressionType expression, PageBase pageBase) {
        try {
            ScriptExpressionEvaluatorType evaluator = ExpressionUtil.getScriptExpressionValue(expression);
            if (evaluator == null) {
                return "";
            }
            return evaluator.getCode();
        } catch (SchemaException ex) {
            LOGGER.error("Couldn't get script expression value: {}", ex.getLocalizedMessage());
            pageBase.error("Couldn't get script expression value: " + ex.getLocalizedMessage());
        }
        return "";
    }

    public class ScriptExpressionWrapper implements Serializable {

        private ExpressionUtil.Language language;
        private String code;

        private ScriptExpressionWrapper() {
        }

        private ScriptExpressionWrapper(ScriptExpressionEvaluatorType evaluator) {
            if (evaluator.getLanguage() != null) {
                this.language = ExpressionUtil.converLanguage(
                        evaluator.getLanguage(), getPageBase().getSystemObjectCache(),
                        StringUtils.isBlank(evaluator.getCode()));
            }
            this.code = evaluator.getCode();
        }

        public ScriptExpressionEvaluatorType toEvaluator() {
            if (StringUtils.isEmpty(code)) {
                return null;
            }
            return new ScriptExpressionEvaluatorType().code(code).language(language == null ? null : language.getShortForm());
        }

        public ScriptExpressionWrapper code(String code) {
            if (StringUtils.isNotEmpty(code)) {
                code = code.replaceAll("(\r\n)", "\n");
            }
            this.code = code;
            return ScriptExpressionPanel.ScriptExpressionWrapper.this;
        }

        public ScriptExpressionWrapper language(ExpressionUtil.Language language) {
            this.language = language;
            return ScriptExpressionPanel.ScriptExpressionWrapper.this;
        }

        public boolean isEmpty() {
            return code == null && language == null;
        }
    }
}
