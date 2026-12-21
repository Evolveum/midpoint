/*
 * Copyright (C) 2026 Evolveum and contributors
 *
 * Licensed under the EUPL-1.2 or later.
 */

package com.evolveum.midpoint.model.common.expression.script.mel;

import com.evolveum.midpoint.CacheInvalidationContext;
import com.evolveum.midpoint.common.LocalizationService;
import com.evolveum.midpoint.common.configuration.api.ExpressionsConfigurationSection;
import com.evolveum.midpoint.model.api.expr.MidpointFunctions;
import com.evolveum.midpoint.model.common.expression.functions.BasicExpressionFunctions;
import com.evolveum.midpoint.model.common.expression.functions.FunctionLibrary;
import com.evolveum.midpoint.model.common.expression.functions.FunctionLibraryBinding;
import com.evolveum.midpoint.model.common.expression.script.AbstractCachingScriptExecutor;
import com.evolveum.midpoint.model.common.expression.script.ScriptExecutionContext;
import com.evolveum.midpoint.model.common.expression.script.mel.extension.MidPointCelExtensionManager;
import com.evolveum.midpoint.prism.ItemDefinition;
import com.evolveum.midpoint.prism.PrismContext;
import com.evolveum.midpoint.prism.crypto.Protector;
import com.evolveum.midpoint.repo.api.CacheInvalidationDispatcher;
import com.evolveum.midpoint.repo.api.CacheInvalidationEventSpecification;
import com.evolveum.midpoint.repo.api.CacheInvalidationListener;
import com.evolveum.midpoint.schema.constants.ExpressionConstants;
import com.evolveum.midpoint.schema.constants.MidPointConstants;
import com.evolveum.midpoint.schema.expression.ScriptLanguageExpressionProfile;
import com.evolveum.midpoint.schema.expression.TypedValue;
import com.evolveum.midpoint.schema.util.ExceptionUtil;
import com.evolveum.midpoint.util.exception.*;

import com.evolveum.midpoint.util.logging.Trace;
import com.evolveum.midpoint.util.logging.TraceManager;

import com.evolveum.midpoint.xml.ns._public.common.common_3.FunctionLibraryType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ObjectType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ScriptExpressionReturnTypeType;

import dev.cel.common.*;
import dev.cel.common.types.CelType;
import dev.cel.common.types.CelTypeProvider;
import dev.cel.common.types.ListType;
import dev.cel.common.types.SimpleType;
import dev.cel.common.values.NullValue;
import dev.cel.compiler.CelCompiler;
import dev.cel.compiler.CelCompilerBuilder;
import dev.cel.compiler.CelCompilerFactory;
import dev.cel.parser.CelStandardMacro;
import dev.cel.runtime.*;

import org.jetbrains.annotations.NotNull;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

import static com.evolveum.midpoint.util.MiscUtil.emptyIfNull;

/**
 * Expression evaluator that is using MidPoint Expression Language (MEL).
 * MidPoint Expression Language (MEL) is based on Common Expression Language (CEL),
 * extended with midPoint-specific functionality.
 */
public class MelScriptExecutor extends AbstractCachingScriptExecutor<CelRuntime, CelAbstractSyntaxTree, CelScriptCacheKey>
        implements CacheInvalidationListener {

    private static final Trace LOGGER = TraceManager.getTrace(MelScriptExecutor.class);

    private final BasicExpressionFunctions basicExpressionFunctions;
    private final CelOptions celOptions = CelOptions.current()
            .enableRegexPartialMatch(true)
            .enableShortCircuiting(true)
            .enableEasyNull(true)
            .build();
    private final MelRuntimeEquality runtimeEquality = new MelRuntimeEquality(celOptions);

    private CelTypeProvider typeProvider = null;

    private final MidPointCelExtensionManager midPointCelExtensionManager;
    private final FunctionLibraryProcessor functionLibraryProcessor;

    /** Called by Spring but also by lower-level tests */
    public MelScriptExecutor(PrismContext prismContext,
            Protector protector,
            LocalizationService localizationService,
            ExpressionsConfigurationSection configuration,
            BasicExpressionFunctions basicExpressionFunctions,
            MidpointFunctions midpointExpressionFunctions,
            CacheInvalidationDispatcher cacheInvalidationDispatcher) {
        super(prismContext, protector, localizationService, configuration);
        this.basicExpressionFunctions = basicExpressionFunctions;
        midPointCelExtensionManager = new MidPointCelExtensionManager(protector,
                basicExpressionFunctions, midpointExpressionFunctions, celOptions, runtimeEquality);
        functionLibraryProcessor = new FunctionLibraryProcessor();

        if (cacheInvalidationDispatcher != null) {
            cacheInvalidationDispatcher.registerListener(this);
        }

        // No compiler/interpreter initialization here. Compilers/interpreters are initialized on demand.
    }

    @Override
    public String getLanguageName() {
        return MidPointConstants.EXPRESSION_LANGUAGE_MEL_NAME;
    }

    @Override
    public @NotNull String getLanguageUrl() {
        return MidPointConstants.EXPRESSION_LANGUAGE_MEL_URL;
    }

    @Override
    protected boolean doesSupportRestrictions() {
        return true;
    }

    @Override
    protected boolean needsServiceVariables() { return false; }

    @Override
    protected boolean supportsDeprecatedVariables() { return false; }

    @Override
    protected CelAbstractSyntaxTree compileScript(String codeString, ScriptExecutionContext context)
            throws ExpressionEvaluationException, SecurityViolationException {
        CelValidationResult validationResult;
        try {
            validationResult = createCompiler(context).compile(codeString, context.getContextDescription());
        } catch (Throwable e) {
            throw new ExpressionEvaluationException(
                    "Unexpected error during compilation of script in %s: %s".formatted(
                            context.getContextDescription(), e.getMessage()), e);
        }
        if (validationResult.hasError()) {
            String errors = validationResult.getErrorString();
            var forbiddenLibraries = midPointCelExtensionManager.getForbiddenLibraryNames(
                    context.getScriptLanguageExpressionProfile());
            if (!forbiddenLibraries.isEmpty() && compilesWithAllLibraries(codeString, context)) {
                throw new SecurityViolationException(
                        ("Script uses a MEL library not allowed by the applied expression profile '%s'."
                                + " Libraries not permitted by this profile: %s."
                                + " Script location: %s. Compilation errors: %s").formatted(
                                context.getExpressionProfile().getIdentifier(),
                                String.join(", ", forbiddenLibraries),
                                context.getContextDescription(),
                                errors));
            }
            throw new ExpressionEvaluationException(
                    "Compilation error in %s: %s".formatted(context.getContextDescription(), errors));
        }
        try {
            return validationResult.getAst();
        } catch (CelValidationException e) {
            throw new ExpressionEvaluationException(
                    "Unexpected error during validation of script in %s: %s".formatted(
                            context.getContextDescription(), e.getMessage()), e);
        }
    }

    /**
     * The compiler reports a library forbidden by the expression profile as an undeclared reference.
     * Compiling the script again with all libraries tells a forbidden library from a mistake in the script.
     */
    private boolean compilesWithAllLibraries(String codeString, ScriptExecutionContext context) {
        try {
            return !createCompiler(context, ScriptLanguageExpressionProfile.full())
                    .compile(codeString, context.getContextDescription())
                    .hasError();
        } catch (Exception e) {
            LOGGER.trace("Cannot compile the script with all MEL libraries: {}", e.getMessage(), e);
            return false;
        }
    }

    @Override
    protected CelScriptCacheKey getScriptCachingKey(String codeString, ScriptExecutionContext context)
            throws SchemaException, ExpressionEvaluationException, CommunicationException, SecurityViolationException,
            ConfigurationException, ObjectNotFoundException, SubscriptionComplianceException {

        Map<String,CelType> celTypeMap = new HashMap<>();
        Map<String, TypedValue<?>> variables = prepareScriptVariablesTypedValueMap(context);
        for (var varEntry : variables.entrySet()) {
            celTypeMap.put(varEntry.getKey(), CelTypeMapper.toCelNullableType(varEntry.getValue()));
        }

        CelType resultType = determineResultType(context);

        return new CelScriptCacheKey(codeString, celTypeMap, resultType);
    }

    @Override
    public Collection<CacheInvalidationEventSpecification> getEventSpecifications() {
        return CacheInvalidationEventSpecification.setOf(FunctionLibraryType.class);
    }

    @Override
    public <O extends ObjectType> void invalidate(Class<O> type, String oid, CacheInvalidationContext context) {
        if (type == null || type.isAssignableFrom(FunctionLibraryType.class)) {
            // Currently we don't try to select libraries to be cleared.
            // We just purge everything when any library changes.
            // Libraries should not change often, therefore this should not be a big deal.
            clearScriptCache();
        }
    }

    /** Creates the compiler for the language profile applied to the script. */
    private CelCompiler createCompiler(ScriptExecutionContext context)
            throws SecurityViolationException,
            SchemaException, ExpressionEvaluationException, CommunicationException, ConfigurationException,
            ObjectNotFoundException, SubscriptionComplianceException {
        return createCompiler(context, context.getScriptLanguageExpressionProfile());
    }

    /** Creates the compiler with the libraries allowed by the given profile (not necessarily the applied one). */
    private CelCompiler createCompiler(ScriptExecutionContext context, ScriptLanguageExpressionProfile languageProfile)
            throws SecurityViolationException,
            SchemaException, ExpressionEvaluationException, CommunicationException, ConfigurationException,
            ObjectNotFoundException, SubscriptionComplianceException {
        CelCompilerBuilder builder = CelCompilerFactory.standardCelCompilerBuilder();
        builder.setOptions(celOptions);
        builder.setStandardMacros(CelStandardMacro.STANDARD_MACROS);
        builder.setTypeProvider(getTypeProvider());
        builder.addLibraries(midPointCelExtensionManager.getCompilerLibraries(languageProfile));
        addCompilerVariables(builder, context);
        addFunctionLibraryDeclarations(builder, context);
        builder.setResultType(determineResultType(context));
        return builder.build();
    }

    private void addCompilerVariables(CelCompilerBuilder builder, ScriptExecutionContext context)
            throws SchemaException, ExpressionEvaluationException, CommunicationException, SecurityViolationException,
            ConfigurationException, ObjectNotFoundException, SubscriptionComplianceException {
        Map<String, TypedValue<?>> variables = prepareScriptVariablesTypedValueMap(context);
        for (var varEntry : variables.entrySet()) {
            builder.addVar(varEntry.getKey(), CelTypeMapper.toCelNullableType(varEntry.getValue()));
        }
        // Variable nil mimics nil/null literal.
        // Stock null in CEL does not work well, as it has a special static type (SimpleType.NULL_TYPE).
        // This means that conditionals (e.g. cond ? 's' : null) fail to compile, due to type mismatch in the branches.
        // Defining nil as nullable dynamic type works around the problem.
        builder.addVar(ExpressionConstants.VAR_NIL, CelTypeMapper.NIL_TYPE);
        if (!variables.containsKey(ExpressionConstants.VAR_NOW)) {
            builder.addVar(ExpressionConstants.VAR_NOW, SimpleType.TIMESTAMP);
        }
    }

    private void addFunctionLibraryDeclarations(CelCompilerBuilder builder, ScriptExecutionContext context) throws ConfigurationException {
        for (FunctionLibraryBinding funcLibBinding : emptyIfNull(context.getFunctionLibraryBindings())) {
            if (funcLibBinding.getParsedLibrary() == null) {
                continue;
            }
            functionLibraryProcessor.addCompilerCustomLibraryDeclarations(builder, context, funcLibBinding);
        }
    }

    private CelTypeProvider getTypeProvider() {
        if (typeProvider == null) {
            typeProvider = createTypeProvider();
        }
        return typeProvider;
    }

    private CelTypeProvider createTypeProvider() {
        return new CelTypeMapper(getPrismContext());
    }

    private CelType determineResultType(ScriptExecutionContext context) {
        ItemDefinition<?> outputDefinition = context.getOutputDefinition();
        if (outputDefinition == null) {
            return SimpleType.ANY;
        }
        // Let's not be too smart here.
        // We could determine specific CEL type from outputDefinition, but we do not want to.
        // There are cases when the expression expects polystring, but the script produces string.
        // Setting polystring as a expected result type would cause an error in CEL compiler.
        // We do not want that.
        // We want the CEL script to produce whatever it produces, then we can use our heuristics to
        // convert it to correct type.
        // All we want to do is to indicate whether we are expecting scalar or list value.
        if (isSingleScalarResult(context)) {
            return SimpleType.ANY;
        } else {
            return ListType.create(SimpleType.ANY);
        }
    }

    private boolean isSingleScalarResult(ScriptExecutionContext context) {
        if (context.getSuggestedReturnType() == null) {
            return context.getOutputDefinition().isSingleValue();
        } else {
            return context.getSuggestedReturnType() == ScriptExpressionReturnTypeType.SCALAR;
        }
    }

    @Override
    protected Object executeScript(CelAbstractSyntaxTree compiledScript, ScriptExecutionContext context) throws Exception {

        CelRuntime runtime = getInterpreter(context);
        CelRuntime.Program program = runtime.createProgram(compiledScript);

        Map<String, ?> variables = prepareVariablesValueMap(context);
        Object resultObject;
        try {
            resultObject = program.eval(variables);
        } catch (CelException e) {
            throw processCelException(e);
        }
        if (resultObject instanceof CelUnknownSet) {
            // This means error
            throw new ExpressionEvaluationException("CEL expression evaluation error: "+resultObject);
        }

        // Can we return PrismValues? It was not the case for languages before MEL. But now we sometimes need that,
        // especially for "midpoint.selectIdentityItemValues". So this is a kind of (ugly) magic. The caller must somehow
        // cope with that. TODO re-think, see #12504.

        return CelTypeMapper.toJavaValue(resultObject);
    }

    @Override
    protected CelRuntime createInterpreter(ScriptExecutionContext context) throws ConfigurationException {
        // TODO: consider expression profiles?
        CelRuntimeBuilder builder = CelRuntimeFactory.standardCelRuntimeBuilder();
        builder.setOptions(celOptions);
        builder.addLibraries(midPointCelExtensionManager.getRuntimeLibraries(context.getScriptLanguageExpressionProfile()));
        builder.setRuntimeEquality(runtimeEquality);
        addFunctionLibraryImplementations(builder, context);
        return builder.build();
    }

    private void addFunctionLibraryImplementations(CelRuntimeBuilder builder, ScriptExecutionContext context) throws ConfigurationException {
        for (FunctionLibraryBinding funcLib : emptyIfNull(context.getFunctionLibraryBindings())) {
            FunctionLibrary parsedLibrary = funcLib.getParsedLibrary();
            if (parsedLibrary == null) {
                continue;
            }
            functionLibraryProcessor.addRuntimeCustomLibraryImplementations(builder, context, funcLib, parsedLibrary);
        }
    }

    private Map<String, ?> prepareVariablesValueMap(ScriptExecutionContext context)
            throws SchemaException, ExpressionEvaluationException, CommunicationException, SecurityViolationException,
            ConfigurationException, ObjectNotFoundException, SubscriptionComplianceException {
        final Map<String, Object> scriptVariableMap = new HashMap<>();
        prepareScriptVariablesMap(context, scriptVariableMap, CelTypeMapper::convertVariableValue);
        // Variable nil mimics nil/null literal.
        scriptVariableMap.put(ExpressionConstants.VAR_NIL, NullValue.NULL_VALUE);
        if (!scriptVariableMap.containsKey(ExpressionConstants.VAR_NOW)) {
            scriptVariableMap.put(ExpressionConstants.VAR_NOW, CelTypeMapper.toInstant(basicExpressionFunctions.currentDateTime()));
        }
        return scriptVariableMap;
    }

    private Exception processCelException(CelException e) {
        LOGGER.trace("Original CEL exception: {}", e.getMessage(), e);
        // We do NOT want to throw ExpressionEvaluationException here.
        // AbstractScriptExecutor is catching unknown exceptions and properly formatting them.
        // However, it assumes that all ExpressionEvaluationExceptions are already formatted.
        MelException melCause = ExceptionUtil.findCause(e, MelException.class);
        return Objects.requireNonNullElse(melCause, e);
    }

    @Override
    protected boolean isConsideredSafe() {
        return true;
    }
}
