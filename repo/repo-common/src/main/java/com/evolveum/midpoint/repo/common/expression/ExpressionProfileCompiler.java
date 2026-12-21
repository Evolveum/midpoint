/*
 * Copyright (C) 2010-2022 Evolveum and contributors
 *
 * Licensed under the EUPL-1.2 or later.
 */

package com.evolveum.midpoint.repo.common.expression;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import com.evolveum.midpoint.schema.constants.SchemaConstants;
import com.evolveum.midpoint.schema.expression.*;
import com.evolveum.midpoint.util.MiscUtil;
import com.evolveum.midpoint.util.QNameUtil;
import com.evolveum.midpoint.util.exception.ConfigurationException;

import com.evolveum.midpoint.xml.ns._public.common.common_3.*;

import org.jetbrains.annotations.NotNull;
import org.springframework.stereotype.Component;

import com.evolveum.midpoint.schema.AccessDecision;
import com.evolveum.midpoint.util.exception.SchemaException;

import javax.xml.namespace.QName;

import static com.evolveum.midpoint.util.MiscUtil.configNonNull;

/**
 * @author Radovan Semancik
 */
@Component
public class ExpressionProfileCompiler {

    public @NotNull ExpressionProfiles compile(@NotNull SystemConfigurationExpressionsType definition)
            throws SchemaException, ConfigurationException {
        var permissionProfiles = compilePermissionProfiles(definition.getPermissionProfile());
        var bulkActionsProfiles = compileBulkActionsProfiles(definition.getBulkActionsProfile());
        var librariesProfiles = compileLibrariesProfiles(definition.getFunctionLibrariesProfile());
        return compileExpressionProfiles(
                definition.getExpressionProfile(),
                permissionProfiles,
                bulkActionsProfiles,
                librariesProfiles);
    }

    private List<ExpressionPermissionProfile> compilePermissionProfiles(
            List<ExpressionPermissionProfileType> permissionProfileBeans) throws ConfigurationException {
        List<ExpressionPermissionProfile> permissionProfiles = new ArrayList<>();
        for (ExpressionPermissionProfileType permissionProfileBean : permissionProfileBeans) {
            permissionProfiles.add(compilePermissionProfile(permissionProfileBean));
        }
        return permissionProfiles;
    }

    private ExpressionPermissionProfile compilePermissionProfile(ExpressionPermissionProfileType bean)
            throws ConfigurationException {
        return ExpressionPermissionProfile.closed(
                configNonNull(bean.getIdentifier(), "No identifier in permission profile: %s", bean),
                AccessDecision.translate(bean.getDecision()),
                bean.getPackage(),
                bean.getClazz());
    }

    private List<BulkActionsProfile> compileBulkActionsProfiles(
            List<BulkActionsProfileType> beans) throws ConfigurationException {
        List<BulkActionsProfile> bulkActionsProfiles = new ArrayList<>();
        for (BulkActionsProfileType bean : beans) {
            bulkActionsProfiles.add(compileScriptingProfile(bean));
        }
        return bulkActionsProfiles;
    }

    private BulkActionsProfile compileScriptingProfile(BulkActionsProfileType bean)
            throws ConfigurationException {
        return BulkActionsProfile.of(bean);
    }

    private List<FunctionLibrariesProfile> compileLibrariesProfiles(
            List<FunctionLibrariesProfileType> beans) throws ConfigurationException {
        List<FunctionLibrariesProfile> profiles = new ArrayList<>();
        for (var bean : beans) {
            profiles.add(
                    FunctionLibrariesProfile.of(bean));
        }
        return profiles;
    }

    private ExpressionProfiles compileExpressionProfiles(
            List<ExpressionProfileType> expressionProfileBeans,
            List<ExpressionPermissionProfile> permissionProfiles,
            List<BulkActionsProfile> bulkActionsProfiles,
            List<FunctionLibrariesProfile> librariesProfiles)
            throws ConfigurationException {
        List<ExpressionProfile> expressionProfilesList = new ArrayList<>();
        for (ExpressionProfileType expressionProfileBean : expressionProfileBeans) {
            expressionProfilesList.add(
                    compileExpressionProfile(expressionProfileBean, permissionProfiles, bulkActionsProfiles, librariesProfiles));
        }
        return new ExpressionProfiles(expressionProfilesList);
    }

    private @NotNull ExpressionProfile compileExpressionProfile(
            ExpressionProfileType expressionProfileBean,
            List<ExpressionPermissionProfile> permissionProfiles,
            List<BulkActionsProfile> bulkActionsProfiles,
            List<FunctionLibrariesProfile> librariesProfiles)
            throws ConfigurationException {
        String identifier = configNonNull(
                expressionProfileBean.getIdentifier(), "No identifier in profile: %s", expressionProfileBean);
        List<ExpressionEvaluatorProfileImpl> compiledEvaluatorProfiles = new ArrayList<>();
        for (ExpressionEvaluatorProfileType evaluatorBean : expressionProfileBean.getEvaluator()) {
            compiledEvaluatorProfiles.add(compileEvaluatorProfile(identifier, evaluatorBean, permissionProfiles));
        }
        var evaluatorsProfile = new ExpressionEvaluatorsProfile(
                AccessDecision.translate(expressionProfileBean.getDecision()),
                compiledEvaluatorProfiles);

        return new ExpressionProfile(
                identifier,
                evaluatorsProfile,
                determineScriptingProfile(identifier, bulkActionsProfiles, expressionProfileBean.getBulkActionsProfile()),
                determineLibrariesProfile(identifier, librariesProfiles, expressionProfileBean.getFunctionLibrariesProfile()),
                AccessDecision.translate(
                        Objects.requireNonNullElse(
                                expressionProfileBean.getPrivilegeElevation(),
                                AuthorizationDecisionType.ALLOW)));
    }

    private static @NotNull BulkActionsProfile determineScriptingProfile(
            String expressionProfileId, List<BulkActionsProfile> bulkActionsProfiles, String profileId)
            throws ConfigurationException {
        if (profileId == null) {
            return BulkActionsProfile.full();
        } else {
            var matching = bulkActionsProfiles.stream()
                    .filter(p -> p.getIdentifier().equals(profileId))
                    .toList();
            return MiscUtil.extractSingletonRequired(
                    matching,
                    () -> new ConfigurationException(
                            "Multiple scripting profiles with the identifier '%s' found (referenced from expression profile '%s')"
                                    .formatted(profileId, expressionProfileId)),
                    () -> new ConfigurationException(
                            "Scripting profile '%s' not found (referenced from expression profile '%s')"
                                    .formatted(profileId, expressionProfileId)));
        }
    }

    private static @NotNull FunctionLibrariesProfile determineLibrariesProfile(
            String expressionProfileId, List<FunctionLibrariesProfile> librariesProfiles, String librariesProfileId)
            throws ConfigurationException {
        if (librariesProfileId == null) {
            return FunctionLibrariesProfile.full();
        } else {
            var matching = librariesProfiles.stream()
                    .filter(p -> p.getIdentifier().equals(librariesProfileId))
                    .toList();
            return MiscUtil.extractSingletonRequired(
                    matching,
                    () -> new ConfigurationException(
                            "Multiple libraries profiles with the identifier '%s' found (referenced from expression profile '%s')"
                                    .formatted(librariesProfileId, expressionProfileId)),
                    () -> new ConfigurationException(
                            "Libraries profile '%s' not found (referenced from expression profile '%s')"
                                    .formatted(librariesProfileId, expressionProfileId)));
        }
    }

    private ExpressionEvaluatorProfileImpl compileEvaluatorProfile(
            String expressionProfileId, ExpressionEvaluatorProfileType evaluatorBean,
            List<ExpressionPermissionProfile> permissionProfiles)
            throws ConfigurationException {
        QName type = configNonNull(evaluatorBean.getType(), "No evaluator type in profile: %s", evaluatorBean);
        List<ScriptLanguageExpressionProfileImpl> compiledScriptLanguageProfiles = new ArrayList<>();
        for (var scriptProfileBean : evaluatorBean.getScript()) {
            compiledScriptLanguageProfiles.add(
                    compileScriptLanguageProfile(expressionProfileId, type, scriptProfileBean, permissionProfiles));
        }
        return new ExpressionEvaluatorProfileImpl(
                QNameUtil.qualifyIfNeeded(type, SchemaConstants.NS_C),
                AccessDecision.translate(evaluatorBean.getDecision()),
                compiledScriptLanguageProfiles);
    }

    private ScriptLanguageExpressionProfileImpl compileScriptLanguageProfile(
            String expressionProfileId, QName evaluatorType, ScriptLanguageExpressionProfileType bean,
            List<ExpressionPermissionProfile> permissionProfiles)
            throws ConfigurationException {
        String language = configNonNull(bean.getLanguage(), "No language URL in script profile: %s", bean);
        return new ScriptLanguageExpressionProfileImpl(
                language,
                AccessDecision.translate(bean.getDecision()),
                Boolean.TRUE.equals(bean.isTypeChecking()),
                findPermissionProfile(
                        expressionProfileId, evaluatorType, language, permissionProfiles, bean.getPermissionProfile()));
    }

    private ExpressionPermissionProfile findPermissionProfile(
            String expressionProfileId, QName evaluatorType, String language,
            List<ExpressionPermissionProfile> permissionProfiles, String profileIdentifier) throws ConfigurationException {
        if (profileIdentifier == null) {
            return null;
        }
        for (ExpressionPermissionProfile permissionProfile : permissionProfiles) {
            if (profileIdentifier.equals(permissionProfile.getIdentifier())) {
                return permissionProfile;
            }
        }
        throw new ConfigurationException(
                "Permission profile '%s' not found (referenced from expression profile '%s', evaluator '%s', language '%s')"
                        .formatted(profileIdentifier, expressionProfileId, evaluatorType.getLocalPart(), language));
    }
}
