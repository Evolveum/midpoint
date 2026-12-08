/*
 * Copyright (C) 2010-2026 Evolveum and contributors
 *
 * Licensed under the EUPL-1.2 or later.
 */

package com.evolveum.midpoint.model.common.expression.script.groovy;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.evolveum.midpoint.common.configuration.api.ExpressionsConfigurationSection;
import com.evolveum.midpoint.model.common.expression.script.ScriptExecutionContext;
import com.evolveum.midpoint.schema.constants.SchemaConstants;

import com.evolveum.midpoint.schema.expression.ScriptLanguageExpressionProfileImpl;

import groovy.lang.Binding;
import groovy.lang.GString;
import groovy.lang.GroovyClassLoader;
import groovy.lang.GroovyRuntimeException;
import groovy.lang.Script;
import groovy.transform.CompileStatic;
import org.codehaus.groovy.control.CompilerConfiguration;
import org.codehaus.groovy.control.MultipleCompilationErrorsException;
import org.codehaus.groovy.control.customizers.ASTTransformationCustomizer;
import org.codehaus.groovy.control.customizers.SecureASTCustomizer;
import org.codehaus.groovy.control.messages.SyntaxErrorMessage;
import org.codehaus.groovy.runtime.InvokerHelper;
import org.codehaus.groovy.syntax.SyntaxException;

import com.evolveum.midpoint.common.LocalizationService;
import com.evolveum.midpoint.model.common.expression.script.AbstractCachingScriptExecutor;
import com.evolveum.midpoint.prism.PrismContext;
import com.evolveum.midpoint.prism.crypto.Protector;
import com.evolveum.midpoint.schema.AccessDecision;
import com.evolveum.midpoint.schema.constants.MidPointConstants;
import com.evolveum.midpoint.schema.expression.ExpressionPermissionProfile;
import com.evolveum.midpoint.schema.expression.ScriptLanguageExpressionProfile;
import com.evolveum.midpoint.util.exception.ExpressionEvaluationException;
import com.evolveum.midpoint.util.exception.SecurityViolationException;

import org.jetbrains.annotations.NotNull;

/**
 * Expression evaluator that is using Groovy scripting engine.
 *
 * "Sandboxing" based on type checking inspired by work of Cédric Champeau (http://melix.github.io/blog/2015/03/sandboxing.html)
 */
public class GroovyScriptExecutor extends AbstractCachingScriptExecutor<GroovyClassLoader, Class<?>, String> {

    static final String SANDBOX_ERROR_PREFIX = "[SANDBOX] ";

    /**
     * Expression profile for built-in groovy functions that always needs to be allowed or denied.
     */
    @NotNull private static final ScriptLanguageExpressionProfile BUILTIN_GROOVY_LANGUAGE_PROFILE;

    /** Called by Spring but also by lower-level tests */
    public GroovyScriptExecutor(
            PrismContext prismContext, Protector protector, LocalizationService localizationService,
            ExpressionsConfigurationSection configuration) {
        super(prismContext, protector, localizationService, configuration);

        // No initialization here. Compilers/interpreters are initialized on demand.
    }

    @Override
    protected String getScriptCachingKey(String codeString, ScriptExecutionContext context) {
        return codeString;
    }

    @Override
    public String getLanguageName() {
        return MidPointConstants.EXPRESSION_LANGUAGE_GROOVY_NAME;
    }

    @Override
    public @NotNull String getLanguageUrl() {
        return MidPointConstants.EXPRESSION_LANGUAGE_GROOVY_URL;
    }

    @Override
    protected boolean doesSupportRestrictions() {
        return true;
    }

    @Override
    protected Class<?> compileScript(String codeString, ScriptExecutionContext context)
            throws ExpressionEvaluationException, SecurityViolationException {
        try {
            return getInterpreter(context).parseClass(codeString, context.getContextDescription());
        } catch (MultipleCompilationErrorsException e) {
            String sandboxErrorMessage = getSandboxError(e);
            if (sandboxErrorMessage == null) {
                throw new ExpressionEvaluationException(
                        "Compilation error in %s: %s".formatted(context.getContextDescription(), e.getMessage()),
                        serializationSafeThrowable(e));
            } else {
                throw new SecurityViolationException(
                        "Denied access to functionality of script in %s: %s".formatted(
                                context.getContextDescription(), sandboxErrorMessage),
                        serializationSafeThrowable(e));
            }
        } catch (Throwable e) {
            throw new ExpressionEvaluationException(
                    "Unexpected error during compilation of script in %s: %s".formatted(
                            context.getContextDescription(), e.getMessage()),
                    serializationSafeThrowable(e));
        }
    }

    @Override
    protected GroovyClassLoader createInterpreter(ScriptExecutionContext context) throws SecurityViolationException {
        CompilerConfiguration compilerConfiguration = new CompilerConfiguration(CompilerConfiguration.DEFAULT);
        configureCompiler(compilerConfiguration, context);
        return new GroovyClassLoader(GroovyScriptExecutor.class.getClassLoader(), compilerConfiguration);
    }

    private void configureCompiler(
            CompilerConfiguration compilerConfiguration,
            ScriptExecutionContext context) throws SecurityViolationException {

        var languageProfile = context.getScriptLanguageExpressionProfile();
        if (!languageProfile.isTypeChecking()) {
            if (languageProfile.hasRestrictions()) {
                throw new SecurityViolationException(
                        "Groovy restrictions cannot be enforced (applied expression profile '%s': permission profile is set but typeChecking is off) in %s"
                                .formatted(
                                        context.getExpressionProfile().getIdentifier(),
                                        context.getContextDescription()));
            }
            return;
        }

        SecureASTCustomizer sAstCustomizer = new SecureASTCustomizer();
        compilerConfiguration.addCompilationCustomizers(sAstCustomizer);

        ASTTransformationCustomizer astTransCustomizer = new ASTTransformationCustomizer(
                Map.of("extensions", List.of(SandboxTypeCheckingExtension.class.getName())),
                CompileStatic.class);
        compilerConfiguration.addCompilationCustomizers(astTransCustomizer);
    }

    private String getSandboxError(MultipleCompilationErrorsException e) {
        List<?> errors = e.getErrorCollector().getErrors();
        if (errors == null) {
            return null;
        }
        List<String> sandboxErrors = new ArrayList<>();
        for (Object error : errors) {
            if (!(error instanceof SyntaxErrorMessage)) {
                continue;
            }
            SyntaxException cause = ((SyntaxErrorMessage) error).getCause();

            if (cause == null) {
                continue;
            }

            String causeMessage = cause.getMessage();
            if (causeMessage == null) {
                continue;
            }
            int i = causeMessage.indexOf(SANDBOX_ERROR_PREFIX);
            if (i < 0) {
                continue;
            }
            sandboxErrors.add(causeMessage.substring(i + SANDBOX_ERROR_PREFIX.length()).replaceAll("\\s+", " ").trim());
        }
        if (sandboxErrors.isEmpty()) {
            return null;
        }
        int others = sandboxErrors.size() - 1;
        if (others == 0) {
            return sandboxErrors.get(0);
        }
        return "%s (and %d more denied %s, see the cause or the log)".formatted(
                sandboxErrors.get(0), others, others == 1 ? "access" : "accesses");
    }

    @Override
    protected Object executeScript(Class<?> compiledScriptClass, ScriptExecutionContext context) throws Exception {

        if (!Script.class.isAssignableFrom(compiledScriptClass)) {
            throw new ExpressionEvaluationException("Expected groovy script class, but got " + compiledScriptClass);
        }

        Binding binding = new Binding(prepareUnifiedScriptVariablesValueMap(context));
        try {
            Script scriptResultObject = InvokerHelper.createScript(compiledScriptClass, binding);

            Object resultObject = scriptResultObject.run();
            if (resultObject == null) {
                return null;
            }

            if (resultObject instanceof GString) {
                resultObject = ((GString) resultObject).toString();
            }

            return resultObject;
        } catch (GroovyRuntimeException e) {
            // MID-6683: CompilationFailedException is not serializable, which makes OperationalResult unserializable
            // we can not set is as cause, so we can copy message only.
            // Seems also other groovy runtime exceptions are not serializable.
            throw new ExpressionEvaluationException("Groovy Evaluation Failed: " + e.getMessage(),serializationSafeThrowable(e));
        }
    }

    private static Throwable serializationSafeThrowable(Throwable e) {
        if (e instanceof GroovyRuntimeException) {
            Throwable cause = serializationSafeThrowable(e.getCause());
            // We reconstruct hierarchy with GroovyRuntimeExceptions only (some subclasses contains fields which
            // are not serializable)
            GroovyRuntimeException ret = new GroovyRuntimeException(e.getMessage(), cause);
            ret.setStackTrace(e.getStackTrace());
        }
        // Let's assume other non-groovy exceptions are safe to serialize
        return e;
    }

    static @NotNull AccessDecision decideGroovyBuiltin(String className, String methodName) {
        return BUILTIN_GROOVY_LANGUAGE_PROFILE.decideClassAccess(className, methodName);
    }

    static {
        ExpressionPermissionProfile permissionProfile =
                ExpressionPermissionProfile.open(
                        SchemaConstants.BUILTIN_GROOVY_EXPRESSION_PROFILE_ID,
                        AccessDecision.DEFAULT);

        // Allow script initialization
        permissionProfile.addClassAccessRule(Script.class, "<init>", AccessDecision.ALLOW);
        permissionProfile.addClassAccessRule(InvokerHelper.class, "runScript", AccessDecision.ALLOW);

        // Deny access to reflection. Reflection can circumvent the sandbox protection.
        permissionProfile.addClassAccessRule(Class.class, null, AccessDecision.DENY);
        permissionProfile.addClassAccessRule(Method.class, null, AccessDecision.DENY);

        permissionProfile.freeze();

        BUILTIN_GROOVY_LANGUAGE_PROFILE = new ScriptLanguageExpressionProfileImpl(
                SchemaConstants.BUILTIN_GROOVY_EXPRESSION_PROFILE_ID,
                AccessDecision.DEFAULT,
                false, // actually, this information is not used
                permissionProfile);
    }
}
