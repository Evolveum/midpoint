/*
 * Copyright (c) 2026 Evolveum and contributors
 *
 * Licensed under the EUPL-1.2 or later.
 */
package com.evolveum.midpoint.model.common.expression.script.mel.extension;

import com.evolveum.midpoint.model.api.expr.MidpointFunctions;
import com.evolveum.midpoint.model.common.expression.functions.BasicExpressionFunctions;
import com.evolveum.midpoint.model.common.expression.functions.TimestampFormatUtil;
import com.evolveum.midpoint.model.common.expression.script.mel.CelTypeMapper;
import com.evolveum.midpoint.model.common.expression.script.mel.value.ContainerValueCelValue;
import com.evolveum.midpoint.model.common.expression.script.mel.value.ObjectDeltaOperationCelValue;
import com.evolveum.midpoint.model.common.expression.script.mel.value.PolyStringCelValue;
import com.evolveum.midpoint.model.common.expression.script.mel.value.ReferenceCelValue;
import com.evolveum.midpoint.prism.PrismContext;
import com.evolveum.midpoint.prism.binding.TypeSafeEnum;
import com.evolveum.midpoint.schema.DeltaConvertor;
import com.evolveum.midpoint.schema.ObjectDeltaOperation;
import com.evolveum.midpoint.schema.constants.MidPointConstants;
import com.evolveum.midpoint.schema.util.LocalizationUtil;
import com.evolveum.midpoint.schema.util.SchemaDisplayUtil;
import com.evolveum.midpoint.util.exception.CommonException;
import com.evolveum.midpoint.util.exception.SchemaException;
import com.evolveum.midpoint.util.logging.Trace;
import com.evolveum.midpoint.util.logging.TraceManager;

import com.evolveum.midpoint.xml.ns._public.common.common_3.ObjectDeltaOperationType;

import com.evolveum.midpoint.xml.ns._public.common.common_3.ResourceObjectSetType;

import com.google.common.collect.ImmutableSet;
import dev.cel.common.CelFunctionDecl;
import dev.cel.common.CelOverloadDecl;
import dev.cel.common.types.ListType;
import dev.cel.common.types.NullableType;
import dev.cel.common.types.SimpleType;
import dev.cel.common.values.NullValue;
import dev.cel.extensions.CelExtensionLibrary;
import dev.cel.runtime.CelFunctionBinding;
import dev.cel.runtime.CelFunctionOverload;
import dev.cel.runtime.NullabilityProperties;
import org.jetbrains.annotations.NotNull;

import javax.xml.namespace.QName;
import java.lang.reflect.InvocationTargetException;
import java.text.ParseException;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.util.*;

import static com.evolveum.midpoint.model.common.expression.script.mel.extension.CelMidPointExtensions.toJavaContainerable;

/**
 * Extensions for CEL compiler and runtime implementing formatting and parsing functions.
 *
 * @author Radovan Semancik
 */
public class CelFormatExtensions extends AbstractMidPointCelExtensions {

    private static final Trace LOGGER = TraceManager.getTrace(CelFormatExtensions.class);

    private static final String FUNCTION_NAME_PREFIX = MidPointConstants.MEL_EXTENSION_FORMAT_NAME;
    private static final String FUNCTION_NAME_PREFIX_DOT = FUNCTION_NAME_PREFIX+".";

    private final BasicExpressionFunctions basicExpressionFunctions;
    private final MidpointFunctions midpointExpressionFunctions;

    private static final String REPORT_UTILS_CLASS_NAME = "com.evolveum.midpoint.report.impl.ReportUtils";

    public CelFormatExtensions(BasicExpressionFunctions basicExpressionFunctions, MidpointFunctions midpointExpressionFunctions) {
        this.basicExpressionFunctions = basicExpressionFunctions;
        this.midpointExpressionFunctions = midpointExpressionFunctions;
        initialize();
    }

    @Override
    protected ImmutableSet<Function> initializeFunctions() {
        Set<Function> functions = new HashSet<>(
            ImmutableSet.of(

                // format.concatName
                new Function(
                        CelFunctionDecl.newFunctionDeclaration(
                                FUNCTION_NAME_PREFIX_DOT + "concatName",
                                CelOverloadDecl.newGlobalOverload(
                                        FUNCTION_NAME_PREFIX + "_concatName",
                                        "Concatenates a user-friendly name from the list of provided components.",
                                        SimpleType.STRING,
                                        ListType.create(SimpleType.ANY))),
                        CelFunctionBinding.from(FUNCTION_NAME_PREFIX + "_concatName", List.class,
                                this::concatName)

                ),

                // format.reference
                new Function(
                        CelFunctionDecl.newFunctionDeclaration(
                                FUNCTION_NAME_PREFIX_DOT + "reference",
                                CelOverloadDecl.newGlobalOverload(
                                        FUNCTION_NAME_PREFIX + "_reference",
                                        "Formats an object reference for display.",
                                        SimpleType.STRING,
                                        NullableType.create(ReferenceCelValue.CEL_TYPE))),
                        CelFunctionBinding.from(FUNCTION_NAME_PREFIX + "_reference", Object.class,
                                CelFormatExtensions::formatReference,
                                NullabilityProperties.NULLABLE)),

                // format.certificationOutcome
                new Function(
                        CelFunctionDecl.newFunctionDeclaration(
                                FUNCTION_NAME_PREFIX_DOT + "certificationOutcome",
                                CelOverloadDecl.newGlobalOverload(
                                        FUNCTION_NAME_PREFIX + "_certificationOutcome",
                                        "Formats a certification outcome URI for display.",
                                        SimpleType.STRING,
                                        NullableType.create(SimpleType.STRING))),
                        CelFunctionBinding.from(FUNCTION_NAME_PREFIX + "_certificationOutcome", Object.class,
                                CelFormatExtensions::formatCertificationOutcome,
                                NullabilityProperties.NULLABLE)),

                // format.enumLabel
                new Function(
                        CelFunctionDecl.newFunctionDeclaration(
                                FUNCTION_NAME_PREFIX_DOT + "enumLabel",
                                CelOverloadDecl.newGlobalOverload(
                                        FUNCTION_NAME_PREFIX + "_enumLabel",
                                        "Returns display label of a schema enumeration value, "
                                                + "e.g. format.enumLabel('ShadowKindType', 'account') returns 'Account'. "
                                                + "If no label is found, the value itself is returned. "
                                                + "Returns null if the value is null.",
                                        SimpleType.STRING,
                                        SimpleType.STRING, NullableType.create(SimpleType.STRING))),
                        CelFunctionBinding.from(FUNCTION_NAME_PREFIX + "_enumLabel", String.class, Object.class,
                                CelFormatExtensions::formatEnumLabel,
                                NullabilityProperties.NULLABLE)),

                // DateTime functions:

                // format.formatDateTime
                // Java-like function, compatible with original midPoint 3.x BasicExpressionFunctions
                new Function(
                        CelFunctionDecl.newFunctionDeclaration(
                                FUNCTION_NAME_PREFIX_DOT + "formatDateTime",
                                CelOverloadDecl.newGlobalOverload(
                                        FUNCTION_NAME_PREFIX + "_formatDateTime",
                                        "Formats provided timestamp to string, using a format template specified in Java SimpleDateFormat notation.",
                                        SimpleType.STRING,
                                        SimpleType.TIMESTAMP, SimpleType.STRING)),
                        CelFunctionBinding.from(FUNCTION_NAME_PREFIX + "_formatDateTime", Instant.class, String.class,
                                this::formatDateTime)

                ),

                // timestamp.formatDateTime
                // Java-like function, compatible with original midPoint 3.x BasicExpressionFunctions
                new Function(
                        CelFunctionDecl.newFunctionDeclaration(
                                "formatDateTime",
                                CelOverloadDecl.newMemberOverload(
                                        "timestamp_" + FUNCTION_NAME_PREFIX + "_formatDateTime",
                                        "Formats provided timestamp to string, using a format template specified in Java SimpleDateFormat notation.",
                                        SimpleType.STRING,
                                        SimpleType.TIMESTAMP, SimpleType.STRING)),
                        CelFunctionBinding.from("timestamp_" + FUNCTION_NAME_PREFIX + "_formatDateTime",
                                Instant.class, String.class, this::formatDateTime)

                ),

                // format.parseDateTime
                // Java-like function, compatible with original midPoint 3.x BasicExpressionFunctions
                new Function(
                        CelFunctionDecl.newFunctionDeclaration(
                                FUNCTION_NAME_PREFIX_DOT + "parseDateTime",
                                CelOverloadDecl.newGlobalOverload(
                                        FUNCTION_NAME_PREFIX + "_parseDateTime",
                                        "Parses provided string to timestamp, using a format template specified in Java SimpleDateFormat notation.",
                                        SimpleType.TIMESTAMP,
                                        SimpleType.STRING, SimpleType.STRING)),
                        CelFunctionBinding.from(FUNCTION_NAME_PREFIX + "_parseDateTime", String.class, String.class,
                                this::parseDateTime)

                ),

                // str.parseDateTime
                // Java-like function, compatible with original midPoint 3.x BasicExpressionFunctions
                new Function(
                        CelFunctionDecl.newFunctionDeclaration(
                                "parseDateTime",
                                CelOverloadDecl.newMemberOverload(
                                        "string_" + FUNCTION_NAME_PREFIX + "_parseDateTime",
                                        "Parses provided string to timestamp, using a format template specified in Java SimpleDateFormat notation.",
                                        SimpleType.TIMESTAMP,
                                        SimpleType.STRING, SimpleType.STRING)),
                        CelFunctionBinding.from("string_" + FUNCTION_NAME_PREFIX + "_parseDateTime",
                                String.class, String.class, this::parseDateTime)

                ),

                // format.strftime
                // POSIX-like function, compatible with other CEL implementations and UNIX world
                new Function(
                        CelFunctionDecl.newFunctionDeclaration(
                                FUNCTION_NAME_PREFIX_DOT + "strftime",
                                CelOverloadDecl.newGlobalOverload(
                                        FUNCTION_NAME_PREFIX + "_strftime",
                                        "Formats provided timestamp to string, using a format template specified in POSIX notation.",
                                        SimpleType.STRING,
                                        SimpleType.TIMESTAMP, SimpleType.STRING)),
                        CelFunctionBinding.from(FUNCTION_NAME_PREFIX + "_strftime", Instant.class, String.class,
                                this::strftime)

                ),

                // timestamp.strftime
                // POSIX-like function, compatible with other CEL implementations and UNIX world
                new Function(
                        CelFunctionDecl.newFunctionDeclaration(
                                "strftime",
                                CelOverloadDecl.newMemberOverload(
                                        "timestamp_" + FUNCTION_NAME_PREFIX + "_strftime",
                                        "Formats provided timestamp to string, using a format template specified in POSIX notation.",
                                        SimpleType.STRING,
                                        SimpleType.TIMESTAMP, SimpleType.STRING)),
                        CelFunctionBinding.from("timestamp_" + FUNCTION_NAME_PREFIX + "_strftime",
                                Instant.class, String.class, this::strftime)

                ),

                // format.strptime
                // POSIX-like function, compatible with other CEL implementations and UNIX world
                new Function(
                        CelFunctionDecl.newFunctionDeclaration(
                                FUNCTION_NAME_PREFIX_DOT + "strptime",
                                CelOverloadDecl.newGlobalOverload(
                                        FUNCTION_NAME_PREFIX + "_strptime",
                                        "Parses provided string to timestamp, using a format template specified in POSIX notation.",
                                        SimpleType.TIMESTAMP,
                                        SimpleType.STRING, SimpleType.STRING)),
                        CelFunctionBinding.from(FUNCTION_NAME_PREFIX + "_strptime", String.class, String.class,
                                this::strptime)

                ),

                // str.parseDateTime
                // POSIX-like function, compatible with other CEL implementations and UNIX world
                new Function(
                        CelFunctionDecl.newFunctionDeclaration(
                                "strptime",
                                CelOverloadDecl.newMemberOverload(
                                        "string_" + FUNCTION_NAME_PREFIX + "_strptime",
                                        "Parses provided string to timestamp, using a format template specified in POSIX notation.",
                                        SimpleType.TIMESTAMP,
                                        SimpleType.STRING, SimpleType.STRING)),
                        CelFunctionBinding.from("string_" + FUNCTION_NAME_PREFIX + "_strptime",
                                String.class, String.class, this::strptime)

                ),

                // format.formatAuditDelta (multivalued input) - TEMPORARY/EXPERIMENTAL METHOD, to be reconsidered (#12788)
                new Function(
                        CelFunctionDecl.newFunctionDeclaration(
                                FUNCTION_NAME_PREFIX_DOT + "formatAuditDelta",
                                CelOverloadDecl.newGlobalOverload(
                                        FUNCTION_NAME_PREFIX + "_formatAuditDelta",
                                        "Formats deltas for audit.",
                                        ListType.create(SimpleType.STRING),
                                        ListType.create(ObjectDeltaOperationCelValue.CEL_TYPE))),
                        CelFunctionBinding.from(FUNCTION_NAME_PREFIX + "_formatAuditDelta",
                                List.class, this::formatAuditDelta,
                                NullabilityProperties.NULLABLE_EMPTY_LIST)
                ),

                // format.formatAuditDelta (single-valued input) - TEMPORARY/EXPERIMENTAL METHOD, to be reconsidered (#12788)
                new Function(
                        CelFunctionDecl.newFunctionDeclaration(
                                FUNCTION_NAME_PREFIX_DOT + "formatAuditDelta",
                                CelOverloadDecl.newGlobalOverload(
                                        FUNCTION_NAME_PREFIX + "_formatAuditDelta_single",
                                        "Formats a delta for audit.",
                                        ListType.create(SimpleType.STRING),
                                        NullableType.create(ObjectDeltaOperationCelValue.CEL_TYPE))),
                        CelFunctionBinding.from(FUNCTION_NAME_PREFIX + "_formatAuditDelta_single",
                                ObjectDeltaOperationCelValue.class, this::formatAuditDeltaSingle,
                                NullabilityProperties.NULLABLE_EMPTY_LIST)
                ),

                // format.defaultNameForResourceRelatedTask(taskTypeName, resourceObjectSet) - TEMPORARY/EXPERIMENTAL, needs a new home
                new Function(
                        CelFunctionDecl.newFunctionDeclaration(
                                FUNCTION_NAME_PREFIX_DOT + "defaultNameForResourceRelatedTask",
                                CelOverloadDecl.newGlobalOverload(
                                        FUNCTION_NAME_PREFIX + "_defaultNameForResourceRelatedTask",
                                        "Determines the default name for a task that executes an operation against given resource, like import or reconciliation.",
                                        SimpleType.STRING,
                                        SimpleType.STRING, NullableType.create(ContainerValueCelValue.CEL_TYPE))),
                        CelFunctionBinding.from(FUNCTION_NAME_PREFIX + "_defaultNameForResourceRelatedTask",
                                String.class, Object.class,
                                this::getDefaultNameForResourceRelatedTask,
                                NullabilityProperties.NULLABLE)
                ),

                // format.translateKeyInCurrentLocale(key) - TEMPORARY/EXPERIMENTAL, needs a new home
                new Function(
                        CelFunctionDecl.newFunctionDeclaration(
                                FUNCTION_NAME_PREFIX_DOT + "translateKeyInCurrentLocale",
                                CelOverloadDecl.newGlobalOverload(
                                        FUNCTION_NAME_PREFIX + "_translateKeyInCurrentLocale",
                                        "Translates message key in user's current locale.",
                                        SimpleType.STRING,
                                        SimpleType.STRING)),
                        CelFunctionBinding.from(FUNCTION_NAME_PREFIX + "_translateKeyInCurrentLocale",
                                String.class,
                                key -> midpointExpressionFunctions.translateKeyInCurrentLocale(key))
                )
        ));

        functions.addAll(functionsParseName("parseGivenName", this::parseGivenName));
        functions.addAll(functionsParseName("parseFamilyName", this::parseFamilyName));
        functions.addAll(functionsParseName("parseAdditionalName", this::parseAdditionalName));
        functions.addAll(functionsParseName("parseNickName", this::parseNickName));
        functions.addAll(functionsParseName("parseHonorificPrefix", this::parseHonorificPrefix));
        functions.addAll(functionsParseName("parseHonorificSuffix", this::parseHonorificSuffix));

        return ImmutableSet.copyOf(functions);
    }

    private Collection<? extends Function> functionsParseName(String functionName, CelFunctionOverload.Unary<Object> method) {
        return ImmutableSet.of(
                // format.parse*Name
                new Function(
                        CelFunctionDecl.newFunctionDeclaration(
                                FUNCTION_NAME_PREFIX_DOT + functionName,
                                CelOverloadDecl.newGlobalOverload(
                                        FUNCTION_NAME_PREFIX + "_" + functionName,
                                        "Parses a component of person's full name.",
                                        SimpleType.STRING,
                                        SimpleType.ANY)),
                        CelFunctionBinding.from(FUNCTION_NAME_PREFIX + "_" + functionName, Object.class,
                                method)

                ),

                // str.parse*Name
                new Function(
                        CelFunctionDecl.newFunctionDeclaration(
                                functionName,
                                CelOverloadDecl.newMemberOverload(
                                        "string_" + FUNCTION_NAME_PREFIX + "_" + functionName,
                                        "Parses a component of person's full name.",
                                        SimpleType.STRING,
                                        SimpleType.ANY)),
                        CelFunctionBinding.from("string_" + FUNCTION_NAME_PREFIX + "_" + functionName, String.class,
                                s -> method.apply((Object)s))

                ),

                // polystring.parse*Name
                new Function(
                        CelFunctionDecl.newFunctionDeclaration(
                                functionName,
                                CelOverloadDecl.newMemberOverload(
                                        "polystring_" + FUNCTION_NAME_PREFIX + "_" + functionName,
                                        "Parses a component of person's full name.",
                                        PolyStringCelValue.CEL_TYPE,
                                        SimpleType.ANY)),
                        CelFunctionBinding.from("polystring_" + FUNCTION_NAME_PREFIX + "_" + functionName, PolyStringCelValue.class,
                                s -> method.apply((Object)s))

                )

            );
    }


    private static final class Library implements CelExtensionLibrary<CelFormatExtensions> {
        private final CelFormatExtensions version0;

        private Library(BasicExpressionFunctions basicExpressionFunctions, MidpointFunctions midpointExpressionFunctions) {
            version0 = new CelFormatExtensions(basicExpressionFunctions, midpointExpressionFunctions);
        }

        @Override
        public String name() {
            return FUNCTION_NAME_PREFIX;
        }

        @Override
        public ImmutableSet<CelFormatExtensions> versions() {
            return ImmutableSet.of(version0);
        }
    }

    public static CelExtensionLibrary<CelFormatExtensions> library(
            BasicExpressionFunctions basicExpressionFunctions, MidpointFunctions midpointExpressionFunctions) {
        return new Library(basicExpressionFunctions, midpointExpressionFunctions);
    }

    @Override
    public int version() {
        return 0;
    }

    @NotNull
    private String formatDateTime(@NotNull Instant instant, @NotNull String format) {
        return basicExpressionFunctions.formatDateTime(format, CelTypeMapper.toMillis(instant));
    }

    private Instant parseDateTime(@NotNull String stringDate, @NotNull String format) {
        try {
            return CelTypeMapper.toInstant(basicExpressionFunctions.parseDateTime(format, stringDate));
        } catch (ParseException e) {
            throw createException(e);
        }
    }

    private String strftime(@NotNull Instant instant, @NotNull String posixFormat) {
        return TimestampFormatUtil.strftime(instant, posixFormat);
    }

    private Instant strptime(@NotNull String stringDate, @NotNull String posixFormat) {
        ZonedDateTime zdt = TimestampFormatUtil.strptime(stringDate, posixFormat);
        return zdt.toInstant();
    }

    public String concatName(List<Object> args) {
        return basicExpressionFunctions.concatName(CelTypeMapper.toJavaValues(args.toArray()));
    }

    private static String formatReference(Object reference) {
        if (isCelNull(reference)) {
            return SchemaDisplayUtil.formatReference(null);
        }
        return SchemaDisplayUtil.formatReference(
                ((ReferenceCelValue) reference).getObjectReferenceValue().asReferencable());
    }

    private static String formatCertificationOutcome(Object outcome) {
        return SchemaDisplayUtil.formatCertificationOutcome(
                isCelNull(outcome) ? null : (String) outcome,
                false);
    }

    /**
     * Returns display label of a schema enumeration value, using the enum localization key
     * (e.g. `SimulationMetricAggregationFunctionType.SELECTION_TOTAL_VALUE` for `selectionTotalValue`).
     * Returns the value itself if the type or the value is not known, or if there is no label for it.
     */
    private static Object formatEnumLabel(String typeName, Object value) {
        if (isCelNull(value)) {
            return NullValue.NULL_VALUE;
        }
        String stringValue = value instanceof TypeSafeEnum tse ? tse.value() : value.toString();
        Class<?> enumClass = PrismContext.get().getSchemaRegistry().determineCompileTimeClass(new QName(typeName));
        if (enumClass == null || !enumClass.isEnum() || !TypeSafeEnum.class.isAssignableFrom(enumClass)) {
            return stringValue;
        }
        for (Object constant : enumClass.getEnumConstants()) {
            if (stringValue.equals(((TypeSafeEnum) constant).value())) {
                return SchemaDisplayUtil.getPropertyString(
                        LocalizationUtil.createKeyForEnum((Enum<?>) constant), stringValue);
            }
        }
        return stringValue;
    }

    public String parseGivenName(Object fullName) {
        return basicExpressionFunctions.parseGivenName(CelTypeMapper.toJavaValue(fullName));
    }

    public String parseFamilyName(Object fullName) {
        return basicExpressionFunctions.parseFamilyName(CelTypeMapper.toJavaValue(fullName));
    }

    public String parseAdditionalName(Object fullName) {
        return basicExpressionFunctions.parseAdditionalName(CelTypeMapper.toJavaValue(fullName));
    }

    public String parseNickName(Object fullName) {
        return basicExpressionFunctions.parseNickName(CelTypeMapper.toJavaValue(fullName));
    }

    public String parseHonorificPrefix(Object fullName) {
        return basicExpressionFunctions.parseHonorificPrefix(CelTypeMapper.toJavaValue(fullName));
    }

    public String parseHonorificSuffix(Object fullName) {
        return basicExpressionFunctions.parseHonorificSuffix(CelTypeMapper.toJavaValue(fullName));
    }

    /**
     * Formats an audit delta for report output, preserving support for unknown item types.
     *
     * Used by {@code 016-object-collection-audit}.
     */
    private List<Object> formatAuditDeltaSingle(ObjectDeltaOperationCelValue input) {
        try {
            return CelTypeMapper.toCelValues(
                    formatAuditDeltaInternal(Collections.singletonList(input.getJavaValue())));
        } catch (SchemaException e) {
            throw createException(e);
        }
    }

    /** Multi-valued variant of {@link #formatAuditDeltaSingle(ObjectDeltaOperationCelValue)}. */
    private List<Object> formatAuditDelta(List<Object> input) {
        try {
            //noinspection unchecked
            return CelTypeMapper.toCelValues(
                    formatAuditDeltaInternal((List<ObjectDeltaOperationType>) CelTypeMapper.toJavaValues(input)));
        } catch (SchemaException e) {
            throw createException(e);
        }
    }

    private static List<String> formatAuditDeltaInternal(List<ObjectDeltaOperationType> input) throws SchemaException {

        var formatted = new ArrayList<String>(input.size());

        for (ObjectDeltaOperationType deltaType : input) {
            var delta = DeltaConvertor.createObjectDeltaOperation(deltaType, true);
            formatted.add(printAuditDelta(delta));
        }

        return formatted;
    }

    /**
     * UGLY HACK. We don't have enough time to move all this formatting-for-report machinery to lower layers, as there is
     * quite a lot of code involved. To be resolved in 4.12 - see #12788.
     */
    private static String printAuditDelta(ObjectDeltaOperation<?> delta) {
        try {
            Class<?> reportUtils = Class.forName(REPORT_UTILS_CLASS_NAME);
            return (String) reportUtils
                    .getMethod("printDelta", ObjectDeltaOperation.class)
                    .invoke(null, delta);
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause();
            if (cause instanceof RuntimeException runtimeException) {
                throw runtimeException;
            } else if (cause instanceof Error error) {
                throw error;
            }
            throw new IllegalStateException("Couldn't format audit delta", cause);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Couldn't access the report delta formatter", e);
        }
    }

    private String getDefaultNameForResourceRelatedTask(String taskTypeName, Object set) {
        try {
            @SuppressWarnings("unchecked")
            ResourceObjectSetType javaSet = isCelNull(set)
                    ? null : toJavaContainerable((ContainerValueCelValue<ResourceObjectSetType>) set);
            return midpointExpressionFunctions.getDefaultNameForResourceRelatedTask(taskTypeName, javaSet);
        } catch (CommonException e) {
            throw createException(e);
        }
    }
}
