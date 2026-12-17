/*
 * Copyright (c) 2010-2026 Evolveum and contributors
 *
 * Licensed under the EUPL-1.2 or later.
 */

package com.evolveum.midpoint.model.common.expression.script;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.*;
import java.util.function.Function;

import com.evolveum.midpoint.common.Clock;
import com.evolveum.midpoint.model.api.expr.MidpointFunctions;
import com.evolveum.midpoint.model.common.expression.ExpressionTestUtil;
import com.evolveum.midpoint.model.common.expression.functions.BasicExpressionFunctions;
import com.evolveum.midpoint.model.common.expression.functions.FunctionLibrary;
import com.evolveum.midpoint.model.common.expression.functions.FunctionLibraryBinding;
import com.evolveum.midpoint.model.common.expression.functions.FunctionLibraryUtil;
import com.evolveum.midpoint.model.common.expression.functions.LogExpressionFunctions;
import com.evolveum.midpoint.model.common.expression.script.mel.CelTypeMapper;
import com.evolveum.midpoint.model.common.expression.script.mel.FunctionLibraryProcessor;
import com.evolveum.midpoint.model.common.expression.script.mel.MelScriptExecutor;
import com.evolveum.midpoint.model.common.expression.script.mel.value.ContainerValueCelValue;
import com.evolveum.midpoint.model.common.expression.script.mel.value.ReferenceCelValue;

import com.evolveum.midpoint.prism.*;

import com.evolveum.midpoint.prism.delta.ChangeType;
import com.evolveum.midpoint.prism.delta.ObjectDelta;
import com.evolveum.midpoint.prism.path.IdItemPathSegment;
import com.evolveum.midpoint.prism.path.ItemPath;
import com.evolveum.midpoint.prism.polystring.PolyString;
import com.evolveum.midpoint.prism.xml.XmlTypeConverter;
import com.evolveum.midpoint.schema.DeltaConvertor;
import com.evolveum.midpoint.schema.constants.ExpressionConstants;
import com.evolveum.midpoint.schema.constants.SchemaConstants;
import com.evolveum.midpoint.schema.internals.InternalMonitor;
import com.evolveum.midpoint.schema.result.OperationResult;
import com.evolveum.midpoint.schema.util.MiscSchemaUtil;
import com.evolveum.midpoint.test.util.LogfileTestTailer;
import com.evolveum.midpoint.test.util.TestUtil;
import com.evolveum.midpoint.util.DOMUtil;
import com.evolveum.midpoint.util.QNameUtil;
import com.evolveum.midpoint.util.exception.*;
import com.evolveum.midpoint.xml.ns._public.common.audit_3.AuditEventRecordType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.*;

import com.evolveum.prism.xml.ns._public.types_3.ItemPathType;
import com.evolveum.prism.xml.ns._public.types_3.ProtectedStringType;

import com.google.common.collect.ImmutableList;
import dev.cel.common.types.SimpleType;
import dev.cel.compiler.CelCompilerFactory;
import org.jetbrains.annotations.Nullable;
import org.testng.AssertJUnit;
import org.testng.annotations.Test;

import com.evolveum.midpoint.prism.crypto.Protector;
import com.evolveum.midpoint.schema.expression.VariablesMap;
import com.evolveum.prism.xml.ns._public.types_3.PolyStringType;

import javax.xml.datatype.XMLGregorianCalendar;
import javax.xml.namespace.QName;

import static com.evolveum.midpoint.prism.util.PrismTestUtil.createPolyStringType;

import static com.evolveum.midpoint.schema.constants.SchemaConstants.NS_C;

import static org.assertj.core.api.Assertions.assertThat;
import static org.testng.AssertJUnit.*;

/**
 * @author Radovan Semancik
 */
public class TestMelExpressions extends AbstractScriptTest {

    private static final String FULL_NAME_RS = "Ing. Radovan \"Gildir\" Semančík, PhD.";

    private static MidpointFunctions createMidpointFunctions(
            IdentityValueSelector selector) {

        return (MidpointFunctions) Proxy.newProxyInstance(
                MidpointFunctions.class.getClassLoader(),
                new Class<?>[] { MidpointFunctions.class },
                (proxy, method, args) -> {
                    if (method.getName().equals("selectIdentityItemValues")
                            && method.getParameterCount() == 3) {
                        //noinspection unchecked
                        return selector.select(
                                (Collection<FocusIdentityType>) args[0],
                                (FocusIdentitySourceType) args[1],
                                (ItemPath) args[2]);
                    }

                    if (method.getDeclaringClass() == Object.class) {
                        return switch (method.getName()) {
                            case "toString" -> "MidpointFunctions test proxy";
                            case "hashCode" -> System.identityHashCode(proxy);
                            case "equals" -> proxy == args[0];
                            default -> throw new AssertionError(
                                    "Unexpected Object method: " + method);
                        };
                    }

                    throw new AssertionError(
                            "Unexpected MidpointFunctions call: " + method);
                });
    }


    @Override
    protected ScriptExecutor createExecutor(PrismContext prismContext, Protector protector, Clock clock, boolean restrictedMode) {
        return createExecutor(prismContext, protector, clock, restrictedMode, null);
    }

    private ScriptExecutor createExecutor(PrismContext prismContext, Protector protector, Clock clock, boolean restrictedMode, MidpointFunctions midpointFunctions) {
        FunctionLibraryBinding basicFunctionLibraryBinding = FunctionLibraryUtil.createBasicFunctionLibraryBinding(prismContext, protector, clock);
        return new MelScriptExecutor(prismContext, protector, localizationService,
                ExpressionTestUtil.testingExpressionsConfiguration(restrictedMode),
                (BasicExpressionFunctions) basicFunctionLibraryBinding.getImplementation(),
                midpointFunctions, null);
    }

    @Override
    protected File getTestDir() {
        return new File(BASE_TEST_DIR, "mel");
    }

    @Test
    public void testContainerQNameToCelTypeMapping() {
        assertSame(
                ContainerValueCelValue.CEL_TYPE,
                CelTypeMapper.toCelType(AssignmentType.COMPLEX_TYPE));
    }

    @Test
    public void testReferenceQNameToCelTypeMapping() {
        assertSame(
                ReferenceCelValue.CEL_TYPE,
                CelTypeMapper.toCelType(ObjectReferenceType.COMPLEX_TYPE));
    }

    @Test
    public void testComplexQNameToCelTypeMapping() {
        assertSame(
                SimpleType.DYN,
                CelTypeMapper.toCelType(SingleLocalizableMessageType.COMPLEX_TYPE));
    }

    @Test
    public void testCompileWithUnusedCustomFunctionReturningContainer() throws Exception {
        var library = FunctionLibrary.of(
                new FunctionLibraryType()
                        .oid("20f8468d-737d-4a81-a0d4-765d70dcec6a")
                        .name("testLibrary")
                        .function(
                                new ExpressionType()
                                        .name("unused")
                                        .returnType(AssignmentType.COMPLEX_TYPE)
                                        .returnMultiplicity(ExpressionReturnMultiplicityType.SINGLE)));
        var binding = new FunctionLibraryBinding("testLibrary", new Object(), library);
        var builder = CelCompilerFactory.standardCelCompilerBuilder();
        builder.setTypeProvider(new CelTypeMapper(prismContext));
        new FunctionLibraryProcessor().addCompilerCustomLibraryDeclarations(builder, null, binding);

        var validationResult = builder.build().compile("true", getTestName());

        assertFalse(validationResult.getErrorString(), validationResult.hasError());
    }

    @FunctionalInterface
    private interface IdentityValueSelector {

        Collection<PrismValue> select(
                Collection<FocusIdentityType> identities,
                FocusIdentitySourceType source,
                ItemPath itemPath);
    }

    @Test
    public void testSelectIdentityItemValues() throws Exception {
        var firstIdentity = new FocusIdentityType().source(new FocusIdentitySourceType().tag("first"));
        var secondIdentity = new FocusIdentityType().source(new FocusIdentitySourceType().tag("second"));
        var authoritativeSource = new FocusIdentitySourceType().tag("second");

        PrismPropertyValue<Object> firstValue = prismContext.itemFactory().createPropertyValue((Object) "first value");
        PrismPropertyValue<Object> secondValue = prismContext.itemFactory().createPropertyValue((Object) "second value");
        firstValue.setUserData("marker", "preserved");

        IdentityValueSelector selector = (identities, source, path) -> {
            assertTrue("Wrong item path", path.equivalent(UserType.F_FAMILY_NAME));

            if (identities.isEmpty()) {
                assertNull("Null source should be preserved", source);
                return List.of();
            }

            assertEquals("Wrong number of identities", 2, identities.size());
            assertEquals("Wrong first identity", "first", identities.iterator().next().getSource().getTag());

            if (source == null) {
                return new HashSet<>(List.of(firstValue, firstValue, secondValue));
            }

            assertEquals("Wrong authoritative source", "second", source.getTag());

            return List.of(secondValue);
        };

        var midpointFunctions = createMidpointFunctions(selector);
        var testExecutor = createExecutor(
                prismContext,
                protector,
                clock,
                true,
                midpointFunctions);

        scriptFactory.replaceExecutor(testExecutor);

        try {
            var emptyValues = executeIdentityItemSelection(null, null);
            assertTrue("Expected no selected values", emptyValues.isEmpty());

            var allValues = executeIdentityItemSelection(List.of(firstIdentity, secondIdentity), null);

            assertEquals("Wrong number of returned values", 2, allValues.size());
            assertTrue("First PrismValue instance was not preserved",
                    allValues.stream().anyMatch(value -> value == firstValue));
            assertTrue("Second PrismValue instance was not preserved",
                    allValues.stream().anyMatch(value -> value == secondValue));

            var returnedFirstValue = allValues.stream()
                    .filter(value -> value == firstValue)
                    .findFirst()
                    .orElseThrow();

            assertEquals("PrismValue metadata was not preserved",
                    "preserved", returnedFirstValue.getUserData("marker"));

            var selectedValues = executeIdentityItemSelection(
                    List.of(firstIdentity, secondIdentity),
                    authoritativeSource);

            assertEquals("Wrong number of selected values", 1, selectedValues.size());
            assertSame("Selected PrismValue instance was not preserved",
                    secondValue, selectedValues.get(0));
        } finally {
            switchToUnrestrictedMode();
        }
    }

    private List<PrismPropertyValue<Object>> executeIdentityItemSelection(Collection<FocusIdentityType> identities,
            FocusIdentitySourceType source) throws Exception {

        return executeScript(
                parseScriptType("expression-select-identity-item-values.xml"),
                null,
                createVariables(
                        "identity", identities, FocusIdentityType.class,
                        "defaultAuthoritativeSource", source, FocusIdentitySourceType.class),
                getTestName(),
                createOperationResult());
    }

    @Test
    public void testDefaultAuthoritativeSourceFromIdentity() throws Exception {
        var userDefinition = prismContext.getSchemaRegistry().findObjectDefinitionByCompileTimeClass(UserType.class);
        PrismContainerDefinition<FocusIdentityType> identityDefinition =
                userDefinition.findContainerDefinition(SchemaConstants.PATH_FOCUS_IDENTITY);
        PrismContainer<FocusIdentityType> identity = identityDefinition.instantiate();
        identity.add(new FocusIdentityType()
                .source(new FocusIdentitySourceType().tag("first"))
                .asPrismContainerValue());

        ItemDefinition<?> outputDefinition =
                userDefinition.findItemDefinition(SchemaConstants.PATH_FOCUS_DEFAULT_AUTHORITATIVE_SOURCE);

        List<? extends PrismValue> values = executeScript(
                parseScriptType("expression-default-authoritative-source.xml"),
                outputDefinition,
                createVariables("identity", identity, identityDefinition),
                getTestName(),
                createOperationResult());

        assertEquals("Wrong number of returned values", 1, values.size());
        var source = (FocusIdentitySourceType) ((PrismContainerValue<?>) values.get(0)).asContainerable();
        assertEquals("Wrong source tag", "first", source.getTag());
    }

    @Test
    public void testReferenceValueMetadata() throws Exception {
        var definition = prismContext.getSchemaRegistry()
                .findObjectDefinitionByCompileTimeClass(UserType.class)
                .findReferenceDefinition(UserType.F_ROLE_MEMBERSHIP_REF);
        var referenceWithoutMetadata = new ObjectReferenceType()
                .oid("00000000-0000-0000-0000-000000000000")
                .type(RoleType.COMPLEX_TYPE)
                .asReferenceValue();
        var referenceValue = new ObjectReferenceType()
                .oid("00000000-0000-0000-0000-000000000001")
                .type(RoleType.COMPLEX_TYPE)
                .asReferenceValue();
        var reference = definition.instantiate();
        reference.add(referenceValue);
        referenceValue.getValueMetadata().addMetadataValue(
                new ValueMetadataType()
                        .storage(new StorageMetadataType().createChannel("first"))
                        .asPrismContainerValue());
        referenceValue.getValueMetadata().addMetadataValue(
                new ValueMetadataType()
                        .storage(new StorageMetadataType().createChannel("second"))
                        .asPrismContainerValue());

        switchToRestrictedMode();
        try {
            assertThat(referenceWithoutMetadata.getValueMetadataIfExists()).isNull();
            executeAndAssertStringScalarExpression(
                    "expression-reference-value-metadata.xml",
                    createVariables("input", referenceWithoutMetadata, definition),
                    "");
            assertThat(referenceWithoutMetadata.getValueMetadataIfExists()).isNull();
            executeAndAssertStringScalarExpression(
                    "expression-reference-value-metadata.xml",
                    createVariables("input", referenceValue, definition),
                    "first,second");
            executeAndAssertStringScalarExpression(
                    "expression-reference-value-metadata.xml",
                    createVariables("input", null, definition),
                    "");
        } finally {
            switchToUnrestrictedMode();
        }
    }


    @Test
    public void testContainerValueMetadata() throws Exception {
        var definition = prismContext.getSchemaRegistry().findContainerDefinitionByType(AssignmentType.COMPLEX_TYPE);

        var assignmentWithoutMetadata = new AssignmentType();
        var assignmentWithOneMetadataValue = new AssignmentType();
        assignmentWithOneMetadataValue.asPrismContainerValue().getValueMetadata().addMetadataValue(
                new ValueMetadataType()
                        .storage(new StorageMetadataType().createChannel("first"))
                        .asPrismContainerValue());

        var assignmentWithTwoMetadataValues = assignmentWithOneMetadataValue.clone();
        assignmentWithTwoMetadataValues.asPrismContainerValue().getValueMetadata().addMetadataValue(
                new ValueMetadataType()
                        .storage(new StorageMetadataType().createChannel("second"))
                        .asPrismContainerValue());

        executeAndAssertStringScalarExpression(
                "expression-container-value-metadata.xml",
                createVariables("input", assignmentWithoutMetadata, definition),
                "");

        executeAndAssertStringScalarExpression(
                "expression-container-value-metadata.xml",
                createVariables("input", assignmentWithOneMetadataValue, definition),
                "first");

        executeAndAssertStringScalarExpression(
                "expression-container-value-metadata.xml",
                createVariables("input", assignmentWithTwoMetadataValues, definition),
                "first,second");

        executeAndAssertStringScalarExpression(
                "expression-container-value-metadata.xml",
                createVariables("input", null, definition),
                "");
    }


    @Test
    public void testTracingAccountCondition() throws Exception {
        var accountName = "O'Brien\\operations\nnight";
        var item = new ShadowType().name(accountName);

        switchToRestrictedMode();
        try {
            evaluateAndAssertBooleanScalarExpression(
                    "expression-tracing-account-condition.xml",
                    createVariables(
                            ExpressionConstants.VAR_ITEM, item, ShadowType.class,
                            "tracingAccount", accountName, PrimitiveType.STRING),
                    true);

            evaluateAndAssertBooleanScalarExpression(
                    "expression-tracing-account-condition.xml",
                    createVariables(
                            ExpressionConstants.VAR_ITEM, item, ShadowType.class,
                            "tracingAccount", "different", PrimitiveType.STRING),
                    false);

            evaluateAndAssertBooleanScalarExpression(
                    "expression-tracing-account-condition.xml",
                    createVariables(
                            ExpressionConstants.VAR_ITEM, new ShadowType(), ShadowType.class,
                            "tracingAccount", accountName, PrimitiveType.STRING),
                    false);
        } finally {
            switchToUnrestrictedMode();
        }
    }

    @Test
    public void testFormatReferenceNamed() throws Exception {
        var definition = createNewReferenceDefinition();
        var reference = new ObjectReferenceType()
                .oid(USER_JACK_OID)
                .type(UserType.COMPLEX_TYPE)
                .targetName(createPolyStringType("Jack Sparrow"));

        executeAndAssertStringScalarExpression(
                "expression-format-reference.xml",
                createVariables("input", reference, definition),
                "User: Jack Sparrow");
    }

    @Test
    public void testReferenceTargetName() throws Exception {
        var definition = createNewReferenceDefinition();
        var referenceWithTargetName = new ObjectReferenceType()
                .oid(USER_JACK_OID)
                .type(UserType.COMPLEX_TYPE)
                .targetName(createPolyStringType("Jack Sparrow"));
        var referenceWithoutTargetName = new ObjectReferenceType()
                .type(UserType.COMPLEX_TYPE)
                .oid(USER_JACK_OID);

        executeAndAssertStringScalarExpression(
                "expression-reference-target-name.xml",
                createVariables("input", referenceWithTargetName, definition),
                "UserType:Jack Sparrow");
        executeAndAssertStringScalarExpression(
                "expression-reference-target-name.xml",
                createVariables("input", referenceWithoutTargetName, definition),
                "UserType:missing");
    }

    private PrismReferenceDefinition createNewReferenceDefinition() {
        return prismContext.definitionFactory()
                .newReferenceDefinition(
                        new QName(NS_C, "anyRef"), ObjectReferenceType.COMPLEX_TYPE);
    }

    @Test
    public void testFormatReferenceOidFallback() throws Exception {
        var definition = createNewReferenceDefinition();
        var reference = new ObjectReferenceType()
                .oid(USER_JACK_OID)
                .type(UserType.COMPLEX_TYPE);

        executeAndAssertStringScalarExpression(
                "expression-format-reference.xml",
                createVariables("input", reference, definition),
                "User: " + USER_JACK_OID);
    }

    @Test
    public void testFormatReferenceNull() throws Exception {
        var definition = createNewReferenceDefinition();

        executeAndAssertStringScalarExpression(
                "expression-format-reference.xml",
                createVariables("input", null, definition),
                "");
    }

    /**
     * Audit records without deltas provide null input; the column must stay empty (used by 016-object-collection-audit).
     * The report code declares the input as plain Object, so both overloads of the function match.
     */
    @Test
    public void testFormatAuditDeltaNull() throws Exception {
        List<PrismPropertyValue<String>> values = executeScript(
                "expression-format-audit-delta.xml",
                DOMUtil.XSD_STRING,
                false,
                createVariables("input", null, Object.class));

        assertThat(values).as("formatted deltas").isEmpty();
    }

    /** The same as above, but with the input declared using the audit record delta definition. */
    @Test
    public void testFormatAuditDeltaNullTyped() throws Exception {
        var definition = prismContext.getSchemaRegistry()
                .findContainerDefinitionByType(AuditEventRecordType.COMPLEX_TYPE)
                .findPropertyDefinition(AuditEventRecordType.F_DELTA);

        List<PrismPropertyValue<String>> values = executeScript(
                "expression-format-audit-delta.xml",
                DOMUtil.XSD_STRING,
                false,
                createVariables("input", null, definition));

        assertThat(values).as("formatted deltas").isEmpty();
    }

    @Test
    public void testObjectReference() throws Exception {
        switchToRestrictedMode();
        try {
            executeAndAssertStringScalarExpression(
                    "expression-object-reference.xml",
                    createVariables(),
                    USER_JACK_OID);
        } finally {
            switchToUnrestrictedMode();
        }
    }

    @Test
    public void testFormatCertificationOutcomeAccept() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-format-certification-outcome.xml",
                createVariables(
                        "input",
                        SchemaConstants.MODEL_CERTIFICATION_OUTCOME_ACCEPT,
                        PrimitiveType.STRING),
                "Accept");
    }

    @Test
    public void testFormatCertificationOutcomeNoResponse() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-format-certification-outcome.xml",
                createVariables(
                        "input",
                        SchemaConstants.MODEL_CERTIFICATION_OUTCOME_NO_RESPONSE,
                        PrimitiveType.STRING),
                "");
    }

    @Test
    public void testFormatCertificationOutcomeNull() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-format-certification-outcome.xml",
                createVariables("input", null, PrimitiveType.STRING),
                "");
    }

    /**
     * Enum value is translated using the usual `Type.CONSTANT` key (also for camel-case values).
     * Unknown value, unknown type and null fall back to the value itself.
     */
    @Test
    public void testFormatEnumLabel() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-format-enum-label.xml",
                createVariables(),
                "Selection total value|foo|bar|NULL");
    }

    @Test
    public void testFormatCertificationOutcomeInvalid() throws Exception {
        try {
            evaluateStringScalarExpression(
                    "expression-format-certification-outcome.xml",
                    createVariables("input", "invalid", PrimitiveType.STRING));
            fail("Unexpected success");
        } catch (ExpressionEvaluationException e) {
            displayExpectedException(e);
            assertTrue(
                    "Unexpected exception message: " + e.getMessage(),
                    e.getMessage().contains("format_certificationOutcome"));
        }
    }

    @Test
    public void testContainingObjectAttached() throws Exception {
        PrismObject<UserType> userJack = prismContext.parseObject(USER_JACK_FILE);
        PrismContainer<ActivationType> activation =
                userJack.findContainer(UserType.F_ACTIVATION);

        executeAndAssertStringScalarExpression(
                "expression-containing-object-oid.xml",
                createVariables("input", activation.getValue(), activation.getDefinition()),
                USER_JACK_OID);
    }

    @Test
    public void testContainingObjectDetached() throws Exception {
        PrismObject<UserType> userJack = prismContext.parseObject(USER_JACK_FILE);
        PrismContainer<ActivationType> activation =
                userJack.findContainer(UserType.F_ACTIVATION);
        PrismContainerValue<ActivationType> detached = activation.getValue().clone();
        detached.setParent(null);

        executeAndAssertStringScalarExpression(
                "expression-containing-object-oid.xml",
                createVariables("input", detached, activation.getDefinition()),
                null);
    }

    @Test
    public void testEffectiveMarkRefs() throws Exception {
        var user = new UserType();
        user.getEffectiveMarkRef().addAll(List.of(
                new ObjectReferenceType()
                        .oid("mark-first")
                        .type(MarkType.COMPLEX_TYPE)
                        .relation(SchemaConstants.ORG_DEFAULT),
                new ObjectReferenceType()
                        .oid("mark-inactive")
                        .type(MarkType.COMPLEX_TYPE)
                        .relation(SchemaConstants.ORG_RELATED),
                new ObjectReferenceType()
                        .oid("mark-second")
                        .type(MarkType.COMPLEX_TYPE)
                        .relation(SchemaConstants.ORG_DEFAULT)));
        var processedObject = new SimulationResultProcessedObjectType().before(user);
        PrismContainer<ObjectType> before = processedObject.asPrismContainerValue()
                .findContainer(SimulationResultProcessedObjectType.F_BEFORE);

        List<PrismPropertyValue<String>> result = executeScript(
                "expression-effective-mark-refs.xml",
                DOMUtil.XSD_STRING,
                false,
                createVariables("input", before.getValue(), before.getDefinition()));

        assertEquals(
                List.of("mark-first", "mark-second"),
                new ArrayList<>(getPropertyValues(result)));
    }

    @Test
    public void testWorkItemEscalationLevelNumber() throws Exception {
        var definition = prismContext.getSchemaRegistry()
                .findContainerDefinitionByType(AccessCertificationWorkItemType.COMPLEX_TYPE);
        var workItemWithEscalation = new AccessCertificationWorkItemType()
                .escalationLevel(new WorkItemEscalationLevelType()
                        .number(2)
                        .name("second-level"));

        evaluateAndAssertIntegerScalarExpression(
                "expression-work-item-escalation-level-number.xml",
                createVariables("workItems", workItemWithEscalation.asPrismContainerValue(), definition),
                2);
        evaluateAndAssertIntegerScalarExpression(
                "expression-work-item-escalation-level-number.xml",
                createVariables(
                        "workItems",
                        new AccessCertificationWorkItemType().asPrismContainerValue(),
                        definition),
                null);
    }

    @Test
    public void testWorkItemAssigneeNames() throws Exception {
        var definition = prismContext.getSchemaRegistry()
                .findContainerDefinitionByType(AccessCertificationWorkItemType.COMPLEX_TYPE);
        var workItem = new AccessCertificationWorkItemType();
        workItem.getAssigneeRef().addAll(List.of(
                new ObjectReferenceType()
                        .oid(USER_JACK_OID)
                        .type(UserType.COMPLEX_TYPE)
                        .targetName(createPolyStringType("Jack Sparrow")),
                new ObjectReferenceType()
                        .oid(USER_BARBOSSA_OID)
                        .type(UserType.COMPLEX_TYPE)));

        evaluateAndAssertStringListExpression(
                "expression-work-item-assignee-names.xml",
                createVariables("workItems", workItem.asPrismContainerValue(), definition),
                "Jack Sparrow", USER_BARBOSSA_OID);
    }

    @Test
    public void testContainerId() throws Exception {
        var definition = prismContext.getSchemaRegistry()
                .findContainerDefinitionByType(AssignmentType.COMPLEX_TYPE);
        var assignment = new AssignmentType();
        assignment.setId(123L);

        evaluateAndAssertLongScalarExpression(
                "expression-container-id.xml",
                createVariables("input", assignment, definition),
                123L);
    }

    @Test
    public void testUserGivenNameMap() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-user-given-name-map.xml",
                createUserScriptVariables(),
                "Jack");
    }

    @Test
    public void testUserGivenNameNull() throws Exception {
        PrismObject<UserType> userJack = prismContext.parseObject(USER_JACK_FILE);
        executeAndAssertStringScalarNullExpression("expression-user-given-name.xml",
            createVariables(ExpressionConstants.VAR_FOCUS, null, userJack.getDefinition())
        );
    }

    @Test
    public void testUserGivenNameIsNullNull1() throws Exception {
        PrismObject<UserType> userJack = prismContext.parseObject(USER_JACK_FILE);
        evaluateAndAssertBooleanScalarExpression(
                "expression-user-given-name-isnull.xml",
                createVariables(ExpressionConstants.VAR_FOCUS, null, userJack.getDefinition()),
                true);
    }

    @Test
    public void testUserGivenNameIsNullNull2() throws Exception {
        PrismObject<UserType> userJack = prismContext.parseObject(USER_JACK_FILE);
        userJack.asObjectable().setGivenName(null);
        evaluateAndAssertBooleanScalarExpression(
                "expression-user-given-name-isnull.xml",
                createVariables(ExpressionConstants.VAR_FOCUS, userJack, userJack.getDefinition()),
                true);
    }

    @Test
    public void testUserGivenNameIsNullFalse() throws Exception {
        PrismObject<UserType> userJack = prismContext.parseObject(USER_JACK_FILE);
        evaluateAndAssertBooleanScalarExpression(
                "expression-user-given-name-isnull.xml",
                createVariables(ExpressionConstants.VAR_FOCUS, userJack, userJack.getDefinition()),
                false);
    }

    @Test
    public void testUserNameContainsStringTrue() throws Exception {
        PrismObject<UserType> userJack = prismContext.parseObject(USER_JACK_FILE);
        evaluateAndAssertBooleanScalarExpression(
                "expression-user-name-contains.xml",
                createVariables(
                        ExpressionConstants.VAR_FOCUS, userJack, userJack.getDefinition(),
                        "foo", "ack", PrimitiveType.STRING
                ),
                true);
    }

    @Test
    public void testUserNameContainsStringNull() throws Exception {
        PrismObject<UserType> userJack = prismContext.parseObject(USER_JACK_FILE);
        evaluateAndAssertBooleanScalarExpression(
                "expression-user-name-contains.xml",
                createVariables(
                        ExpressionConstants.VAR_FOCUS, null, userJack.getDefinition(),
                        "foo", "ack", PrimitiveType.STRING
                ),
                false);
    }

    @Test
    public void testUserFullNameContainsStringTrue() throws Exception {
        PrismObject<UserType> userJack = prismContext.parseObject(USER_JACK_FILE);
        evaluateAndAssertBooleanScalarExpression(
                "expression-user-fullname-contains.xml",
                createVariables(
                        ExpressionConstants.VAR_FOCUS, userJack, userJack.getDefinition(),
                        "foo", "ack", PrimitiveType.STRING
                ),
                true);
    }

    @Test
    public void testUserFullNameContainsStringNull() throws Exception {
        PrismObject<UserType> userJack = prismContext.parseObject(USER_JACK_FILE);
        evaluateAndAssertBooleanScalarExpression(
                "expression-user-fullname-contains.xml",
                createVariables(
                        ExpressionConstants.VAR_FOCUS, null, userJack.getDefinition(),
                        "foo", "ack", PrimitiveType.STRING
                ),
                false);
    }

    @Test
    public void testUserFullNameContainsStringMissing() throws Exception {
        PrismObject<UserType> userJack = prismContext.parseObject(USER_JACK_FILE);
        userJack.asObjectable().setFullName(null);
        evaluateAndAssertBooleanScalarExpression(
                "expression-user-fullname-contains.xml",
                createVariables(
                        ExpressionConstants.VAR_FOCUS, userJack, userJack.getDefinition(),
                        "foo", "ack", PrimitiveType.STRING
                ),
                false);
    }

    @Test
    public void testUserNameSubstringString() throws Exception {
        PrismObject<UserType> userJack = prismContext.parseObject(USER_JACK_FILE);
        executeAndAssertStringScalarExpression(
                "expression-user-name-substring.xml",
                createVariables(
                        ExpressionConstants.VAR_FOCUS, null, userJack.getDefinition()
                ),
                null);
    }

    @Test
    public void testUserNameEndsWithStringTrue() throws Exception {
        PrismObject<UserType> userJack = prismContext.parseObject(USER_JACK_FILE);
        evaluateAndAssertBooleanScalarExpression(
                "expression-user-name-endswith.xml",
                createVariables(
                        ExpressionConstants.VAR_FOCUS, userJack, userJack.getDefinition(),
                        "foo", "ack", PrimitiveType.STRING
                ),
                true);
    }

    @Test
    public void testUserNameEndsWithStringNull() throws Exception {
        PrismObject<UserType> userJack = prismContext.parseObject(USER_JACK_FILE);
        evaluateAndAssertBooleanScalarExpression(
                "expression-user-name-endswith.xml",
                createVariables(
                        ExpressionConstants.VAR_FOCUS, null, userJack.getDefinition(),
                        "foo", "ack", PrimitiveType.STRING
                ),
                false);
    }

    @Test
    public void testUserStringFormat() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-user-string-format.xml",
                createUserScriptVariables(),
                "user user:c0c010c0-d34d-b33f-f00d-111111111111(jack) : Jack Sparrow");
    }

    @Test
    public void testUserStringFormatNull() throws Exception {
        PrismObject<UserType> userJack = prismContext.parseObject(USER_JACK_FILE);
        executeAndAssertStringScalarExpression(
                "expression-user-string-format.xml",
                createVariables(
                        ExpressionConstants.VAR_FOCUS, null, userJack.getDefinition()
                ),
                "user null : null");
    }

    @Test
    public void testUserStringFormatNullFullName() throws Exception {
        PrismObject<UserType> userJack = prismContext.parseObject(USER_JACK_FILE);
        userJack.asObjectable().setFullName(null);
        executeAndAssertStringScalarExpression(
                "expression-user-string-format.xml",
                createVariables(
                        ExpressionConstants.VAR_FOCUS, userJack, userJack.getDefinition()
                ),
                "user user:c0c010c0-d34d-b33f-f00d-111111111111(jack) : null");
    }

    @Test
    public void testExpressionPolyStringEquals101() throws Exception {
        evaluateAndAssertBooleanScalarExpression(
                "expression-polystring-equals-1.xml",
                createVariables(
                        "foo", "FOO", PrimitiveType.STRING,
                        "bar", "BAR", PrimitiveType.STRING
                ),
                Boolean.TRUE);
    }

    @Test
    public void testExpressionPolyStringEquals102() throws Exception {
        evaluateAndAssertBooleanScalarExpression(
                "expression-polystring-equals-1.xml",
                createVariables(
                        "foo", "FOOBAR", PrimitiveType.STRING,
                        "bar", "BAR", PrimitiveType.STRING
                ),
                Boolean.FALSE);
    }

    @Test
    public void testExpressionPolyStringEquals111() throws Exception {
        evaluateAndAssertBooleanScalarExpression(
                "expression-polystring-equals-1.xml",
                createVariables(
                        "foo", PolyString.fromOrig("FOO"), PolyStringType.COMPLEX_TYPE,
                        "bar", "BAR", PrimitiveType.STRING
                ),
                // Only true for midPoint 4.0.1 and later. Older groovy did not process Groovy operator == in the same way.
                Boolean.TRUE);
    }

    @Test
    public void testExpressionPolyStringEquals112() throws Exception {
        evaluateAndAssertBooleanScalarExpression(
                "expression-polystring-equals-1.xml",
                createVariables(
                        "foo", PolyString.fromOrig("FOOBAR"), PolyStringType.COMPLEX_TYPE,
                        "bar", "BAR", PrimitiveType.STRING
                ),
                Boolean.FALSE);
    }

    @Test
    public void testExpressionPolyStringEquals121() throws Exception {
        evaluateAndAssertBooleanScalarExpression(
                "expression-polystring-equals-1.xml",
                createVariables(
                        "foo", createPolyStringType("FOO"), PolyStringType.COMPLEX_TYPE,
                        "bar", "BAR", PrimitiveType.STRING
                ),
                Boolean.TRUE);
    }

    @Test
    public void testExpressionPolyStringEquals122() throws Exception {
        evaluateAndAssertBooleanScalarExpression(
                "expression-polystring-equals-1.xml",
                createVariables(
                        "foo", createPolyStringType("FOOBAR"), PolyStringType.COMPLEX_TYPE,
                        "bar", "BAR", PrimitiveType.STRING
                ),
                Boolean.FALSE);
    }

    @Test
    public void testExpressionPolyStringEquals201() throws Exception {
        evaluateAndAssertBooleanScalarExpression(
                "expression-polystring-equals-2.xml",
                createVariables(
                        "foo", "FOO", PrimitiveType.STRING,
                        "bar", "BAR", PrimitiveType.STRING
                ),
                Boolean.TRUE);
    }

    @Test
    public void testExpressionPolyStringEquals202() throws Exception {
        evaluateAndAssertBooleanScalarExpression(
                "expression-polystring-equals-2.xml",
                createVariables(
                        "foo", "FOOBAR", PrimitiveType.STRING,
                        "bar", "BAR", PrimitiveType.STRING
                ),
                Boolean.FALSE);
    }

    @Test
    public void testExpressionPolyStringEquals211() throws Exception {
        evaluateAndAssertBooleanScalarExpression(
                "expression-polystring-equals-2.xml",
                createVariables(
                        "foo", PolyString.fromOrig("FOO"), PolyStringType.COMPLEX_TYPE,
                        "bar", "BAR", PrimitiveType.STRING
                ),
                Boolean.TRUE);
    }

    @Test
    public void testExpressionPolyStringEquals212() throws Exception {
        evaluateAndAssertBooleanScalarExpression(
                "expression-polystring-equals-2.xml",
                createVariables(
                        "foo", PolyString.fromOrig("FOOBAR"), PolyStringType.COMPLEX_TYPE,
                        "bar", "BAR", PrimitiveType.STRING
                ),
                Boolean.FALSE);
    }

    @Test
    public void testExpressionPolyStringEquals221() throws Exception {
        evaluateAndAssertBooleanScalarExpression(
                "expression-polystring-equals-2.xml",
                createVariables(
                        "foo", createPolyStringType("FOO"), PolyStringType.COMPLEX_TYPE,
                        "bar", "BAR", PrimitiveType.STRING
                ),
                Boolean.TRUE);
    }

    @Test
    public void testExpressionPolyStringEquals222() throws Exception {
        evaluateAndAssertBooleanScalarExpression(
                "expression-polystring-equals-2.xml",
                createVariables(
                        "foo", createPolyStringType("FOOBAR"), PolyStringType.COMPLEX_TYPE,
                        "bar", "BAR", PrimitiveType.STRING
                ),
                Boolean.FALSE);
    }

    @Test
    public void testExpressionPolyStringEqualsStringTrue() throws Exception {
        evaluateAndAssertBooleanScalarExpression(
                "expression-foo-equals-bar.xml",
                createVariables(
                        "foo", createPolyStringType("FOO"), PolyStringType.COMPLEX_TYPE,
                        "bar", "FOO", PrimitiveType.STRING
                ),
                Boolean.TRUE);
    }

    @Test
    public void testExpressionPolyStringEqualsStringFalse() throws Exception {
        evaluateAndAssertBooleanScalarExpression(
                "expression-foo-equals-bar.xml",
                createVariables(
                        "foo", createPolyStringType("FOO"), PolyStringType.COMPLEX_TYPE,
                        "bar", "Bar", PrimitiveType.STRING
                ),
                Boolean.FALSE);
    }

    @Test
    public void testExpressionStringEqualsPolyStringTrue() throws Exception {
        evaluateAndAssertBooleanScalarExpression(
                "expression-foo-equals-bar.xml",
                createVariables(
                        "foo", "FOO", PrimitiveType.STRING,
                        "bar", createPolyStringType("FOO"), PolyStringType.COMPLEX_TYPE
                ),
                Boolean.TRUE);
    }

    @Test
    public void testExpressionStringEqualsPolyStringFalse() throws Exception {
        evaluateAndAssertBooleanScalarExpression(
                "expression-foo-equals-bar.xml",
                createVariables(
                        "foo", "FOO", PrimitiveType.STRING,
                        "bar", createPolyStringType("Bar"), PolyStringType.COMPLEX_TYPE
                ),
                Boolean.FALSE);
    }

    @Test
    public void testExpressionPolyStringEqualsPolyStringTrue() throws Exception {
        evaluateAndAssertBooleanScalarExpression(
                "expression-foo-equals-bar.xml",
                createVariables(
                        "foo", createPolyStringType("FOO"), PolyStringType.COMPLEX_TYPE,
                        "bar", createPolyStringType("FOO"), PolyStringType.COMPLEX_TYPE
                ),
                Boolean.TRUE);
    }

    @Test
    public void testExpressionPolyStringEqualsPolyStringFalse() throws Exception {
        evaluateAndAssertBooleanScalarExpression(
                "expression-foo-equals-bar.xml",
                createVariables(
                        "foo", createPolyStringType("FOO"), PolyStringType.COMPLEX_TYPE,
                        "bar", createPolyStringType("BAR"), PolyStringType.COMPLEX_TYPE
                ),
                Boolean.FALSE);
    }


    @Test
    public void testExpressionPolyStringEqualsOrigFieldTrue() throws Exception {
        evaluateAndAssertBooleanScalarExpression(
                "expression-polystring-equals-orig-field.xml",
                createVariables(
                        "foo", PolyString.fromOrig("FOO"), PolyStringType.COMPLEX_TYPE,
                        "bar", "BAR", PrimitiveType.STRING
                ),
                Boolean.TRUE);
    }

    @Test
    public void testExpressionPolyStringEqualsOrigFieldFalse() throws Exception {
        evaluateAndAssertBooleanScalarExpression(
                "expression-polystring-equals-orig-field.xml",
                createVariables(
                        "foo", PolyString.fromOrig("FOOBAR"), PolyStringType.COMPLEX_TYPE,
                        "bar", "BAR", PrimitiveType.STRING
                ),
                Boolean.FALSE);
    }

    @Test
    public void testExpressionPolyStringEqualsNormFieldTrue() throws Exception {
        evaluateAndAssertBooleanScalarExpression(
                "expression-polystring-equals-norm-field.xml",
                createVariables(
                        "foo", PolyString.fromOrig("FOO"), PolyStringType.COMPLEX_TYPE,
                        "bar", "BAR", PrimitiveType.STRING
                ),
                Boolean.TRUE);
    }

    @Test
    public void testExpressionPolyStringEqualsNormFieldFalse() throws Exception {
        evaluateAndAssertBooleanScalarExpression(
                "expression-polystring-equals-norm-field.xml",
                createVariables(
                        "foo", PolyString.fromOrig("FOOBAR"), PolyStringType.COMPLEX_TYPE,
                        "bar", "BAR", PrimitiveType.STRING
                ),
                Boolean.FALSE);
    }

    @Test
    public void testExpressionPolyStringEqualsStringify101() throws Exception {
        evaluateAndAssertBooleanScalarExpression(
                "expression-polystring-equals-stringify-1.xml",
                createVariables(
                        "foo", "FOO", PrimitiveType.STRING,
                        "bar", "BAR", PrimitiveType.STRING
                ),
                Boolean.TRUE);
    }

    @Test
    public void testExpressionPolyStringEqualsStringify102() throws Exception {
        evaluateAndAssertBooleanScalarExpression(
                "expression-polystring-equals-stringify-1.xml",
                createVariables(
                        "foo", "FOOBAR", PrimitiveType.STRING,
                        "bar", "BAR", PrimitiveType.STRING
                ),
                Boolean.FALSE);
    }

    @Test
    public void testExpressionPolyStringEqualsStringify111() throws Exception {
        evaluateAndAssertBooleanScalarExpression(
                "expression-polystring-equals-stringify-1.xml",
                createVariables(
                        "foo", PolyString.fromOrig("FOO"), PolyStringType.COMPLEX_TYPE,
                        "bar", "BAR", PrimitiveType.STRING
                ),
                Boolean.TRUE);
    }

    @Test
    public void testExpressionPolyStringEqualsStringify112() throws Exception {
        evaluateAndAssertBooleanScalarExpression(
                "expression-polystring-equals-stringify-1.xml",
                createVariables(
                        "foo", PolyString.fromOrig("FOOBAR"), PolyStringType.COMPLEX_TYPE,
                        "bar", "BAR", PrimitiveType.STRING
                ),
                Boolean.FALSE);
    }

    @Test
    public void testExpressionPolyStringEqualsStringify121() throws Exception {
        evaluateAndAssertBooleanScalarExpression(
                "expression-polystring-equals-stringify-1.xml",
                createVariables(
                        "foo", createPolyStringType("FOO"), PolyStringType.COMPLEX_TYPE,
                        "bar", "BAR", PrimitiveType.STRING
                ),
                Boolean.TRUE);
    }

    @Test
    public void testExpressionPolyStringEqualsStringify122() throws Exception {
        evaluateAndAssertBooleanScalarExpression(
                "expression-polystring-equals-stringify-1.xml",
                createVariables(
                        "foo", createPolyStringType("FOOBAR"), PolyStringType.COMPLEX_TYPE,
                        "bar", "BAR", PrimitiveType.STRING
                ),
                Boolean.FALSE);
    }

    @Test
    public void testExpressionPolyStringEqualsStringify201() throws Exception {
        evaluateAndAssertBooleanScalarExpression(
                "expression-polystring-equals-stringify-2.xml",
                createVariables(
                        "foo", "FOO", PrimitiveType.STRING,
                        "bar", "BAR", PrimitiveType.STRING
                ),
                Boolean.TRUE);
    }

    @Test
    public void testExpressionPolyStringEqualsStringify202() throws Exception {
        evaluateAndAssertBooleanScalarExpression(
                "expression-polystring-equals-stringify-2.xml",
                createVariables(
                        "foo", "FOOBAR", PrimitiveType.STRING,
                        "bar", "BAR", PrimitiveType.STRING
                ),
                Boolean.FALSE);
    }

    @Test
    public void testExpressionPolyStringEqualsStringify211() throws Exception {
        evaluateAndAssertBooleanScalarExpression(
                "expression-polystring-equals-stringify-2.xml",
                createVariables(
                        "foo", PolyString.fromOrig("FOO"), PolyStringType.COMPLEX_TYPE,
                        "bar", "BAR", PrimitiveType.STRING
                ),
                Boolean.TRUE);
    }

    @Test
    public void testExpressionPolyStringEqualsStringify212() throws Exception {
        evaluateAndAssertBooleanScalarExpression(
                "expression-polystring-equals-stringify-2.xml",
                createVariables(
                        "foo", PolyString.fromOrig("FOOBAR"), PolyStringType.COMPLEX_TYPE,
                        "bar", "BAR", PrimitiveType.STRING
                ),
                Boolean.FALSE);
    }

    @Test
    public void testExpressionPolyStringEqualsStringify221() throws Exception {
        evaluateAndAssertBooleanScalarExpression(
                "expression-polystring-equals-stringify-2.xml",
                createVariables(
                        "foo", createPolyStringType("FOO"), PolyStringType.COMPLEX_TYPE,
                        "bar", "BAR", PrimitiveType.STRING
                ),
                Boolean.TRUE);
    }

    @Test
    public void testExpressionPolyStringEqualsStringify222() throws Exception {
        evaluateAndAssertBooleanScalarExpression(
                "expression-polystring-equals-stringify-2.xml",
                createVariables(
                        "foo", createPolyStringType("FOOBAR"), PolyStringType.COMPLEX_TYPE,
                        "bar", "BAR", PrimitiveType.STRING
                ),
                Boolean.FALSE);
    }

    @Test
    public void testExpressionPolyStringEqualsStringNative() throws Exception {
        evaluateAndAssertBooleanScalarExpression(
                "expression-polystring-equals-string-native.xml",
                createVariables(
                        "foo", "FOO", PrimitiveType.STRING,
                        "bar", "BAR", PrimitiveType.STRING
                ),
                Boolean.TRUE);
    }

    @Test
    public void testExpressionEqualsIgnoreCaseGlobalStringTrue() throws Exception {
        evaluateAndAssertBooleanScalarExpression(
                "expression-equalsignorecase-global.xml",
                createVariables(
                        "foo", "foobar", PrimitiveType.STRING,
                        "bar", "FooBar", PrimitiveType.STRING
                ),
                Boolean.TRUE);
    }

    @Test
    public void testExpressionEqualsIgnoreCaseGlobalStringFalse() throws Exception {
        evaluateAndAssertBooleanScalarExpression(
                "expression-equalsignorecase-global.xml",
                createVariables(
                        "foo", "foobar", PrimitiveType.STRING,
                        "bar", "BAR", PrimitiveType.STRING
                ),
                Boolean.FALSE);
    }

    @Test
    public void testExpressionEqualsIgnoreCaseGlobalPolyStringTrue() throws Exception {
        evaluateAndAssertBooleanScalarExpression(
                "expression-equalsignorecase-global.xml",
                createVariables(
                        "foo", createPolyStringType("foobar"), PolyStringType.COMPLEX_TYPE,
                        "bar", createPolyStringType("FooBar"), PolyStringType.COMPLEX_TYPE
                ),
                Boolean.TRUE);
    }

    @Test
    public void testExpressionUserAdditionalNameEqualsStringTrue() throws Exception {
        PrismObject<UserType> userBarbossa = prismContext.parseObject(USER_BARBOSSA_FILE);
        userBarbossa.asObjectable().setAdditionalName(createPolyStringType("Cursed One"));
        evaluateAndAssertBooleanScalarExpression(
                "expression-user-additionalname-equals.xml",
                createVariables(
                        ExpressionConstants.VAR_FOCUS, userBarbossa, userBarbossa.getDefinition(),
                        "foo", "Cursed One", PrimitiveType.STRING
                ),
                Boolean.TRUE);
    }

    @Test
    public void testExpressionUserAdditionalNameEqualsStringFalse() throws Exception {
        PrismObject<UserType> userBarbossa = prismContext.parseObject(USER_BARBOSSA_FILE);
        userBarbossa.asObjectable().setAdditionalName(createPolyStringType("Cursed One"));
        evaluateAndAssertBooleanScalarExpression(
                "expression-user-additionalname-equals.xml",
                createVariables(
                        ExpressionConstants.VAR_FOCUS, userBarbossa, userBarbossa.getDefinition(),
                        "foo", "Foobar", PrimitiveType.STRING
                ),
                Boolean.FALSE);
    }

    @Test
    public void testExpressionUserAdditionalNameEqualsNullStringTrue() throws Exception {
        PrismObject<UserType> userBarbossa = prismContext.parseObject(USER_BARBOSSA_FILE);
        evaluateAndAssertBooleanScalarExpression(
                "expression-user-additionalname-equals.xml",
                createVariables(
                        ExpressionConstants.VAR_FOCUS, userBarbossa, userBarbossa.getDefinition(),
                        "foo", null, PrimitiveType.STRING
                ),
                Boolean.TRUE);
    }

    @Test
    public void testExpressionUserAdditionalNameEqualsNullStringFalse() throws Exception {
        PrismObject<UserType> userBarbossa = prismContext.parseObject(USER_BARBOSSA_FILE);
        evaluateAndAssertBooleanScalarExpression(
                "expression-user-additionalname-equals.xml",
                createVariables(
                        ExpressionConstants.VAR_FOCUS, userBarbossa, userBarbossa.getDefinition(),
                        "foo", "Foobar", PrimitiveType.STRING
                ),
                Boolean.FALSE);
    }

    // TODO: testExpressionUserAdditionalNameEquals*PolyString*

    @Test
    public void testExpressionEqualsIgnoreCaseGlobalPolyStringFalse() throws Exception {
        evaluateAndAssertBooleanScalarExpression(
                "expression-equalsignorecase-global.xml",
                createVariables(
                        "foo", createPolyStringType("foobar"), PolyStringType.COMPLEX_TYPE,
                        "bar", createPolyStringType("BAR"), PolyStringType.COMPLEX_TYPE
                ),
                Boolean.FALSE);
    }


    @Test
    public void testExpressionStringPlusString() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-foo-plus-bar.xml",
                createVariables(
                        "foo", "FOO", PrimitiveType.STRING,
                        "bar", "BAR", PrimitiveType.STRING
                ),
                "FOOBAR");
    }

    @Test
    public void testExpressionStringPlusStringNull() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-foo-plus-bar.xml",
                createVariables(
                        "foo", "FOO", PrimitiveType.STRING,
                        "bar", null, PrimitiveType.STRING
                ),
                "FOO");
    }

    @Test
    public void testExpressionStringNullPlusStringNull() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-foo-plus-bar.xml",
                createVariables(
                        "foo", null, PrimitiveType.STRING,
                        "bar", null, PrimitiveType.STRING
                ),
                null);
    }

    @Test
    public void testExpressionPolyStringPlusString() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-foo-plus-bar.xml",
                createVariables(
                        "foo", createPolyStringType("FOO"), PolyStringType.COMPLEX_TYPE,
                        "bar", "BAR", PrimitiveType.STRING
                ),
                "FOOBAR");
    }

    @Test
    public void testExpressionStringPlusPolyString() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-foo-plus-bar.xml",
                createVariables(
                        "foo", "FOO", PrimitiveType.STRING,
                        "bar", createPolyStringType("BAR"), PolyStringType.COMPLEX_TYPE
                ),
                "FOOBAR");
    }

    @Test
    public void testExpressionPolyStringPlusPolyString() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-foo-plus-bar.xml",
                createVariables(
                        "foo", createPolyStringType("FOO"), PolyStringType.COMPLEX_TYPE,
                        "bar", createPolyStringType("BAR"), PolyStringType.COMPLEX_TYPE
                ),
                "FOOBAR");
    }

    @Test
    public void testExpressionPolyStringPlusPolyStringNull() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-foo-plus-bar.xml",
                createVariables(
                        "foo", createPolyStringType("FOO"), PolyStringType.COMPLEX_TYPE,
                        "bar", null, PolyStringType.COMPLEX_TYPE
                ),
                "FOO");
    }

    @Test
    public void testExpressionPolyStringNullPlusPolyStringNull() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-foo-plus-bar.xml",
                createVariables(
                        "foo", null, PolyStringType.COMPLEX_TYPE,
                        "bar", null, PolyStringType.COMPLEX_TYPE
                ),
                null);
    }

    @Test
    public void testExpressionStringPlusEnum() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-foo-plus-bar.xml",
                createVariables(
                        "foo", "FOO", PrimitiveType.STRING,
                        "bar", ActivationStatusType.ENABLED,
                            prismContext.getSchemaRegistry().findObjectDefinitionByCompileTimeClass(UserType.class)
                                .findItemDefinition(ItemPath.create(UserType.F_ACTIVATION, ActivationType.F_ADMINISTRATIVE_STATUS))
                ),
                "FOOenabled");
    }

    @Test
    public void testExpressionListContainsTrue() throws Exception {
        PrismObject<UserType> userJack = prismContext.parseObject(USER_JACK_FILE);
        evaluateAndAssertBooleanScalarExpressions(
                List.of("expression-foo-contains-bar.xml",
                        "expression-foo-containsignorecase-bar.xml"),
                createVariables(
                        "foo", userJack.asObjectable().getOrganizationalUnit(), List.class,
                        "bar", "Leaders", PrimitiveType.STRING
                ),
                true);
    }

    @Test
    public void testExpressionListContainsFalse() throws Exception {
        PrismObject<UserType> userJack = prismContext.parseObject(USER_JACK_FILE);
        evaluateAndAssertBooleanScalarExpressions(
                List.of("expression-foo-contains-bar.xml",
                        "expression-foo-containsignorecase-bar.xml"),
                createVariables(
                        "foo", userJack.asObjectable().getOrganizationalUnit(), List.class,
                        "bar", "Bar", PrimitiveType.STRING
                ),
                false);
    }

    @Test
    public void testExpressionListContainsIgnoreCaseTrue() throws Exception {
        PrismObject<UserType> userJack = prismContext.parseObject(USER_JACK_FILE);
        evaluateAndAssertBooleanScalarExpression("expression-foo-containsignorecase-bar.xml",
                createVariables(
                        "foo", userJack.asObjectable().getOrganizationalUnit(), List.class,
                        "bar", "leaders", PrimitiveType.STRING
                ),
                true);
    }

    @Test
    public void testExpressionFooDefaultString() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-foo-default.xml",
                createVariables(
                        "foo", "FOO", PrimitiveType.STRING
                ),
               "FOO");
    }

    @Test
    public void testExpressionFooDefaultStringNull() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-foo-default.xml",
                createVariables(
                        "foo", null, PrimitiveType.STRING
                ),
                "Meh");
    }

    @Test
    public void testExpressionDefaultString() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-default.xml",
                createVariables(
                        "foo", "FOO", PrimitiveType.STRING
                ),
                "Behold the FOO");
    }

    @Test
    public void testExpressionDefaultStringNull() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-default.xml",
                createVariables(
                        "foo", null, PrimitiveType.STRING
                ),
                "Behold the Meh");
    }

    @Test
    public void testExpressionDefaultPolyString() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-default.xml",
                createVariables(
                        "foo", createPolyStringType("polyFoo"), PolyStringType.COMPLEX_TYPE
                ),
                "Behold the polyFoo");
    }

    @Test
    public void testExpressionDefaultPolyStringNull() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-default.xml",
                createVariables(
                        "foo", null, PolyStringType.COMPLEX_TYPE
                ),
                "Behold the Meh");
    }

    @Test
    public void testExpressionPrefixStringString() throws Exception {
        evaluateAndAssertStringScalarExpressions(
                List.of("expression-prefix-global.xml", "expression-prefix-member.xml"),
                createVariables(
                        "foo", "Foobar", PrimitiveType.STRING,
                        "prefix", "xyz", PrimitiveType.STRING
                ),
                "xyzFoobar");
    }

    @Test
    public void testExpressionPrefixNullString() throws Exception {
        evaluateAndAssertStringScalarExpressions(
                List.of("expression-prefix-global.xml", "expression-prefix-member.xml"),
                createVariables(
                        "foo", null, PrimitiveType.STRING,
                        "prefix", "xyz", PrimitiveType.STRING
                ),
                null);
    }

    @Test
    public void testExpressionPrefixStringNull() throws Exception {
        evaluateAndAssertStringScalarExpressions(
                List.of("expression-prefix-global.xml", "expression-prefix-member.xml"),
                createVariables(
                        "foo", "Foobar", PrimitiveType.STRING,
                        "prefix", null, PrimitiveType.STRING
                ),
                "Foobar");
    }

    @Test
    public void testExpressionPrefixPolyStringString() throws Exception {
        evaluateAndAssertStringScalarExpressions(
                List.of("expression-prefix-global.xml", "expression-prefix-member.xml"),
                createVariables(
                        "foo", createPolyStringType("Foobar"), PolyStringType.COMPLEX_TYPE,
                        "prefix", "xyz", PrimitiveType.STRING
                ),
                "xyzFoobar");
    }

    @Test
    public void testExpressionPrefixPolyNullString() throws Exception {
        evaluateAndAssertStringScalarExpressions(
                List.of("expression-prefix-global.xml", "expression-prefix-member.xml"),
                createVariables(
                        "foo", null, PolyStringType.COMPLEX_TYPE,
                        "prefix", "xyz", PrimitiveType.STRING
                ),
                null);
    }

    @Test
    public void testExpressionPrefixPolyStringNull() throws Exception {
        evaluateAndAssertStringScalarExpressions(
                List.of("expression-prefix-global.xml", "expression-prefix-member.xml"),
                createVariables(
                        "foo", createPolyStringType("Foobar"), PolyStringType.COMPLEX_TYPE,
                        "prefix", null, PrimitiveType.STRING
                ),
                "Foobar");
    }

    @Test
    public void testExpressionPrefixPolyStringPolyString() throws Exception {
        evaluateAndAssertStringScalarExpressions(
                List.of("expression-prefix-global.xml", "expression-prefix-member.xml"),
                createVariables(
                        "foo", createPolyStringType("Foobar"), PolyStringType.COMPLEX_TYPE,
                        "prefix", createPolyStringType("xyz"), PolyStringType.COMPLEX_TYPE
                ),
                "xyzFoobar");
    }

    @Test
    public void testExpressionSuffixStringString() throws Exception {
        evaluateAndAssertStringScalarExpressions(
                List.of("expression-suffix-global.xml", "expression-suffix-member.xml"),
                createVariables(
                        "foo", "Foobar", PrimitiveType.STRING,
                        "prefix", "xyz", PrimitiveType.STRING
                ),
                "Foobarxyz");
    }

    @Test
    public void testExpressionSuffixNullString() throws Exception {
        evaluateAndAssertStringScalarExpressions(
                List.of("expression-suffix-global.xml", "expression-suffix-member.xml"),
                createVariables(
                        "foo", null, PrimitiveType.STRING,
                        "prefix", "xyz", PrimitiveType.STRING
                ),
                null);
    }

    @Test
    public void testExpressionSuffixStringNull() throws Exception {
        evaluateAndAssertStringScalarExpressions(
                List.of("expression-suffix-global.xml", "expression-suffix-member.xml"),
                createVariables(
                        "foo", "Foobar", PrimitiveType.STRING,
                        "prefix", null, PrimitiveType.STRING
                ),
                "Foobar");
    }

    @Test
    public void testExpressionSuffixPolyStringString() throws Exception {
        evaluateAndAssertStringScalarExpressions(
                List.of("expression-suffix-global.xml", "expression-suffix-member.xml"),
                createVariables(
                        "foo", createPolyStringType("Foobar"), PolyStringType.COMPLEX_TYPE,
                        "prefix", "xyz", PrimitiveType.STRING
                ),
                "Foobarxyz");
    }

    @Test
    public void testExpressionSuffixPolyNullString() throws Exception {
        evaluateAndAssertStringScalarExpressions(
                List.of("expression-suffix-global.xml", "expression-suffix-member.xml"),
                createVariables(
                        "foo", null, PolyStringType.COMPLEX_TYPE,
                        "prefix", "xyz", PrimitiveType.STRING
                ),
                null);
    }

    @Test
    public void testExpressionSuffixPolyStringNull() throws Exception {
        evaluateAndAssertStringScalarExpressions(
                List.of("expression-suffix-global.xml", "expression-suffix-member.xml"),
                createVariables(
                        "foo", createPolyStringType("Foobar"), PolyStringType.COMPLEX_TYPE,
                        "prefix", null, PrimitiveType.STRING
                ),
                "Foobar");
    }

    @Test
    public void testExpressionSuffixPolyStringPolyString() throws Exception {
        evaluateAndAssertStringScalarExpressions(
                List.of("expression-prefix-global.xml", "expression-prefix-member.xml"),
                createVariables(
                        "foo", createPolyStringType("Foobar"), PolyStringType.COMPLEX_TYPE,
                        "prefix", createPolyStringType("xyz"), PolyStringType.COMPLEX_TYPE
                ),
                "xyzFoobar");
    }

    @Test
    public void testExpressionStringNormPolyString() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-string-norm.xml",
                createVariables(
                        "foo", createPolyStringType(" FoôBÁR"), PolyStringType.COMPLEX_TYPE
                ),
                "foobar");
    }

    /**
     * Control test, making sure stock CEL interprets the expression in the same way using plain strings.
     */
    @Test
    public void testExpressionStringNormString() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-string-norm.xml",
                createVariables(
                        "foo", " FoôBÁR", PrimitiveType.STRING
                ),
                "foobar");
    }

    @Test
    public void testExpressionStringAsciiPolyString() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-string-ascii.xml",
                createVariables(
                        "foo", createPolyStringType(" FoôBÁR"), PolyStringType.COMPLEX_TYPE
                ),
                " FooBAR");
    }

    /**
     * Control test, making sure stock CEL interprets the expression in the same way using plain strings.
     */
    @Test
    public void testExpressionStringAsciiString() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-string-ascii.xml",
                createVariables(
                        "foo", " FoôBÁR", PrimitiveType.STRING
                ),
                " FooBAR");
    }

    @Test
    public void testExpressionStringEmptyBlankGlobalPolyStringFull() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-string-empty-blank-global.xml",
                createVariables(
                        "foo", createPolyStringType("Foobar"), PolyStringType.COMPLEX_TYPE
                ),
                "false/false");
    }

    @Test
    public void testExpressionStringEmptyBlankGlobalStringBlank() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-string-empty-blank-global.xml",
                createVariables(
                        "foo", "  ", PrimitiveType.STRING
                ),
                "false/true");
    }

    @Test
    public void testExpressionStringEmptyBlankMemberPolyStringBlank() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-string-empty-blank-member.xml",
                createVariables(
                        "foo", createPolyStringType("  "), PolyStringType.COMPLEX_TYPE
                ),
                "false/true");
    }


    /**
     * Control test, making sure stock CEL interprets the expression in the same way using plain strings.
     */
    @Test
    public void testExpressionStringEmptyBlankGlobalStringFull() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-string-empty-blank-global.xml",
                createVariables(
                        "foo", "Foobar", PrimitiveType.STRING
                ),
                "false/false");
    }

    @Test
    public void testExpressionStringEmptyBlankMemberPolyStringFull() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-string-empty-blank-member.xml",
                createVariables(
                        "foo", createPolyStringType("Foobar"), PolyStringType.COMPLEX_TYPE
                ),
                "false/false");
    }

    /**
     * Control test, making sure stock CEL interprets the expression in the same way using plain strings.
     */
    @Test
    public void testExpressionStringEmptyBlankMemberStringFull() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-string-empty-blank-member.xml",
                createVariables(
                        "foo", "Foobar", PrimitiveType.STRING
                ),
                "false/false");
    }


    @Test
    public void testExpressionStringMix1String() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-string-mix-1.xml",
                createVariables(
                        "foo", "Foo", PrimitiveType.STRING,
                        "bar", "BAR", PrimitiveType.STRING
                ),
                "FOO fooF1Xoo!");
    }

    @Test
    public void testExpressionStringMix1StringNational() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-string-mix-1.xml",
                createVariables(
                        "foo", "TélékÉ", PrimitiveType.STRING,
                        "bar", "TölökÓ", PrimitiveType.STRING
                ),
                "TÉLÉKÉ télékéT-1TélékÉ!");
    }

    @Test
    public void testExpressionStringMix1PolyString() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-string-mix-1.xml",
                createVariables(
                        "foo", createPolyStringType("Foo"), PolyStringType.COMPLEX_TYPE,
                        "bar", "BAR", PrimitiveType.STRING
                ),
                "FOO fooF1Xoo!");
    }

    @Test
    public void testExpressionStringMix1PolyStringNational() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-string-mix-1.xml",
                createVariables(
                        "foo", createPolyStringType("TélékÉ"), PolyStringType.COMPLEX_TYPE,
                        "bar", createPolyStringType("TölökÓ"), PolyStringType.COMPLEX_TYPE
                ),
                "TÉLÉKÉ télékéT-1TélékÉ!");
    }

    @Test
    public void testExpressionStringMix2PolyString() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-string-mix-2.xml",
                createVariables(
                        "foo", createPolyStringType("Foo"), PolyStringType.COMPLEX_TYPE,
                        "bar", createPolyStringType(" FOOBAR"), PolyStringType.COMPLEX_TYPE
                ),
                "3=3 : FOOBARoo/FO");
    }

    /**
     * Control test, making sure stock CEL interprets the expression in the same way using plain strings.
     */
    @Test
    public void testExpressionStringMix2String() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-string-mix-2.xml",
                createVariables(
                        "foo", "Foo", PrimitiveType.STRING,
                        "bar", " FOOBAR", PrimitiveType.STRING
                ),
                "3=3 : FOOBARoo/FO");
    }

    @Test
    public void testExpressionStringMix3PolyString() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-string-mix-3.xml",
                createVariables(
                        "foo", createPolyStringType("Foo"), PolyStringType.COMPLEX_TYPE,
                        "bar", createPolyStringType("FooBar"), PolyStringType.COMPLEX_TYPE
                ),
                "true/false : true/false : true/false : true/false");
    }

    /**
     * Control test, making sure stock CEL interprets the expression in the same way using plain strings.
     */
    @Test
    public void testExpressionStringMix3String() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-string-mix-3.xml",
                createVariables(
                        "foo", "Foo", PrimitiveType.STRING,
                        "bar", "FooBar", PrimitiveType.STRING
                ),
                "true/false : true/false : true/false : true/false");
    }

    @Test
    public void testExpressionStringMix4PolyString() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-string-mix-4.xml",
                createVariables(
                        "foo", createPolyStringType("Foo\n\tBar"), PolyStringType.COMPLEX_TYPE,
                        "bar", createPolyStringType("fooBar"), PolyStringType.COMPLEX_TYPE
                ),
                "\"Foo\\n\\tBar\" raBoof FooBar");
    }

    /**
     * Control test, making sure stock CEL interprets the expression in the same way using plain strings.
     */
    @Test
    public void testExpressionStringMix4String() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-string-mix-4.xml",
                createVariables(
                        "foo", "Foo\n\tBar", PrimitiveType.STRING,
                        "bar", "fooBar", PrimitiveType.STRING
                ),
                "\"Foo\\n\\tBar\" raBoof FooBar");
    }

    @Test
    public void testExpressionStringContainsPolyString() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-string-contains.xml",
                createVariables(
                        "foo", createPolyStringType("Foo"), PolyStringType.COMPLEX_TYPE,
                        "bar", createPolyStringType("FooBar"), PolyStringType.COMPLEX_TYPE
                ),
                "true/false : false/false : true/false : true/false");
    }

    /**
     * Control test, making sure stock CEL interprets the expression in the same way using plain strings.
     */
    @Test
    public void testExpressionStringContainsString() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-string-contains.xml",
                createVariables(
                        "foo", "Foo", PrimitiveType.STRING,
                        "bar", "FooBar", PrimitiveType.STRING
                ),
                "true/false : false/false : true/false : true/false");
    }

    @Test
    public void testExpressionStringSplit() throws Exception {
        evaluateAndAssertStringListExpression(
                "expression-string-split.xml",
                createVariables(
                        "foo", createPolyStringType("Foo,Bar,Baz"), PolyStringType.COMPLEX_TYPE
                ),
                "Foo", "Bar", "Baz");
    }

    @Test
    public void testExpressionStringConcatNameString() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-string-concatname.xml",
                createVariables(
                        "foo", "Foo", PrimitiveType.STRING,
                        "bar", "BAR", PrimitiveType.STRING
                ),
                "Foo BAR");
    }

    @Test
    public void testExpressionStringConcatNamePolyString() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-string-concatname.xml",
                createVariables(
                        "foo", createPolyStringType("Foo"), PolyStringType.COMPLEX_TYPE,
                        "bar", createPolyStringType("BAR"), PolyStringType.COMPLEX_TYPE
                ),
                "Foo BAR");
    }

    @Test
    public void testExpressionStringConcatNamePolyStringMix() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-string-concatname.xml",
                createVariables(
                        "foo", createPolyStringType("Foo"), PolyStringType.COMPLEX_TYPE,
                        "bar", "BAR", PrimitiveType.STRING
                ),
                "Foo BAR");
    }

    @Test
    public void testExpressionStringConcatString() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-string-concat.xml",
                createVariables(
                        "foo", "Foo", PrimitiveType.STRING,
                        "bar", "BAR", PrimitiveType.STRING
                ),
                "FooBAR");
    }

    @Test
    public void testExpressionStringConcatPolyString() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-string-concat.xml",
                createVariables(
                        "foo", createPolyStringType("Foo"), PolyStringType.COMPLEX_TYPE,
                        "bar", createPolyStringType("BAR"), PolyStringType.COMPLEX_TYPE
                ),
                "FooBAR");
    }

    @Test
    public void testExpressionStringConcatPolyStringMix() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-string-concat.xml",
                createVariables(
                        "foo", createPolyStringType("Foo"), PolyStringType.COMPLEX_TYPE,
                        "bar", "BAR", PrimitiveType.STRING
                ),
                "FooBAR");
    }

    @Test
    public void testExpressionSubstringMemberStringValid() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-substring-member.xml",
                createVariables(
                        "foo", "FooBar", PrimitiveType.STRING,
                        "i", 0, PrimitiveType.INT,
                        "j", 2, PrimitiveType.INT
                ),
                "Fo");
    }

    @Test
    public void testExpressionSubstringMemberPolyStringValid() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-substring-member.xml",
                createVariables(
                        "foo", createPolyStringType("FooBar"), PolyStringType.COMPLEX_TYPE,
                        "i", 0, PrimitiveType.INT,
                        "j", 2, PrimitiveType.INT
                ),
                "Fo");
    }

    // End index beyond end of string
    @Test
    public void testExpressionSubstringMemberStringBeyond() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-substring-member.xml",
                createVariables(
                        "foo", "FooBar", PrimitiveType.STRING,
                        "i", 2, PrimitiveType.INT,
                        "j", 42, PrimitiveType.INT
                ),
                "oBar");
    }

    // End index beyond end of string
    @Test
    public void testExpressionSubstringMemberPolyStringBeyond() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-substring-member.xml",
                createVariables(
                        "foo", createPolyStringType("FooBar"), PolyStringType.COMPLEX_TYPE,
                        "i", 2, PrimitiveType.INT,
                        "j", 42, PrimitiveType.INT
                ),
                "oBar");
    }

    // End index beyond end of string
    @Test
    public void testExpressionSubstringMemberStringFirstCharEmpty() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-substring-member.xml",
                createVariables(
                        "foo", "", PrimitiveType.STRING,
                        "i", 0, PrimitiveType.INT,
                        "j", 1, PrimitiveType.INT
                ),
                "");
    }

    // End index beyond end of string
    @Test
    public void testExpressionSubstringMemberPolyStringFirstCharEmpty() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-substring-member.xml",
                createVariables(
                        "foo", createPolyStringType(""), PolyStringType.COMPLEX_TYPE,
                        "i", 0, PrimitiveType.INT,
                        "j", 1, PrimitiveType.INT
                ),
                "");
    }

    @Test
    public void testExpressionSubstringGlobalStringValid() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-substring-global.xml",
                createVariables(
                        "foo", "FooBar", PrimitiveType.STRING,
                        "i", 0, PrimitiveType.INT,
                        "j", 2, PrimitiveType.INT
                ),
                "Fo");
    }

    @Test
    public void testExpressionSubstringGlobalNull() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-substring-global.xml",
                createVariables(
                        "foo", null, PrimitiveType.STRING,
                        "i", 0, PrimitiveType.INT,
                        "j", 2, PrimitiveType.INT
                ),
                null);
    }

    @Test
    public void testExpressionSubstringGlobalPolyStringValid() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-substring-global.xml",
                createVariables(
                        "foo", createPolyStringType("FooBar"), PolyStringType.COMPLEX_TYPE,
                        "i", 0, PrimitiveType.INT,
                        "j", 2, PrimitiveType.INT
                ),
                "Fo");
    }

    @Test
    public void testExpressionSubstringGlobalPolyStringNull() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-substring-global.xml",
                createVariables(
                        "foo", null, PolyStringType.COMPLEX_TYPE,
                        "i", 0, PrimitiveType.INT,
                        "j", 2, PrimitiveType.INT
                ),
                null);
    }

    @Test
    public void testExpressionSubstringGlobalNil() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-substring-global-nil.xml",
                createVariables(),
                null);
    }

    @Test
    public void testExpressionContainsGlobalStringTrue() throws Exception {
        evaluateAndAssertBooleanScalarExpression(
                "expression-contains-global.xml",
                createVariables(
                        "foo", "FooBar", PrimitiveType.STRING,
                        "bar", "ooB", PrimitiveType.STRING
                ),
                Boolean.TRUE);
    }

    @Test
    public void testExpressionContainsGlobalStringFalse() throws Exception {
        evaluateAndAssertBooleanScalarExpression(
                "expression-contains-global.xml",
                createVariables(
                        "foo", "FooBar", PrimitiveType.STRING,
                        "bar", "X", PrimitiveType.STRING
                ),
                Boolean.FALSE);
    }

    @Test
    public void testExpressionContainsGlobalStringNull() throws Exception {
        evaluateAndAssertBooleanScalarExpression(
                "expression-contains-global.xml",
                createVariables(
                        "foo", null, PrimitiveType.STRING,
                        "bar", "X", PrimitiveType.STRING
                ),
                Boolean.FALSE);
    }

    @Test
    public void testExpressionContainsGlobalPolyStringTrue() throws Exception {
        evaluateAndAssertBooleanScalarExpression(
                "expression-contains-global.xml",
                createVariables(
                        "foo", createPolyStringType("FooBar"), PolyStringType.COMPLEX_TYPE,
                        "bar", "ooB", PrimitiveType.STRING
                ),
                Boolean.TRUE);
    }

    @Test
    public void testExpressionContainsGlobalPolyStringFalse() throws Exception {
        evaluateAndAssertBooleanScalarExpression(
                "expression-contains-global.xml",
                createVariables(
                        "foo", createPolyStringType("FooBar"), PolyStringType.COMPLEX_TYPE,
                        "bar", "X", PrimitiveType.STRING
                ),
                Boolean.FALSE);
    }

    @Test
    public void testExpressionContainsGlobalPolyStringNull() throws Exception {
        evaluateAndAssertBooleanScalarExpression(
                "expression-contains-global.xml",
                createVariables(
                        "foo", null, PolyStringType.COMPLEX_TYPE,
                        "bar", "X", PrimitiveType.STRING
                ),
                Boolean.FALSE);
    }

    @Test
    public void testExpressionContainsGlobalNil() throws Exception {
        evaluateAndAssertBooleanScalarExpression(
                "expression-contains-global-nil.xml",
                createVariables(),
                Boolean.FALSE);
    }

    @Test
    public void testExpressionTrimGlobalString() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-trim-global.xml",
                createVariables(
                        "foo", "  FooBar ", PrimitiveType.STRING
                ),
                "FooBar");
    }

    @Test
    public void testExpressionTrimGlobalStringNull() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-trim-global.xml",
                createVariables(
                        "foo", null, PrimitiveType.STRING
                ),
                null);
    }

    @Test
    public void testExpressionTrimGlobalPolyString() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-trim-global.xml",
                createVariables(
                        "foo", createPolyStringType("  FooBar "), PolyStringType.COMPLEX_TYPE
                ),
                "FooBar");
    }

    @Test
    public void testExpressionTrimGlobalPolyStringNull() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-trim-global.xml",
                createVariables(
                        "foo", null, PolyStringType.COMPLEX_TYPE
                ),
                null);
    }

    @Test
    public void testExpressionTrimGlobalNil() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-trim-global-nil.xml",
                createVariables(),
                null);
    }

    @Test
    public void testExpressionContainsMemberReverseString() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-contains-member-reverse.xml",
                createVariables("input", "foobar", PrimitiveType.STRING),
                "foobar");
    }

    @Test
    public void testExpressionContainsMemberReverseStringHash() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-contains-member-reverse.xml",
                createVariables("input", "foo#bar", PrimitiveType.STRING),
                null);
    }

    @Test
    public void testExpressionContainsMemberReverseStringNull() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-contains-member-reverse.xml",
                createVariables("input", null, PrimitiveType.STRING),
                null);
    }


    @Test
    public void testUsernameJackSubstring() throws Exception {
        usernameJack("expression-username-substring.xml");
    }

    @Test
    public void testUsernameJackFormat() throws Exception {
        usernameJack("expression-username-format.xml");
    }

    @Test
    public void testUsernameJackFormatGlobal() throws Exception {
        usernameJack("expression-username-format-global.xml");
    }

    private void usernameJack(String expressionFile) throws Exception {
        PrismObject<UserType> userJack = prismContext.parseObject(USER_JACK_FILE);
        executeAndAssertStringScalarExpression(
                expressionFile,
                createJackVariables(userJack, ""),
                "jsparrow");
    }

    @Test
    public void testUsernameMadJackSubstring() throws Exception {
        usernameMadJack("expression-username-substring.xml");
    }

    @Test
    public void testUsernameMadJackFormat() throws Exception {
        usernameMadJack("expression-username-format.xml");
    }

    private void usernameMadJack(String expressionFile) throws Exception {
        PrismObject<UserType> userJack = prismContext.parseObject(USER_JACK_FILE);
        userJack.asObjectable().setGivenName(createPolyStringType(" J AČk\t"));
        userJack.asObjectable().setFamilyName(createPolyStringType("\u00A0Špá\trr oW "));
        executeAndAssertStringScalarExpression(
                expressionFile,
                createJackVariables(userJack, ""),
                "jsparrow");
    }

    @Test
    public void testUsernameShortJackSubstring() throws Exception {
        usernameShortJack("expression-username-substring.xml");
    }

    @Test
    public void testUsernameShortJackFormat() throws Exception {
        usernameShortJack("expression-username-format.xml");
    }

    private void usernameShortJack(String expressionFile) throws Exception {
        PrismObject<UserType> userJack = prismContext.parseObject(USER_JACK_FILE);
        userJack.asObjectable().setFamilyName(createPolyStringType("Spa"));
        executeAndAssertStringScalarExpression(
                expressionFile,
                createJackVariables(userJack, ""),
                "jspa");
    }

    @Test
    public void testUsernameSparrowSubstring() throws Exception {
        usernameSparrow("expression-username-substring.xml");
    }

    @Test
    public void testUsernameSparrowFormat() throws Exception {
        usernameSparrow("expression-username-format.xml");
    }

    private void usernameSparrow(String expressionFile) throws Exception {
        PrismObject<UserType> userJack = prismContext.parseObject(USER_JACK_FILE);
        userJack.asObjectable().setGivenName(null);
        executeAndAssertStringScalarExpression(
                expressionFile,
                createJackVariables(userJack, ""),
                "sparrow");
    }


    @Test
    public void testUsernameNullSubstring() throws Exception {
        usernameNull("expression-username-substring.xml");
    }

    @Test
    public void testUsernameNullFormat() throws Exception {
        usernameNull("expression-username-format.xml");
    }

    private void usernameNull(String expressionFile) throws Exception {
        PrismObject<UserType> userJack = prismContext.parseObject(USER_JACK_FILE);
        userJack.asObjectable().setGivenName(null);
        executeAndAssertStringScalarExpression(
                expressionFile,
                createVariables(
                        ExpressionConstants.VAR_FOCUS, null, userJack.getDefinition(),
                        ExpressionConstants.VAR_ITERATION_TOKEN, "", PrimitiveType.STRING
                ),
                "");
    }

    @Test
    public void testUsernameGeneratorJSparrow() throws Exception {
        usernameGenerator("expression-username-generator.xml",
                "Jack", "Sparrow", "",
                "jsparrow");
    }

    @Test
    public void testUsernameGeneratorSparrow() throws Exception {
        usernameGenerator("expression-username-generator.xml",
                null, "Sparrow", "",
                "sparrow");
    }

    @Test
    public void testUsernameGeneratorNullNull() throws Exception {
        usernameGenerator("expression-username-generator.xml",
                null, null, "",
                "");
    }

    @Test
    public void testUsernameGeneratorFormatJSparrow() throws Exception {
        usernameGenerator("expression-username-generator-format.xml",
                "Jack", "Sparrow", "",
                "jsparrow");
    }

    @Test
    public void testUsernameGeneratorFormatNull() throws Exception {
        usernameGenerator("expression-username-generator-format.xml",
        null, null, "",
                // This is not very good generator
                // TODO: improve
                "nullnull");
    }

    @Test
    public void testUsernameGeneratorFormatPolystringJSparrow() throws Exception {
        usernameGenerator("expression-username-generator-format-polystring.xml",
                "Jack", "Sparrow", "",
                "JSparrow");
    }

    @Test
    public void testUsernameGeneratorFormatPolystringNull() throws Exception {
        usernameGenerator("expression-username-generator-format-polystring.xml",
                null, null, "",
                // This is not very good generator
                // TODO: improve
                "nullnull");
    }

    @Test
    public void testPersonTemplateUsernameGeneratorInRestrictedMode() throws Exception {
        switchToRestrictedMode();
        try {
            var expression = "expression-username-generator-jsmith.xml";
            usernameGenerator(expression, "John", "Smith", "", "jsmith");
            usernameGenerator(expression, " J o  h n   ", "     S     mith", "", "jsmith");
            usernameGenerator(expression, "John", "De La", "", "jdela");
            usernameGenerator(expression, "Alexander", "Longlastname", "", "alonglas");
            usernameGenerator(expression, "Alexander", "Longlastname", "2", "alonglas2");
            usernameGenerator(expression, null, "Smith", "", "smith");
            usernameGenerator(expression, "", "Smith", "", "smith");
        } finally {
            switchToUnrestrictedMode();
        }
    }

    @SuppressWarnings("SameParameterValue")
    private void usernameGenerator(
            String scriptName,
            @Nullable String givenName,
            @Nullable String familyName,
            @Nullable String iterationToken,
            @Nullable String expectedOutput) throws Exception {
        executeAndAssertStringScalarExpression(
                scriptName,
                createUsernameGeneratorVariables(givenName, familyName, iterationToken),
                expectedOutput);
    }

    @Test
    public void testGivenNameNormSubstring() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-givenname-norm-substring.xml",
                createUsernameGeneratorVariables("Jack", "Sparrow", ""),
                "j");
    }

    private VariablesMap createUsernameGeneratorVariables(@Nullable String givenName, @Nullable String familyName, @Nullable String iterationToken) {
        return createVariables(
                "givenName", createPolyStringTypeNullable(givenName), PolyStringType.COMPLEX_TYPE,
                "familyName", createPolyStringTypeNullable(familyName), PolyStringType.COMPLEX_TYPE,
                "iterationToken", iterationToken, PrimitiveType.STRING
        );
    }

    @SuppressWarnings("SameParameterValue")
    private VariablesMap createJackVariables(PrismObject<UserType> userJack, String iterationToken) {
        return createVariables(
                ExpressionConstants.VAR_FOCUS, userJack, userJack.getDefinition(),
                ExpressionConstants.VAR_ITERATION_TOKEN, iterationToken, PrimitiveType.STRING
        );
    }

    private static PolyStringType createPolyStringTypeNullable(@Nullable String string) {
        if (string == null) {
            return null;
        }
        return createPolyStringType(string);
    }

    @Test
    public void testObjectTypeEqualsString() throws Exception {
        PrismObject<UserType> userJack = prismContext.parseObject(USER_JACK_FILE);
        evaluateAndAssertBooleanScalarExpression(
                "expression-foo-type-equals-bar.xml",
                createVariables(
                        "foo", userJack, userJack.getDefinition(),
                        "bar", UserType.COMPLEX_TYPE.getLocalPart(), PrimitiveType.STRING
                ),
                Boolean.TRUE);
    }

    @Test
    public void testUserAssignmentFirst() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-user-assignment-first.xml",
                createUserScriptVariables(),
                "First assignment");
    }

    @Test
    public void testUserAssignmentFirstRelation() throws Exception {
        evaluateAndAssertQNameScalarExpression(
                "expression-user-assignment-first-relation.xml",
                createUserScriptVariables(),
                SchemaConstants.ORG_OWNER
        );
    }

    @Test
    public void testUserAssignmentFirstTargetType() throws Exception {
        evaluateAndAssertQNameScalarExpression(
                "expression-user-assignment-first-targettype.xml",
                createUserScriptVariables(),
                RoleType.COMPLEX_TYPE
        );
    }

    @Test
    public void testUserAssignmentFirstRelationLocalPart() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-user-assignment-first-relation-local-part.xml",
                createUserScriptVariables(),
                SchemaConstants.ORG_OWNER.getLocalPart());
    }

    @Test
    public void testUserAssignmentFirstRelationNamespace() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-user-assignment-first-relation-namespace.xml",
                createUserScriptVariables(),
                SchemaConstants.ORG_OWNER.getNamespaceURI());
    }

    @Test
    public void testUserAssignmentSecond() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-user-assignment-second.xml",
                createUserScriptVariables(),
                "Second assignment");
    }

    @Test
    public void testUserAssignmentSecondMapping() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-user-assignment-second-mapping.xml",
                createUserScriptVariables(),
                "Second focus mapping");
    }

    @Test
    public void testUserAssignmentTargetRefOids() throws Exception {
        evaluateAndAssertStringListExpression(
                "expression-user-assignment-targetref-oids.xml",
                createUserScriptVariables(),
                "c0c010c0-d34d-b33f-f00d-001111111112", "c0c010c0-d34d-b33f-f00d-001111111111");
    }

    @Test
    public void testUserAssignmentTargetOids() throws Exception {
        evaluateAndAssertStringListExpression(
                "expression-user-assignment-targetoid.xml",
                createUserScriptVariables(),
                null, "c0c010c0-d34d-b33f-f00d-001111111112", "c0c010c0-d34d-b33f-f00d-001111111111");
    }

    @Test
    public void testUserAssignmentFilterRolesTargetTypeRole() throws Exception {
        evaluateAndAssertStringListExpressions(
                List.of(
                    "expression-user-assignment-filter-roles-targettype.xml",
                    "expression-user-assignment-filter-roles-istarget.xml",
                    "expression-user-assignment-filter-roles-istargetrole.xml"
                ),
                createUserScriptVariables(
                        "ttype", "RoleType", PrimitiveType.STRING
                ),
                "c0c010c0-d34d-b33f-f00d-001111111111");
    }

    @Test
    public void testUserAssignmentFilterRolesTargetTypeOrg() throws Exception {
        evaluateAndAssertStringListExpressions(
                List.of(
                        "expression-user-assignment-filter-roles-targettype.xml",
                        "expression-user-assignment-filter-roles-istarget.xml",
                        "expression-user-assignment-filter-roles-istargetorg.xml"
                ),
                createUserScriptVariables(
                        "ttype", OrgType.COMPLEX_TYPE, PrimitiveType.QNAME
                ),
                "c0c010c0-d34d-b33f-f00d-001111111112");
    }

    @Test
    public void testUserAssignmentFilterRolesTargetTypeService() throws Exception {
        evaluateAndAssertStringListExpressions(
                List.of(
                        "expression-user-assignment-filter-roles-targettype.xml",
                        "expression-user-assignment-filter-roles-istarget.xml",
                        "expression-user-assignment-filter-roles-istargetservice.xml"
                ),
                createUserScriptVariables(
                        "ttype", ServiceType.COMPLEX_TYPE, PrimitiveType.QNAME
                )
                /* empty list */
                );
    }

    @Test
    public void testUserAssignmentFilterRolesTargetRelationOwnerString() throws Exception {
        evaluateAndAssertStringListExpressions(
                List.of(
                        "expression-user-assignment-filter-roles-targetrelation.xml",
                        "expression-user-assignment-filter-roles-hasrelation.xml",
                        "expression-user-assignment-filter-roles-hasownerrelation.xml"
                ),
                createUserScriptVariables(
                        "relation", "owner", PrimitiveType.STRING
                ),
                "c0c010c0-d34d-b33f-f00d-001111111111");
    }

    @Test
    public void testUserAssignmentFilterRolesTargetRelationOwnerQName() throws Exception {
        evaluateAndAssertStringListExpressions(
                List.of(
                        "expression-user-assignment-filter-roles-targetrelation.xml",
                        "expression-user-assignment-filter-roles-hasrelation.xml",
                        "expression-user-assignment-filter-roles-hasownerrelation.xml"
                ),
                createUserScriptVariables(
                        "relation", SchemaConstants.ORG_OWNER, PrimitiveType.QNAME
                ),
                "c0c010c0-d34d-b33f-f00d-001111111111");
    }

    @Test
    public void testUserAssignmentFilterRolesTargetRelationDefaultString() throws Exception {
        evaluateAndAssertStringListExpressions(
                List.of(
                        "expression-user-assignment-filter-roles-targetrelation.xml",
                        "expression-user-assignment-filter-roles-hasrelation.xml",
                        "expression-user-assignment-filter-roles-hasdefaultrelation.xml"
                ),
                createUserScriptVariables(
                        "relation", "default", PrimitiveType.STRING
                ),
                "c0c010c0-d34d-b33f-f00d-001111111112");
    }

    @Test
    public void testUserAssignmentFilterRolesTargetRelationDefaultQName() throws Exception {
        evaluateAndAssertStringListExpressions(
                List.of(
                        "expression-user-assignment-filter-roles-targetrelation.xml",
                        "expression-user-assignment-filter-roles-hasrelation.xml",
                        "expression-user-assignment-filter-roles-hasdefaultrelation.xml"
                ),
                createUserScriptVariables(
                        "relation", SchemaConstants.ORG_DEFAULT, PrimitiveType.QNAME
                ),
                "c0c010c0-d34d-b33f-f00d-001111111112");
    }


    @Test
    public void testUserLinkRefFirstOid() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-user-linkref-first-oid.xml",
                createUserScriptVariables(),
                "c0c010c0-d34d-b33f-f00d-ff1111111111");
    }

    @Test
    public void testUserExtensionMapString() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-user-extension-ship.xml",
                createUserScriptVariables(
                        "prop", "ship", PrimitiveType.STRING
                ),
                "Black Pearl");
    }

    @Test
    public void testUserExtensionMapQnameNoNamespace() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-user-extension-ship.xml",
                createUserScriptVariables(
                        "prop", new QName(null, "ship"), PrimitiveType.QNAME
                ),
                "Black Pearl");
    }

    @Test
    public void testUserExtensionMapQnameNamespace() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-user-extension-ship.xml",
                createUserScriptVariables(
                        "prop", new QName(NS_EXTENSION, "ship"), PrimitiveType.QNAME
                ),
                "Black Pearl");
    }

    @Test
    public void testUserAdministrativeStatusNullFalse() throws Exception {
        evaluateAndAssertBooleanScalarExpression(
                "expression-user-administrative-status-null.xml",
                createUserScriptVariables(),
                false);
    }

    @Test
    public void testUserAdministrativeStatusNullTrue1() throws Exception {
        PrismObject<UserType> userJack = prismContext.parseObject(USER_JACK_FILE);
        userJack.asObjectable().getActivation().setAdministrativeStatus(null);
        display("User before\n" + userJack.debugDump());
        evaluateAndAssertBooleanScalarExpression(
                "expression-user-administrative-status-null.xml",
                createVariables(
                        ExpressionConstants.VAR_FOCUS, userJack, userJack.getDefinition()
                ),
                true);
    }

    @Test
    public void testUserAdministrativeStatusNullTrue2() throws Exception {
        PrismObject<UserType> userJack = prismContext.parseObject(USER_JACK_FILE);
        userJack.asObjectable().setActivation(null);
        display("User before\n" + userJack.debugDump());
        evaluateAndAssertBooleanScalarExpression(
                "expression-user-administrative-status-null.xml",
                createVariables(
                        ExpressionConstants.VAR_FOCUS, userJack, userJack.getDefinition()
                ),
                true);
    }

    @Test
    public void testUserAdministrativeStatusNull1() throws Exception {
        PrismObject<UserType> userJack = prismContext.parseObject(USER_JACK_FILE);
        userJack.asObjectable().getActivation().setAdministrativeStatus(null);
        display("User before\n" + userJack.debugDump());
        VariablesMap variables = createVariables(
                ExpressionConstants.VAR_FOCUS, userJack, userJack.getDefinition()
        );
        List<PrismPropertyValue<String>> expressionResultList = executeScript(
                "expression-user-administrative-status.xml",
                DOMUtil.XSD_STRING, true, variables);
        PrismPropertyValue<String> expressionResult = asScalar(expressionResultList, getTestName());
        displayValue("Expression result", expressionResult);
        assertNull("Expression " + getTestName() + " resulted in NON null value" + expressionResult +
                " while expecting null", expressionResult);
    }

    @Test
    public void testUserAdministrativeStatusNull2() throws Exception {
        PrismObject<UserType> userJack = prismContext.parseObject(USER_JACK_FILE);
        userJack.asObjectable().setActivation(null);
        display("User before\n" + userJack.debugDump());
        VariablesMap variables = createVariables(
                ExpressionConstants.VAR_FOCUS, userJack, userJack.getDefinition()
        );
        List<PrismPropertyValue<String>> expressionResultList = executeScript(
                "expression-user-administrative-status.xml",
                DOMUtil.XSD_STRING, true, variables);
        PrismPropertyValue<String> expressionResult = asScalar(expressionResultList, getTestName());
        displayValue("Expression result", expressionResult);
        assertNull("Expression " + getTestName() + " resulted in NON null value" + expressionResult +
                " while expecting null", expressionResult);
    }

    @Test
    public void testExpressionListFunctionFoo() throws Exception {
        evaluateAndAssertStringListExpression(
                "expression-list-function.xml",
                createVariables(
                        "foo", "Foo", PrimitiveType.QNAME
                ),
                "Foo");
    }

    @Test
    public void testExpressionListFunctionNull() throws Exception {
        evaluateAndAssertStringListExpression(
                "expression-list-function.xml",
                createVariables(
                        "foo", null, PrimitiveType.QNAME
                )
                // expected no values (empty list)
        );
    }

    @Test
    public void testExpressionJoinMemberString() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-join-member.xml",
                createVariables(
                        "s1", "foo", PrimitiveType.STRING,
                        "s2", "bar", PrimitiveType.STRING
                ),
                "foobar");
    }

    @Test
    public void testExpressionJoinMemberStringNullMix() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-join-member.xml",
                createVariables(
                        "s1", "foo", PrimitiveType.STRING,
                        "s2", null, PrimitiveType.STRING
                ),
                "foo");
    }

    @Test
    public void testExpressionJoinMemberPolystring() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-join-member.xml",
                createVariables(
                        "s1", createPolyStringType("foo"), PolyStringType.COMPLEX_TYPE,
                        "s2", createPolyStringType("bar"), PolyStringType.COMPLEX_TYPE
                ),
                "foobar");
    }

    @Test
    public void testExpressionJoinGlobalString() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-join-global.xml",
                createVariables(
                        "s1", "foo", PrimitiveType.STRING,
                        "s2", "bar", PrimitiveType.STRING,
                        "separator", ",", PrimitiveType.STRING
                ),
                "foo,bar");
    }

    @Test
    public void testExpressionJoinGlobalPolystring() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-join-global.xml",
                createVariables(
                        "s1", createPolyStringType("foo"), PolyStringType.COMPLEX_TYPE,
                        "s2", createPolyStringType("bar"), PolyStringType.COMPLEX_TYPE,
                        "separator", ",", PrimitiveType.STRING
                ),
                "foo,bar");
    }

    @Test
    public void testExpressionJoinGlobalPolystringStringMix() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-join-global.xml",
                createVariables(
                        "s1", "foo", PrimitiveType.STRING,
                        "s2", createPolyStringType("bar"), PolyStringType.COMPLEX_TYPE,
                        "separator", ",", PrimitiveType.STRING
                ),
                "foo,bar");
    }

    @Test
    public void testExpressionJoinGlobalStringNullMix() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-join-global.xml",
                createVariables(
                        "s1", "foo", PrimitiveType.STRING,
                        "s2", null, PrimitiveType.STRING,
                        "separator", ",", PrimitiveType.STRING
                ),
                "foo");
    }


    @Test
    public void testExpressionQName() throws Exception {
        evaluateAndAssertQNameScalarExpression(
                "expression-qname.xml",
                createVariables(),
                new QName("foo"));
    }

    @Test
    public void testExpressionQNameAsString() throws Exception {
        evaluateAndAssertStringScalarExpressions(
                List.of(
                    "expression-foo.xml",
                    "expression-string-foo.xml"
                ),
                createVariables(
                        "foo", new QName("http://example.com/q/ns", "foo"), PrimitiveType.QNAME
                ),
                "http://example.com/q/ns#foo");
    }

    @Test
    public void testExpressionQNameParts() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-qname-parts.xml",
                createVariables(
                        "q", new QName("http://example.com/q/ns", "foo"), PrimitiveType.QNAME
                ),
                "http://example.com/q/ns - foo");
    }

    @Test
    public void testExpressionQNameNs() throws Exception {
        evaluateAndAssertQNameScalarExpression(
                "expression-qname-ns.xml",
                createVariables(),
                new QName(NS_EXTENSION,"foo"));
    }

    @Test
    public void testExpressionQNameEqualsQNameExactTrue() throws Exception {
        evaluateAndAssertBooleanScalarExpression(
                "expression-foo-equals-bar.xml",
                createVariables(
                        "foo", new QName("http://example.com/q/ns", "foo"), PrimitiveType.QNAME,
                        "bar", new QName("http://example.com/q/ns", "foo"), PrimitiveType.QNAME
                ),
                Boolean.TRUE);
    }

    @Test
    public void testExpressionQNameEqualsQNameExactFalse() throws Exception {
        evaluateAndAssertBooleanScalarExpression(
                "expression-foo-equals-bar.xml",
                createVariables(
                        "foo", new QName("http://example.com/q/ns", "foo"), PrimitiveType.QNAME,
                        "bar", new QName("http://example.com/q/ns", "bar"), PrimitiveType.QNAME
                ),
                Boolean.FALSE);
    }

    @Test
    public void testExpressionQNameEqualsQNameNoNsTrue() throws Exception {
        evaluateAndAssertBooleanScalarExpression(
                "expression-foo-equals-bar.xml",
                createVariables(
                        "foo", new QName("http://example.com/q/ns", "foo"), PrimitiveType.QNAME,
                        "bar", new QName(null, "foo"), PrimitiveType.QNAME
                ),
                Boolean.TRUE);
    }

    @Test
    public void testExpressionQNameEqualsQNameNoNsFalse() throws Exception {
        evaluateAndAssertBooleanScalarExpression(
                "expression-foo-equals-bar.xml",
                createVariables(
                        "foo", new QName("http://example.com/q/ns", "foo"), PrimitiveType.QNAME,
                        "bar", new QName(null, "bar"), PrimitiveType.QNAME
                ),
                Boolean.FALSE);
    }

    @Test
    public void testExpressionQNameEqualsStringTrue() throws Exception {
        evaluateAndAssertBooleanScalarExpression(
                "expression-foo-equals-bar.xml",
                createVariables(
                        "foo", new QName("http://example.com/q/ns", "foo"), PrimitiveType.QNAME,
                        "bar", "foo", PrimitiveType.STRING
                ),
                Boolean.TRUE);
    }

    @Test
    public void testExpressionQNameEqualsStringFalse() throws Exception {
        evaluateAndAssertBooleanScalarExpression(
                "expression-foo-equals-bar.xml",
                createVariables(
                        "foo", new QName("http://example.com/q/ns", "foo"), PrimitiveType.QNAME,
                        "bar", "bar", PrimitiveType.STRING
                ),
                Boolean.FALSE);
    }

    @Test
    public void testExpressionNullString() throws Exception {
        evaluateAndAssertBooleanScalarExpression(
                "expression-null.xml",
                createVariables(
                        "foo", null, String.class
                ),
                Boolean.TRUE);
    }

    @Test
    public void testExpressionNullUser() throws Exception {
        PrismObject<UserType> userJack = prismContext.parseObject(USER_JACK_FILE);
        evaluateAndAssertBooleanScalarExpression(
                "expression-null.xml",
                createVariables(
                        "foo", null, userJack.getDefinition()
                ),
                Boolean.TRUE);
    }

    @Test
    public void testExpressionNotNullString() throws Exception {
        evaluateAndAssertBooleanScalarExpression(
                "expression-null.xml",
                createVariables(
                        "foo", "BAR", String.class
                ),
                Boolean.FALSE);
    }

    @Test
    public void testExpressionNotNullUser() throws Exception {
        PrismObject<UserType> userJack = prismContext.parseObject(USER_JACK_FILE);
        evaluateAndAssertBooleanScalarExpression(
                "expression-null.xml",
                createVariables(
                        "foo", userJack, userJack.getDefinition()
                ),
                Boolean.FALSE);
    }

    @Test
    public void testSizeString() throws Exception {
        sizeTest(
                createVariables(
                        "foo", "FooBar", String.class
                ),
                6
        );
    }

    @Test
    public void testSizeStringEmpty() throws Exception {
        sizeTest(
                createVariables(
                        "foo", "", String.class
                ),
                0
        );
    }

    @Test
    public void testSizeStringNull() throws Exception {
        sizeTest(
                createVariables(
                        "foo", null, String.class
                ),
                0
        );
    }

    @Test
    public void testSizePolystring() throws Exception {
        sizeTest(
                createVariables(
                        "foo", createPolyStringType("FooBar"), PolyStringType.COMPLEX_TYPE
                ),
                6
        );
    }

    @Test
    public void testSizePolystringEmpty() throws Exception {
        sizeTest(
                createVariables(
                        "foo", createPolyStringType(""), PolyStringType.COMPLEX_TYPE
                ),
                0
        );
    }

    @Test
    public void testSizePolystringNull() throws Exception {
        sizeTest(
                createVariables(
                        "foo", null, PolyStringType.COMPLEX_TYPE
                ),
                0
        );
    }

    @Test
    public void testSizeList() throws Exception {
        PrismObject<UserType> userBarbossa = prismContext.parseObject(USER_BARBOSSA_FILE);
        sizeTest(
                createVariables(
                        "foo", userBarbossa.asObjectable().getOrganizationalUnit(), List.class
                ),
                1
        );
    }

    @Test
    public void testSizeListNull() throws Exception {
        sizeTest(
                createVariables(
                        "foo", null, List.class
                ),
                0
        );
    }

    private void sizeTest(VariablesMap variables, Integer expectedResult) throws Exception {
        evaluateAndAssertIntegerScalarExpression("expression-size.xml", variables, expectedResult);
    }

    @Test
    public void testSizeNil() throws Exception {
        evaluateAndAssertIntegerScalarExpression(
                "expression-size-nil.xml",
                createVariables(),
                0
        );
    }

    @Test
    public void testSingleString() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-single.xml",
                createVariables(
                        "foo", "Bar", String.class
                ),
                "Bar");
    }

    @Test
    public void testSingleNull() throws Exception {
        VariablesMap variables = createVariables(
                "foo", null, String.class
        );
        List<PrismPropertyValue<String>> expressionResultList = executeScript("expression-single.xml", DOMUtil.XSD_STRING, true, variables);
        PrismPropertyValue<String> expressionResult = asScalar(expressionResultList, getTestName());
        displayValue("Expression result", expressionResult);
        assertNull("Expression " + getTestName() + " resulted in NON-null value", expressionResult);
    }

    @Test
    public void testSingleOrgunitListEmpty() throws Exception {
        VariablesMap variables = createVariables(
                "foo", ImmutableList.of(), List.class
        );
        List<PrismPropertyValue<String>> expressionResultList = executeScript("expression-single.xml", DOMUtil.XSD_STRING, true, variables);
        PrismPropertyValue<String> expressionResult = asScalar(expressionResultList, getTestName());
        displayValue("Expression result", expressionResult);
        assertNull("Expression " + getTestName() + " resulted in NON-null value", expressionResult);
    }

    @Test
    public void testSingleOrgunitPropEmpty() throws Exception {
        PrismObject<UserType> userEmpty = prismContext.createObject(UserType.class);
        PrismProperty<Object> orgProp = userEmpty.findOrCreateProperty(UserType.F_ORGANIZATIONAL_UNIT);
        VariablesMap variables = createVariables(
                "foo", orgProp, orgProp.getDefinition()
        );
        List<PrismPropertyValue<String>> expressionResultList = executeScript("expression-single.xml", DOMUtil.XSD_STRING, true, variables);
        PrismPropertyValue<String> expressionResult = asScalar(expressionResultList, getTestName());
        displayValue("Expression result", expressionResult);
        assertNull("Expression " + getTestName() + " resulted in NON-null value", expressionResult);
    }

    @Test
    public void testSingleOrgunitListSingle() throws Exception {
        PrismObject<UserType> userBarbossa = prismContext.parseObject(USER_BARBOSSA_FILE);
        executeAndAssertStringScalarExpression(
                "expression-single.xml",
                createVariables(
                        "foo", userBarbossa.asObjectable().getOrganizationalUnit(), List.class
                ),
                "Ministry of Piracy");
    }

    @Test
    public void testSingleOrgunitPropertySingle() throws Exception {
        PrismObject<UserType> userBarbossa = prismContext.parseObject(USER_BARBOSSA_FILE);
        PrismProperty<PolyStringType> orgProp = userBarbossa.findProperty(UserType.F_ORGANIZATIONAL_UNIT);
        executeAndAssertStringScalarExpression(
                "expression-single.xml",
                createVariables(
                        "foo", orgProp, orgProp.getDefinition()
                ),
                "Ministry of Piracy");
    }

    @Test
    public void testSingleOrgunitListMulti() throws Exception {
        PrismObject<UserType> userJack = prismContext.parseObject(USER_JACK_FILE);
        try {
            executeAndAssertStringScalarExpression(
                    "expression-single.xml",
                    createVariables(
                            "foo", userJack.asObjectable().getOrganizationalUnit(), List.class
                    ),
                    "Ministry of Piracy");
            throw new RuntimeException("Unexpected success");
        } catch (ExpressionEvaluationException e) {
            displayException("Expected exception", e);
            assertTrue("Bad exception message: "+e.getMessage(), e.getMessage().contains("Attempt to get single value from a multi-valued property") );
        }
    }

    @Test
    public void testSingleOrgunitPropertyMulti() throws Exception {
        PrismObject<UserType> userJack = prismContext.parseObject(USER_JACK_FILE);
        PrismProperty<PolyStringType> orgProp = userJack.findProperty(UserType.F_ORGANIZATIONAL_UNIT);
        try {
            executeAndAssertStringScalarExpression(
                    "expression-single.xml",
                    createVariables(
                            "foo", orgProp, orgProp.getDefinition()
                    ),
                    "Ministry of Piracy");
            throw new RuntimeException("Unexpected success");
        } catch (ExpressionEvaluationException e) {
            displayException("Expected exception", e);
            assertTrue("Bad exception message: "+e.getMessage(), e.getMessage().contains("Attempt to get single value from a multi-valued property") );
        }
    }

    @Test
    public void testHelloGivenName() throws Exception {
        PrismObject<UserType> userJack = prismContext.parseObject(USER_JACK_FILE);
        PrismProperty<PolyStringType> prop = userJack.findProperty(UserType.F_GIVEN_NAME);
        executeAndAssertStringScalarExpression(
                "expression-hello.xml",
                createVariables(
                        "foo", prop, prop.getDefinition()
                ),
                "Hello Jack!");
    }

    @Test
    public void testHelloGivenNameValue() throws Exception {
        PrismObject<UserType> userJack = prismContext.parseObject(USER_JACK_FILE);
        PrismProperty<PolyStringType> prop = userJack.findProperty(UserType.F_GIVEN_NAME);
        executeAndAssertStringScalarExpression(
                "expression-hello.xml",
                createVariables(
                        "foo", prop.getValue(), prop.getDefinition()
                ),
                "Hello Jack!");
    }


    @Test
    public void testAssignmentDescription() throws Exception {
        PrismObject<UserType> userJack = prismContext.parseObject(USER_JACK_FILE);
        PrismContainer<AssignmentType> cont = userJack.findContainer(UserType.F_ASSIGNMENT);
        executeAndAssertStringScalarExpression(
                "expression-assignment-description.xml",
                createVariables(
                        "foo", cont.getValues().get(0), cont.getDefinition()
                ),
                "Hear and learn: First assignment");
    }

    @Test
    public void testLinkRefOid() throws Exception {
        PrismObject<UserType> userJack = prismContext.parseObject(USER_JACK_FILE);
        PrismReference ref = userJack.findReference(UserType.F_LINK_REF);
        executeAndAssertStringScalarExpression(
                "expression-linkref-oid.xml",
                createVariables(
                        "foo", ref.getValues().get(0), ref.getDefinition()
                ),
                "The number of the beast is c0c010c0-d34d-b33f-f00d-ff1111111111");
    }

    @Test
    public void testReFindStringMatch() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-refind.xml",
                createVariables(
                        "text", "tel. 4321 or 6543", PrimitiveType.STRING,
                        "regex", "\\d+", PrimitiveType.STRING
                ),
                "4321");
    }

    @Test
    public void testReFindStringNoMatch() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-refind.xml",
                createVariables(
                        "text", "nothing to see here", PrimitiveType.STRING,
                        "regex", "\\d+", PrimitiveType.STRING
                ),
                null);
    }

    @Test
    public void testReFindStringNull() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-refind.xml",
                createVariables(
                        "text", null, PrimitiveType.STRING,
                        "regex", "\\d+", PrimitiveType.STRING
                ),
                null);
    }

    @Test
    public void testReFindPolyStringMatch() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-refind.xml",
                createVariables(
                        "text", createPolyStringType("tel. 4321 or 6543"), PolyStringType.COMPLEX_TYPE,
                        "regex", "\\d+", PrimitiveType.STRING
                ),
                "4321");
    }

    @Test
    public void testReFindPolyStringNoMatch() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-refind.xml",
                createVariables(
                        "text", createPolyStringType("nothing to see here"), PolyStringType.COMPLEX_TYPE,
                        "regex", "\\d+", PrimitiveType.STRING
                ),
                null);
    }


    @Test
    public void testReFindAllStringMatch() throws Exception {
        evaluateAndAssertStringListExpression(
                "expression-refindall.xml",
                createVariables(
                        "text", "tel. 4321 or 6543", PrimitiveType.STRING,
                        "regex", "\\d+", PrimitiveType.STRING
                ),
                "4321", "6543");
    }


    @Test
    public void testReFindAllStringNoMatch() throws Exception {
        evaluateAndAssertStringListExpression(
                "expression-refindall.xml",
                createVariables(
                        "text", "nothing to see here", PrimitiveType.STRING,
                        "regex", "\\d+", PrimitiveType.STRING
                )
                /* empty list expected */);
    }

    @Test
    public void testReFindAllPolyStringMatch() throws Exception {
        evaluateAndAssertStringListExpression(
                "expression-refindall.xml",
                createVariables(
                        "text", createPolyStringType("tel. 4321 or 6543"), PolyStringType.COMPLEX_TYPE,
                        "regex", "\\d+", PrimitiveType.STRING
                ),
                "4321", "6543");
    }


    @Test
    public void testReFindAllPolyStringNoMatch() throws Exception {
        evaluateAndAssertStringListExpression(
                "expression-refindall.xml",
                createVariables(
                        "text", createPolyStringType("nothing to see here"), PolyStringType.COMPLEX_TYPE,
                        "regex", "\\d+", PrimitiveType.STRING
                )
                /* empty list expected */);
    }

    @Test
    public void testReFindAllStringNull() throws Exception {
        evaluateAndAssertStringListExpression(
                "expression-refindall.xml",
                createVariables(
                        "text", null, PrimitiveType.STRING,
                        "regex", "\\d+", PrimitiveType.STRING
                )
                /* empty list expected */);
    }

    @Test
    public void testReReplaceString() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-rereplace.xml",
                createVariables(
                        "text", "tel. 4321 or 6543", PrimitiveType.STRING,
                        "regex", "\\d+", PrimitiveType.STRING,
                        "replacement", "X", PrimitiveType.STRING
                ),
                "tel. X or X");
    }


    @Test
    public void testExpressionParseGivenName() throws Exception {
        expressionParseNameTest(
                "expression-parse-given-name.xml", "Radovan:Radovan");
    }

    @Test
    public void testExpressionParseFamilyName() throws Exception {
        expressionParseNameTest(
                "expression-parse-family-name.xml", "Semančík:Semančík");
    }

    @Test
    public void testExpressionParseAdditionalName() throws Exception {
        expressionParseNameTest(
                "expression-parse-additional-name.xml", ":");
    }

    @Test
    public void testExpressionParseNickName() throws Exception {
        expressionParseNameTest(
                "expression-parse-nick-name.xml", "Gildir:Gildir");
    }

    @Test
    public void testExpressionParseHonorificPrefix() throws Exception {
        expressionParseNameTest(
                "expression-parse-honorific-prefix.xml", "Ing.:Ing.");
    }

    @Test
    public void testExpressionParseHonorificSuffix() throws Exception {
        expressionParseNameTest(
                "expression-parse-honorific-suffix.xml", "PhD.:PhD.");
    }

    private void expressionParseNameTest(String fileName, String expecetedResult) throws Exception {
        executeAndAssertStringScalarExpression(
                fileName,
                createVariables(
                        "foo", FULL_NAME_RS, PrimitiveType.STRING
                ),
                expecetedResult);

        executeAndAssertStringScalarExpression(
                fileName,
                createVariables(
                        "foo", createPolyStringType(FULL_NAME_RS), PolyStringType.COMPLEX_TYPE
                ),
                expecetedResult);
    }

    @Test
    public void testTimestamp() throws Exception {

        // WHEN
        ScriptExpressionEvaluatorType scriptType = parseScriptType("expression-timestamp.xml");
        List<PrismPropertyValue<XMLGregorianCalendar>> expressionResultList =
                executeScript(scriptType, DOMUtil.XSD_DATETIME, true,
                        createVariables(
                                "eta", XmlTypeConverter.createXMLGregorianCalendarFromIso8601("2023-12-25T12:34:56.000Z"), PrimitiveType.DATETIME,
                                "diff", XmlTypeConverter.createDuration("PT1H15M"), PrimitiveType.DURATION
                        ),
                        getTestName(), createOperationResult());

        // THEN
        PrismPropertyValue<XMLGregorianCalendar> expressionResult = asScalar(expressionResultList, getTestName());
        displayValue("Expression result", expressionResult);
        assertNotNull("Expression " + getTestName() + " resulted in null value)", expressionResult);
        assertEquals("Expression " + getTestName() + " resulted in wrong value",
                XmlTypeConverter.createXMLGregorianCalendarFromIso8601("2023-12-25T13:49:56.000Z"), expressionResult.getValue());
    }

    @Test
    public void testNow() throws Exception {

        XMLGregorianCalendar startTs = clock.currentTimeXMLGregorianCalendar();

        // WHEN
        ScriptExpressionEvaluatorType scriptType = parseScriptType("expression-now.xml");
        List<PrismPropertyValue<XMLGregorianCalendar>> expressionResultList =
                executeScript(scriptType, DOMUtil.XSD_DATETIME, true,
                        createVariables(),
                        getTestName(), createOperationResult());

        // THEN
        XMLGregorianCalendar endTs = clock.currentTimeXMLGregorianCalendar();
        PrismPropertyValue<XMLGregorianCalendar> expressionResult = asScalar(expressionResultList, getTestName());
        displayValue("Expression result", expressionResult);
        assertNotNull("Expression " + getTestName() + " resulted in null value)", expressionResult);
        TestUtil.assertBetween("Timestamp gone wrong", startTs, endTs, expressionResult.getValue());
    }

    @Test
    public void testTimestampSodEodLocal() throws Exception {

        // WHEN
        XMLGregorianCalendar timestamp = XmlTypeConverter.createXMLGregorianCalendarFromIso8601("2023-12-25T12:34:56.000Z");
        ZonedDateTime zdtSod = timestamp
                .toGregorianCalendar()
                .toZonedDateTime()
                .withZoneSameInstant(ZoneId.systemDefault())
                .toLocalDate()
                .atStartOfDay()
                .atZone(ZoneId.systemDefault())
                .withZoneSameInstant(ZoneId.of("Z"));

        ZonedDateTime zdtEod = timestamp
                .toGregorianCalendar()
                .toZonedDateTime()
                .withZoneSameInstant(ZoneId.systemDefault())
                .toLocalDate()
                .atTime(LocalTime.MAX)
                .atZone(ZoneId.systemDefault())
                .withZoneSameInstant(ZoneId.of("Z"));

        XMLGregorianCalendar tsSod = XmlTypeConverter.createXMLGregorianCalendar(timestamp);
        tsSod.setTime(0, 0, 0, 0);
        XMLGregorianCalendar tsEod = XmlTypeConverter.createXMLGregorianCalendar(timestamp);
        tsEod.setTime(23, 59, 59, 999);

        executeAndAssertStringScalarExpression(
                "expression-timestamp-sod-eod-local.xml",
                createVariables(
                        "eta", timestamp, PrimitiveType.DATETIME
                ),
                XmlTypeConverter.createXMLGregorianCalendar(zdtSod) + " -- " + timestamp
                        + " -- " + XmlTypeConverter.createXMLGregorianCalendar(zdtEod));
    }

    @Test
    public void testTimestampSodEodZulu() throws Exception {

        // WHEN
        XMLGregorianCalendar timestamp = XmlTypeConverter.createXMLGregorianCalendarFromIso8601("2023-12-25T12:34:56.000Z");

        executeAndAssertStringScalarExpression(
                "expression-timestamp-sod-eod-zulu.xml",
                createVariables(
                        "eta", timestamp, PrimitiveType.DATETIME
                ),
                "2023-12-25T00:00:00.000Z -- 2023-12-25T12:34:56.000Z -- 2023-12-25T23:59:59.999Z");
    }

    @Test
    public void testTimestampLongAgo() throws Exception {
        evaluateAndAssertDateTimeScalarExpression(
                "expression-timestamp-long-ago.xml",
                createVariables(),
                XmlTypeConverter.createXMLGregorianCalendarFromIso8601("1970-01-01T00:00:00.000Z")
        );
    }

    @Test
    public void testTimestampFarAhead() throws Exception {
        evaluateAndAssertDateTimeScalarExpression(
                "expression-timestamp-far-ahead.xml",
                createVariables(),
                XmlTypeConverter.createXMLGregorianCalendarFromIso8601("9999-12-31T23:59:59.000Z")
        );
    }

    @Test
    public void testTimestampFormatParse() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-timestamp-format-parse.xml",
                createVariables(
                        "input", "25.12.2025 12:34:56", PrimitiveType.STRING
                ),
                "12/25/25 12.34.56");
    }

    @Test
    public void testTimestampFormatParseFunc() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-timestamp-format-parse-func.xml",
                createVariables(
                        "input", "25.12.2025 12:34:56", PrimitiveType.STRING
                ),
                "12/25/25 12.34.56");
    }

    @Test
    public void testTimestampStrxtime() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-timestamp-strxtime.xml",
                createVariables(
                        "input", "25.12.2025 12:33:44", PrimitiveType.STRING
                ),
                "12/25/2025 12.33.44");
    }

    @Test
    public void testTimestampStrxtimeFunc() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-timestamp-strxtime-func.xml",
                createVariables(
                        "input", "25.12.2025 12:33:44", PrimitiveType.STRING
                ),
                "12/25/2025 12.33.44");
    }

    @Test
    public void testTimestampEpochSeconds() throws Exception {
        evaluateAndAssertLongScalarExpression(
                "expression-timestamp-epoch-second.xml",
                createVariables(
                        "t", XmlTypeConverter.createXMLGregorianCalendarFromIso8601("2026-07-15T12:34:56.987Z"), PrimitiveType.DATETIME
                ),
                1784118896L
        );
    }

    @Test
    public void testTimestampEpochMillis() throws Exception {
        evaluateAndAssertLongScalarExpression(
                "expression-timestamp-epoch-millisecond.xml",
                createVariables(
                        "t", XmlTypeConverter.createXMLGregorianCalendarFromIso8601("2026-07-15T12:34:56.987Z"), PrimitiveType.DATETIME
                ),
                1784118896987L
        );
    }

    @Test
    public void testTimestampNanos() throws Exception {
        evaluateAndAssertLongScalarExpression(
                "expression-timestamp-nanos.xml",
                createVariables(
                        "t", XmlTypeConverter.createXMLGregorianCalendarFromIso8601("2026-07-15T12:34:56.987Z"), PrimitiveType.DATETIME
                ),
                987000000L
        );
    }

    /**
     * Situation: name of variable (ldap) is the same as a function prefix (ldap.composeDn).
     * This test is checking that the expression interprets this correctly.
     */
    @Test
    public void testLdapVarMaskingString() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-ldap-compose-dn-mask.xml",
                createVariables(
                        "foo", createPolyStringType("Foo"), PolyStringType.COMPLEX_TYPE,
                        "bar", "FooBar", PrimitiveType.STRING,
                        "ldap", "ouch", PrimitiveType.STRING
                ),
                "cn=Foo,o=FooBar - ouch");
    }

    /**
     * Situation: name of variable (ldap) is the same as a function prefix (ldap.composeDn).
     * This test is checking that the expression interprets this correctly.
     */
    @Test
    public void testLdapVarMaskingUser() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-ldap-compose-dn-mask.xml",
                createVariables(
                        "foo", createPolyStringType("Foo"), PolyStringType.COMPLEX_TYPE,
                        "bar", "FooBar", PrimitiveType.STRING,
                        "ldap",
                        MiscSchemaUtil.createObjectReference(USER_JACK_OID, UserType.COMPLEX_TYPE),
                        // We want 'focus' variable to contain user object, not the reference. We want the reference resolved.
                        prismContext.getSchemaRegistry().findObjectDefinitionByCompileTimeClass(UserType.class)
                ),
                "cn=Foo,o=FooBar - user:c0c010c0-d34d-b33f-f00d-111111111111(jack)");
    }

    @Test
    public void testLdapComposeDn() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-ldap-compose-dn.xml",
                createVariables(
                        "foo", createPolyStringType("Foo"), PolyStringType.COMPLEX_TYPE,
                        "bar", "FooBar", PrimitiveType.STRING
                ),
                "cn=Foo,o=FooBar");
    }

    @Test
    public void testLdapComposeDnWithSuffix() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-ldap-compose-dn-with-suffix.xml",
                createVariables(
                        "foo", createPolyStringType("Foo"), PolyStringType.COMPLEX_TYPE,
                        "bar", "dc=example,dc=com", PrimitiveType.STRING
                ),
                "cn=Foo,dc=example,dc=com");
    }

    @Test
    public void testLdapHashPasswordString() throws Exception {
        String output = evaluateStringScalarExpression(
                "expression-ldap-hash-password.xml",
                createVariables(
                        "password", "nbusr123", PrimitiveType.STRING,
                        "alg", "SSHA", PrimitiveType.STRING
                ));
        assertTrue("Wrong password format: "+output, output.startsWith("{SSHA}"));
    }

    @Test
    public void testLdapHashPasswordBytes() throws Exception {
        String output = evaluateStringScalarExpression(
                "expression-ldap-hash-password.xml",
                createVariables(
                        "password",  "nbusr123".getBytes(), PrimitiveType.BASE64BINARY,
                        "alg", "SSHA", PrimitiveType.STRING
                ));
        assertTrue("Wrong password format: "+output, output.startsWith("{SSHA}"));
    }

    @Test
    public void testLdapHashPasswordProtectedString() throws Exception {
        String output = evaluateStringScalarExpression(
                "expression-ldap-hash-password.xml",
                createVariables(
                        "password", createProtectedStringType("nbusr123"), ProtectedStringType.COMPLEX_TYPE,
                        "alg", "SSHA", PrimitiveType.STRING
                ));
        assertTrue("Wrong password format: "+output, output.startsWith("{SSHA}"));
    }

    @Test
    public void testLdapDetermineSingleAttributeValue() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-ldap-determine-single-attribute-value.xml",
                createVariables(),
                "bar");
    }


    @Test
    public void testEncryptString() throws Exception {
        encryptTest(
            createVariables(
                    "psswd", "nbusr123", PrimitiveType.STRING
            ), "nbusr123");
    }

    @Test
    public void testEncryptPolyString() throws Exception {
        encryptTest(
                createVariables(
                        "psswd", createPolyStringType("changeMe!"), PolyStringType.COMPLEX_TYPE
                ), "changeMe!");
    }

    private void encryptTest(VariablesMap variables, String expectedResult) throws Exception {
        encryptDecryptTest("expression-encrypt.xml", variables, expectedResult);
    }

    private void encryptDecryptTest(String filename, VariablesMap variables, String expectedResult) throws Exception {
        OperationResult opResult = createOperationResult();
        ScriptExpressionEvaluatorType scriptType = parseScriptType(filename);
        List<PrismPropertyValue<ProtectedStringType>> expressionResultList =
                executeScript(scriptType, ProtectedStringType.COMPLEX_TYPE, true, variables, getTestName(), opResult);
        PrismPropertyValue<ProtectedStringType> expressionResult = asScalar(expressionResultList, getTestName());
        displayValue("Expression result", expressionResult);
        assertNotNull("Expression resulted in null value", expressionResult);
        ProtectedStringType expressionResultValue = expressionResult.getValue();
        String decryptedValue = protector.decryptString(expressionResultValue);
        assertEquals("Expression resulted in wrong value", expectedResult, decryptedValue);
    }

    @Test
    public void testEncryptDecryptString() throws Exception {
        encryptDecryptTest(
                "expression-encrypt-decrypt.xml",
                createVariables(
                        "psswd", createProtectedStringType("Alice"), ProtectedStringType.COMPLEX_TYPE
                ),
                "Alice2");
    }


    @Test
    public void testLogErrorSingle() throws Exception {
        LogfileTestTailer tailer = prepareTailer("f00");
        executeAndAssertStringScalarExpression(
                "expression-log-error.xml",
                createVariables(
                        "foo", "f00", PrimitiveType.STRING
                ),
                "f00");
        assertTailer(tailer);
    }

    @Test
    public void testLogErrorMulti() throws Exception {
        LogfileTestTailer tailer = prepareTailer("f11/b4r");
        evaluateAndAssertStringListExpression(
                "expression-log-error-multi.xml",
                createVariables(
                        "foo", "f11", PrimitiveType.STRING,
                        "bar", "b4r", PrimitiveType.STRING
                ),
                "f11", "b4r");
        assertTailer(tailer);
    }

    @Test
    public void testLogWarnSingle() throws Exception {
        LogfileTestTailer tailer = prepareTailer("f00");
        executeAndAssertStringScalarExpression(
                "expression-log-warn.xml",
                createVariables(
                        "foo", "f00", PrimitiveType.STRING
                ),
                "f00");
        assertTailer(tailer);
    }

    @Test
    public void testLogWarnMulti() throws Exception {
        LogfileTestTailer tailer = prepareTailer("f11/b4r");
        evaluateAndAssertStringListExpression(
                "expression-log-warn-multi.xml",
                createVariables(
                        "foo", "f11", PrimitiveType.STRING,
                        "bar", "b4r", PrimitiveType.STRING
                ),
                "f11", "b4r");
        assertTailer(tailer);
    }

    @Test
    public void testLogInfoSingle() throws Exception {
        LogfileTestTailer tailer = prepareTailer("f00");
        executeAndAssertStringScalarExpression(
                "expression-log-info.xml",
                createVariables(
                        "foo", "f00", PrimitiveType.STRING
                ),
                "f00");
        assertTailer(tailer);
    }

    @Test
    public void testLogInfoMulti() throws Exception {
        LogfileTestTailer tailer = prepareTailer("f11/b4r");
        evaluateAndAssertStringListExpression(
                "expression-log-info-multi.xml",
                createVariables(
                        "foo", "f11", PrimitiveType.STRING,
                        "bar", "b4r", PrimitiveType.STRING
                ),
                "f11", "b4r");
        assertTailer(tailer);
    }

    @Test
    public void testLogDebugSingle() throws Exception {
        LogfileTestTailer tailer = prepareTailer("f00");
        executeAndAssertStringScalarExpression(
                "expression-log-debug.xml",
                createVariables(
                        "foo", "f00", PrimitiveType.STRING
                ),
                "f00");
        assertTailer(tailer);
    }

    @Test
    public void testLogDebugMulti() throws Exception {
        LogfileTestTailer tailer = prepareTailer("f11/b4r");
        evaluateAndAssertStringListExpression(
                "expression-log-debug-multi.xml",
                createVariables(
                        "foo", "f11", PrimitiveType.STRING,
                        "bar", "b4r", PrimitiveType.STRING
                ),
                "f11", "b4r");
        assertTailer(tailer);
    }

    @Test
    public void testLogTraceSingle() throws Exception {
        LogfileTestTailer tailer = prepareTailer("f00");
        executeAndAssertStringScalarExpression(
                "expression-log-trace.xml",
                createVariables(
                        "foo", "f00", PrimitiveType.STRING
                ),
                "f00");
        assertTailer(tailer);
    }

    @Test
    public void testLogTraceMulti() throws Exception {
        LogfileTestTailer tailer = prepareTailer("f11/b4r");
        evaluateAndAssertStringListExpression(
                "expression-log-trace-multi.xml",
                createVariables(
                        "foo", "f11", PrimitiveType.STRING,
                        "bar", "b4r", PrimitiveType.STRING
                ),
                "f11", "b4r");
        assertTailer(tailer);
    }


    private LogfileTestTailer prepareTailer(String expected) throws IOException {
        LogfileTestTailer tailer = new LogfileTestTailer(LogExpressionFunctions.EXPRESSION_LOGGER_NAME);
        tailer.tail();
        tailer.setExpecteMessage(String.format("EXPRESSion TeStLoG =%s=", expected));
        return tailer;
    }

    private void assertTailer(LogfileTestTailer tailer) throws IOException {
        tailer.tail();
        tailer.assertExpectedMessage();
    }

    @Test
    public void testDebugDumpObject() throws Exception {
        PrismObject<UserType> userJack = prismContext.parseObject(USER_JACK_FILE);
        String expressionResult = evaluateStringScalarExpression(
                "expression-debug-dump.xml",
                createVariables(
                        "foo", userJack, userJack.getDefinition()
                )
        );
        assertTrue("Wrong result start",
                expressionResult.startsWith("user: (c0c010c0-d34d-b33f-f00d-111111111111, UserType)"));
        assertTrue("Result too short",
                expressionResult.length() > 200);
    }

    @Test
    public void testDebugDumpMulti() throws Exception {
        PrismObject<UserType> userJack = prismContext.parseObject(USER_JACK_FILE);
        PrismProperty<PolyStringType> orgProp = userJack.findProperty(UserType.F_ORGANIZATIONAL_UNIT);
        String expressionResult = evaluateStringScalarExpression(
                "expression-debug-dump.xml",
                createVariables(
                        "foo", orgProp, orgProp.getDefinition()
                )
        );
        assertEquals("Expression " + getTestName() + " resulted in wrong values",
                "[PolyString(Leaders,leaders)PolyString(Followers,followers)]",
                expressionResult.replaceAll("[\\s]+", ""));
    }

    @Test
    public void testMapDefaultNull() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-map-default-null.xml",
                createVariables(),
                "HELLO");
    }

    @Test
    public void testStrange1Foobar() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-strange-1.xml",
                createVariables(
                        "input", "foobar", PrimitiveType.STRING
                ),
                "foobar");
    }

    @Test
    public void testStrange1SpaceFoobar() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-strange-1.xml",
                createVariables(
                        "input", " foobar", PrimitiveType.STRING
                ),
                "foobar");
    }

    @Test
    public void testStrange1Null() throws Exception {
        executeAndAssertStringScalarNullExpression(
                "expression-strange-1.xml",
                createVariables(
                        "input", null, PrimitiveType.STRING
                ));
    }

    @Test
    public void testConditionalNullStringFoobar() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-conditional-nil-string.xml",
                createVariables(
                        "input", "foobar", PrimitiveType.STRING
                ),
                "We have foobar");
    }

    @Test
    public void testConditionalNullStringNull() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-conditional-nil-string.xml",
                createVariables(
                        "input", null, PrimitiveType.STRING
                ),
                null);
    }


    @Test
    public void testConditionalStringNullFoobar() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-conditional-string-nil.xml",
                createVariables(
                        "input", "foobar", PrimitiveType.STRING
                ),
                "We have foobar");
    }

    @Test
    public void testHasAdministrativeStatusHas() throws Exception {
        PrismObject<UserType> userJack = prismContext.parseObject(USER_JACK_FILE);
        evaluateAndAssertBooleanScalarExpression(
                "expression-has-administrativestatus.xml",
                createVariables(
                        ExpressionConstants.VAR_FOCUS, userJack, userJack.getDefinition()
                ),
                true);
    }

    @Test
    public void testHasAdministrativeStatusNullStatus() throws Exception {
        PrismObject<UserType> userJack = prismContext.parseObject(USER_JACK_FILE);
        userJack.asObjectable().getActivation().setDisableReason("foo"); // To keep the activation container
        userJack.asObjectable().getActivation().setAdministrativeStatus(null);
        evaluateAndAssertBooleanScalarExpression(
                "expression-has-administrativestatus.xml",
                createVariables(
                        ExpressionConstants.VAR_FOCUS, userJack, userJack.getDefinition()
                ),
                false);
    }

    @Test
    public void testHasAdministrativeStatusNullFocus() throws Exception {
        PrismObject<UserType> userJack = prismContext.parseObject(USER_JACK_FILE);
        evaluateAndAssertBooleanScalarExpression(
                "expression-has-administrativestatus.xml",
                createVariables(
                        ExpressionConstants.VAR_FOCUS, null, userJack.getDefinition()
                ),
                false);
    }

    /** Enum property accessed as a field is a string with its schema value, as in XML (`enabled`). */
    @Test
    public void testAdministrativeStatusEqualsEnabled() throws Exception {
        PrismObject<UserType> userJack = prismContext.parseObject(USER_JACK_FILE);
        evaluateAndAssertBooleanScalarExpression(
                "expression-administrative-status-eq-enabled.xml",
                createVariables(
                        ExpressionConstants.VAR_FOCUS, userJack, userJack.getDefinition()
                ),
                true);
    }

    // PATH

    static private final ItemPath PATH_ASSIGNMENT_3_TARGET_REF = ItemPath.create(UserType.F_ASSIGNMENT, new IdItemPathSegment(3L), AssignmentType.F_TARGET_REF);
    static private final String PATH_ASSIGNMENT_3_TARGET_REF_STRING = "assignment[3]/targetRef";

    @Test
    public void testPathAsString() throws Exception {
        evaluateAndAssertStringScalarExpressions(
                List.of(
                    "expression-foo.xml",
                    "expression-string-foo.xml"
                ),
                createVariables(
                        "foo", PATH_ASSIGNMENT_3_TARGET_REF, ItemPathType.COMPLEX_TYPE
                ),
                PATH_ASSIGNMENT_3_TARGET_REF_STRING);
    }

    @Test
    public void testPathPlusString() throws Exception {
        executeAndAssertStringScalarExpression(
        "expression-foo-plus-bar.xml",
                createVariables(
                        "foo", PATH_ASSIGNMENT_3_TARGET_REF, ItemPathType.COMPLEX_TYPE,
                        "bar", "BAR", PrimitiveType.STRING
                ),
                PATH_ASSIGNMENT_3_TARGET_REF_STRING + "BAR");
    }

    @Test
    public void testStringPlusPath() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-foo-plus-bar.xml",
                createVariables(
                        "foo", "FOO", PrimitiveType.STRING,
                        "bar", PATH_ASSIGNMENT_3_TARGET_REF, ItemPathType.COMPLEX_TYPE
                ),
                "FOO" + PATH_ASSIGNMENT_3_TARGET_REF_STRING);
    }

    @Test
    public void testPathEqualsStringTrue() throws Exception {
        evaluateAndAssertBooleanScalarExpression(
                "expression-foo-equals-bar.xml",
                createVariables(
                        "foo", PATH_ASSIGNMENT_3_TARGET_REF, ItemPathType.COMPLEX_TYPE,
                        "bar", PATH_ASSIGNMENT_3_TARGET_REF_STRING, PrimitiveType.STRING
                ),
                 true);
    }

    @Test
    public void testPathEqualsStringFalse() throws Exception {
        evaluateAndAssertBooleanScalarExpression(
                "expression-foo-equals-bar.xml",
                createVariables(
                        "foo", PATH_ASSIGNMENT_3_TARGET_REF, ItemPathType.COMPLEX_TYPE,
                        "bar", "nah", PrimitiveType.STRING
                ),
                false);
    }

    @Test
    public void testStringEqualsPathTrue() throws Exception {
        evaluateAndAssertBooleanScalarExpression(
                "expression-foo-equals-bar.xml",
                createVariables(
                        "foo", PATH_ASSIGNMENT_3_TARGET_REF_STRING, PrimitiveType.STRING,
                        "bar", PATH_ASSIGNMENT_3_TARGET_REF, ItemPathType.COMPLEX_TYPE
                ),
                true);
    }

    @Test
    public void testStringEqualsPathFalse() throws Exception {
        evaluateAndAssertBooleanScalarExpression(
                "expression-foo-equals-bar.xml",
                createVariables(
                        "foo", PATH_ASSIGNMENT_3_TARGET_REF_STRING, PrimitiveType.STRING,
                        "bar", "nah", ItemPathType.COMPLEX_TYPE
                ),
                false);
    }

    @Test
    public void testQNameEqualsPathTrueFull() throws Exception {
        evaluateAndAssertBooleanScalarExpression(
                "expression-foo-equals-bar.xml",
                createVariables(
                        "foo", UserType.F_NAME, PrimitiveType.QNAME,
                        "bar", ItemPath.create(UserType.F_NAME), ItemPathType.COMPLEX_TYPE
                ),
                true);
    }

    @Test
    public void testQNameEqualsPathTruePartial() throws Exception {
        evaluateAndAssertBooleanScalarExpression(
                "expression-foo-equals-bar.xml",
                createVariables(
                        "foo", UserType.F_NAME, PrimitiveType.QNAME,
                        "bar", ItemPath.create(UserType.F_NAME.getLocalPart()), ItemPathType.COMPLEX_TYPE
                ),
                true);
    }

    @Test
    public void testQNameEqualsPathFalse() throws Exception {
        evaluateAndAssertBooleanScalarExpression(
                "expression-foo-equals-bar.xml",
                createVariables(
                        "foo", UserType.F_NAME, PrimitiveType.QNAME,
                        "bar", ItemPath.create(UserType.F_TITLE), ItemPathType.COMPLEX_TYPE
                ),
                false);
    }

    @Test
    public void testPathEqualsQNameTrueFull() throws Exception {
        evaluateAndAssertBooleanScalarExpression(
                "expression-foo-equals-bar.xml",
                createVariables(
                        "foo", ItemPath.create(UserType.F_NAME), ItemPathType.COMPLEX_TYPE,
                        "bar", UserType.F_NAME, PrimitiveType.QNAME
                ),
                true);
    }

    @Test
    public void testPathEqualsQNameTruePartial() throws Exception {
        evaluateAndAssertBooleanScalarExpression(
                "expression-foo-equals-bar.xml",
                createVariables(
                        "foo", ItemPath.create(UserType.F_NAME.getLocalPart()), ItemPathType.COMPLEX_TYPE,
                        "bar", UserType.F_NAME, PrimitiveType.QNAME
                ),
                true);
    }

    @Test
    public void testPathEqualsQNameFalse() throws Exception {
        evaluateAndAssertBooleanScalarExpression(
                "expression-foo-equals-bar.xml",
                createVariables(
                        "foo", ItemPath.create(UserType.F_NAME), ItemPathType.COMPLEX_TYPE,
                        "bar", UserType.F_HONORIFIC_PREFIX, PrimitiveType.QNAME
                ),
                false);
    }

    @Test
    public void testPathEqualsPathTruePartial() throws Exception {
        evaluateAndAssertBooleanScalarExpression(
                "expression-foo-equals-bar.xml",
                createVariables(
                        "foo", ItemPath.create(UserType.F_NAME.getLocalPart()), ItemPathType.COMPLEX_TYPE,
                        "bar", ItemPath.create(UserType.F_NAME), ItemPathType.COMPLEX_TYPE
                ),
                true);
    }

    @Test
    public void testPathSize() throws Exception {
        evaluateAndAssertIntegerScalarExpression(
                "expression-size.xml",
                createVariables(
                        "foo", PATH_ASSIGNMENT_3_TARGET_REF, ItemPathType.COMPLEX_TYPE
                ),
                3);
    }

    @Test
    public void testPathSegments() throws Exception {
        evaluateAndAssertStringListExpression(
                "expression-path-segments.xml",
                createVariables(
                        "foo", PATH_ASSIGNMENT_3_TARGET_REF, ItemPathType.COMPLEX_TYPE
                ),
                QNameUtil.qNameToUri(UserType.F_ASSIGNMENT), "3", QNameUtil.qNameToUri(AssignmentType.F_TARGET_REF));
    }

    @Test
    public void testPathConstructorString() throws Exception {
        ItemPathType expressionResult = evaluateScalarExpression(
                "expression-itempath-string.xml",
                createVariables(
                        "foo", PATH_ASSIGNMENT_3_TARGET_REF_STRING, PrimitiveType.STRING
                ),
                ItemPathType.COMPLEX_TYPE);
        assertTrue("Expression " + getTestName() + " resulted in wrong value", PATH_ASSIGNMENT_3_TARGET_REF.equivalent(expressionResult.getItemPath()));
    }

    @Test
    public void testPathConstructorList() throws Exception {
        ItemPathType expressionResult = evaluateScalarExpression(
                "expression-itempath-list.xml",
                createVariables(
                        "s1", ItemPath.toName(PATH_ASSIGNMENT_3_TARGET_REF.getSegment(0)).getLocalPart(), PrimitiveType.STRING,
                        "s2", ItemPath.toId(PATH_ASSIGNMENT_3_TARGET_REF.getSegment(1)), PrimitiveType.LONG,
                        "s3", ItemPath.toName(PATH_ASSIGNMENT_3_TARGET_REF.getSegment(2)).getLocalPart(), PrimitiveType.STRING
                ),
                ItemPathType.COMPLEX_TYPE);
        assertTrue("Expression " + getTestName() + " resulted in wrong value", PATH_ASSIGNMENT_3_TARGET_REF.equivalent(expressionResult.getItemPath()));
    }

    // AUDIT & DELTAS

    @Test
    public void testAuditTargetOid() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-audit-target-oid.xml",
                createAuditVariables(this::produceAddDelta),
                USER_JACK_OID);
    }

    @Test
    public void testAuditDeltaObejctOid() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-audit-delta-object-oid.xml",
                createAuditVariables(this::produceAddDelta),
                USER_JACK_OID);
    }

    @Test
    public void testAuditDeltaDeltaOid() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-audit-delta-delta-oid.xml",
                createAuditVariables(this::produceAddDelta),
                USER_JACK_OID);
    }

    @Test
    public void testAuditDeltaDeltaObjectAddName() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-audit-delta-delta-object-add-name.xml",
                createAuditVariables(this::produceAddDelta),
                "jack");
    }

    @Test
    public void testAuditDeltaDeltaObjectAddMix() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-audit-delta-delta-object-add-mix.xml",
                createAuditVariables(this::produceAddDelta),
                "ADD jack(c0c010c0-d34d-b33f-f00d-111111111111): success");
    }

    @Test
    public void testAuditDeltaDeltaObjectDeleteMix() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-audit-delta-delta-object-add-mix.xml",
                createAuditVariables(this::produceDeleteDelta),
                "DELETE [none](c0c010c0-d34d-b33f-f00d-111111111111): success");
    }

    @Test
    public void testAuditDeltaDeltaItemDeltaSizeAdd() throws Exception {
        evaluateAndAssertIntegerScalarExpression(
                "expression-audit-delta-delta-item-delta-size.xml",
                createAuditVariables(this::produceAddDelta),
                0);
    }

    @Test
    public void testAuditDeltaDeltaItemDeltaSizeModify() throws Exception {
        evaluateAndAssertIntegerScalarExpression(
                "expression-audit-delta-delta-item-delta-size.xml",
                createAuditVariables(this::produceModifyDelta),
                2);
    }

    @Test
    public void testAuditDeltaDeltaItemDelta0Path() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-audit-delta-delta-item-delta-0-path.xml",
                createAuditVariables(this::produceModifyDelta),
                UserType.F_TITLE.getLocalPart());
    }

    @Test
    public void testAuditDeltaDeltaItemDelta0ValuesToReplace() throws Exception {
        evaluateAndAssertStringListExpression(
                "expression-audit-delta-delta-item-delta-0-replace.xml",
                createAuditVariables(this::produceModifyDelta),
                "Captain");
    }

    @Test
    public void testAuditDeltaExecutionResultStatus() throws Exception {
        executeAndAssertStringScalarExpression(
                "expression-audit-delta-result-status.xml",
                createAuditVariables(this::produceAddDelta),
                OperationResultStatusType.SUCCESS.value());
    }

    @Test
    public void testAuditDeltaDeltaHasDeltaForPathFalse() throws Exception {
        evaluateAndAssertBooleanScalarExpressions(
                List.of(
                    "expression-audit-delta-delta-hasdeltafor.xml",
                    "expression-audit-delta-hasdeltafor.xml"
                ),
                createAuditVariables(this::produceModifyDelta,
                        "path", PATH_ASSIGNMENT_3_TARGET_REF, ItemPathType.COMPLEX_TYPE),
                false);
    }

    @Test
    public void testAuditDeltaDeltaHasDeltaForStringTrue() throws Exception {
        evaluateAndAssertBooleanScalarExpressions(
                List.of(
                        "expression-audit-delta-delta-hasdeltafor.xml",
                        "expression-audit-delta-hasdeltafor.xml"
                ),
                createAuditVariables(this::produceModifyDelta,
                        "path", UserType.F_TITLE.getLocalPart(), PrimitiveType.STRING),
                true);
    }

    @Test
    public void testAuditDeltaDeltaHasDeltaForQNameTrue() throws Exception {
        evaluateAndAssertBooleanScalarExpressions(
                List.of(
                        "expression-audit-delta-delta-hasdeltafor.xml",
                        "expression-audit-delta-hasdeltafor.xml"
                ),
                createAuditVariables(this::produceModifyDelta,
                        "path", UserType.F_TITLE, PrimitiveType.QNAME),
                true);
    }

    @Test
    public void testAuditDeltaDeltaEstimateNewValuesModifyTitle() throws Exception {
        evaluateAndAssertStringListExpression(
        "expression-audit-delta-delta-estimatenewvaluesfor.xml",
                createAuditVariables(this::produceModifyDelta,
                        "path", UserType.F_TITLE, PrimitiveType.QNAME),
                "Captain");
    }

    @Test
    public void testAuditDeltaDeltaEstimateChangedValuesModifyTitle() throws Exception {
        evaluateAndAssertStringListExpression(
                "expression-audit-delta-delta-estimatechangedvaluesfor.xml",
                createAuditVariables(this::produceModifyDelta,
                        "path", UserType.F_TITLE, PrimitiveType.QNAME),
                "Captain");
    }

    @Test
    public void testProportionalPercentageWithFullDefinition() throws Exception {
        Function<Float, VariablesMap> vars = value -> createVariables(
                "proportional",
                new IntegerStatType().percentage(value),
                prismContext.getSchemaRegistry().findContainerDefinitionByCompileTimeClass(IntegerStatType.class));
        evaluateAndAssertBooleanScalarExpression("expression-proportional-percentage.xml", vars.apply(7.0f), true);
        evaluateAndAssertBooleanScalarExpression("expression-proportional-percentage.xml", vars.apply(3.0f), false);
    }

    @Test
    public void testProportionalPercentageWithSimpleDefinition() throws Exception {
        Function<Float, VariablesMap> vars = value -> createVariables(
                "proportional",
                new IntegerStatType().percentage(value),
                IntegerStatType.class);
        evaluateAndAssertBooleanScalarExpression("expression-proportional-percentage.xml", vars.apply(7.0f), true);
        evaluateAndAssertBooleanScalarExpression("expression-proportional-percentage.xml", vars.apply(3.0f), false);
    }

    @Test
    public void testProportionalValueWithSimpleDefinition() throws Exception {
        Function<Integer, VariablesMap> vars = value -> createVariables(
                "proportional",
                new IntegerStatType().value(value),
                IntegerStatType.class);
        evaluateAndAssertBooleanScalarExpression("expression-proportional-value.xml", vars.apply(7), true);
        evaluateAndAssertBooleanScalarExpression("expression-proportional-value.xml", vars.apply(3), false);
    }

    @Test void testPasswordPolicy() throws Exception {
        testPasswordPolicySingle(USER_JACK_FILE, "jack", false); // matches name & given name
        testPasswordPolicySingle(USER_JACK_FILE, "sparrow", false); // matches family name
        testPasswordPolicySingle(USER_JACK_FILE, "jackie", false); // matches additional name
        testPasswordPolicySingle(USER_JACK_FILE, "nbusr123", true); // doesn't match any
        testPasswordPolicySingle(USER_JACK_FILE, "", true); // "containsIgnoreCase" treats empty string as not contained in anything
        testPasswordPolicySingle(USER_JACK_FILE, null, true); // probably correct, code path is the same as above
        testPasswordPolicySingle(USER_BARBOSSA_FILE, "aaa", true); // barbossa has no additional name
        testPasswordPolicySingle(GENERIC_OBJECT_FILE, "aaa", true); // not a user
        testPasswordPolicySingle(GENERIC_OBJECT_FILE, "generic123", false); // not a user, but matches name
        testPasswordPolicySingle(null, "test", true);
    }

    private void testPasswordPolicySingle(File objectFile, String inputValue, boolean expectedResult) throws Exception {
        PrismObject<?> object = objectFile != null ? prismContext.parseObject(objectFile) : null;
        evaluateAndAssertBooleanScalarExpression(
                "expression-password-policy.xml",
                createVariables(
                        ExpressionConstants.VAR_OBJECT, object, object != null ? object.getDefinition() : ObjectType.class,
                        ExpressionConstants.VAR_INPUT, inputValue, String.class),
                expectedResult);
    }

    @FunctionalInterface
    public interface DeltaProducer<O extends ObjectType> {
        ObjectDelta<O> produce(PrismObject<? extends ObjectType> object) throws SchemaException;
    }

    protected <O extends ObjectType> VariablesMap createAuditVariables(DeltaProducer<O> deltaProducer, Object... additionalVariables) throws SchemaException, IOException {
        PrismObject<UserType> userJack = prismContext.parseObject(USER_JACK_FILE);
        PrismContainerValue<AuditEventRecordType> auditEventRecord = createAuditEventRecord(userJack);
        //noinspection unchecked
        fillDeltaOperation(auditEventRecord, (PrismObject<O>)userJack, deltaProducer);
        ArrayList<Object> vars = new ArrayList<>(Arrays.asList(additionalVariables));
        vars.addAll(List.of(
                ExpressionConstants.VAR_OBJECT, auditEventRecord, auditEventRecord.getDefinition(),
                ExpressionConstants.VAR_ACTOR, userJack, userJack.getDefinition()
        ));
        return createVariables(vars.toArray());
    }

    private <O extends ObjectType> void fillDeltaOperation(
            PrismContainerValue<AuditEventRecordType> auditEventRecord,
            PrismObject<O> object,
            DeltaProducer<O> deltaProducer) throws SchemaException {
        ObjectDelta<O> delta = deltaProducer.produce(object);
        auditEventRecord.asContainerable()
                .beginDelta()
                    .objectOid(object.getOid())
                    .objectName(object.getName().getOrig())
                    .objectDelta(DeltaConvertor.toObjectDeltaType(delta))
                    .beginExecutionResult()
                        .message("Success")
                        .operation("foo.bar.op")
                        .status(OperationResultStatusType.SUCCESS);
    }

    private <O extends ObjectType> ObjectDelta<O> produceAddDelta(PrismObject<O> object) throws SchemaException {
        ObjectDelta<O> delta = prismContext.deltaFor(object.getCompileTimeClass()).asObjectDelta(object.getOid());
        delta.setOid(object.getOid());
        delta.setChangeType(ChangeType.ADD);
        delta.setObjectToAdd(object);
        return delta;
    }

    private <O extends ObjectType> ObjectDelta<O> produceModifyDelta(PrismObject<O> object) throws SchemaException {
        ObjectDelta<O> delta = prismContext.deltaFor(object.getCompileTimeClass()).asObjectDelta(object.getOid());
        delta.setOid(object.getOid());
        delta.setChangeType(ChangeType.MODIFY);
        delta.addModificationReplaceProperty(UserType.F_TITLE, PolyString.fromOrig("Captain"));
        delta.addModificationAddProperty(UserType.F_ORGANIZATION, PolyString.fromOrig("Brethren of the Coast"));
        return delta;
    }

    private <O extends ObjectType> ObjectDelta<O> produceDeleteDelta(PrismObject<O> object) throws SchemaException {
        ObjectDelta<O> delta = prismContext.deltaFor(object.getCompileTimeClass()).asObjectDelta(object.getOid());
        delta.setOid(object.getOid());
        delta.setChangeType(ChangeType.DELETE);
        return delta;
    }

    protected <T extends ObjectType> PrismContainerValue<AuditEventRecordType> createAuditEventRecord(PrismObject<T> target) throws SchemaException {
        PrismContainerDefinition<AuditEventRecordType> def = prismContext.getSchemaRegistry().findContainerDefinitionByType(AuditEventRecordType.COMPLEX_TYPE);
        PrismContainer<AuditEventRecordType> container = def.instantiate();
        PrismContainerValue<AuditEventRecordType> auditEventRecordPCV = container.createNewValue();
        AuditEventRecordType auditEventRecord = auditEventRecordPCV.asContainerable();
        auditEventRecord
                .targetRef(target.getOid(), target.getDefinition().getTypeName());
        return auditEventRecordPCV;
    }

    // CACHING

    @Test
    public void testCaching() throws Exception {
        // We need to start with a clean slate
        initializeScriptExecutors();
        InternalMonitor.reset();

        assertScriptMonitor(0, 0, "init");

        executeCachingScript(
                "expression-string-ascii.xml",
                createVariables(
                        "foo", "FoôBÁR", PrimitiveType.STRING
                ),
                "FooBAR",
                1, 1, "1-string");

        // Should be cached. Same code, same variables.
        executeCachingScript(
                "expression-string-ascii.xml",
                createVariables(
                        "foo", "FoôBÁR", PrimitiveType.STRING
                ),
                "FooBAR",
                1, 2, "2-string");

        // Should NOT be cached. Same code, but different variable type.
        executeCachingScript(
                "expression-string-ascii.xml",
                createVariables(
                        "foo", createPolyStringType("FoôBÁR"), PolyStringType.COMPLEX_TYPE
                ),
                "FooBAR",
                2, 3, "3-polystring");

        // Should be cached now.
        executeCachingScript(
                "expression-string-ascii.xml",
                createVariables(
                        "foo", createPolyStringType("FoôBÁR"), PolyStringType.COMPLEX_TYPE
                ),
                "FooBAR",
                2, 4, "4-polystring");

        // Should still be cached.
        executeCachingScript(
                "expression-string-ascii.xml",
                createVariables(
                        "foo", "FoôBÁR", PrimitiveType.STRING
                ),
                "FooBAR",
                2, 5, "5-string");


        // TODO: different return type
        // TODO: different expression profile
    }

    @SuppressWarnings({ "UnusedReturnValue", "SameParameterValue" })
    private long executeCachingScript(String filename, VariablesMap variables, String expectedResult,
            int expCompilations, int expExecutions, String desc)
            throws SchemaException, SecurityViolationException, ExpressionEvaluationException,
            ObjectNotFoundException, CommunicationException, ConfigurationException, IOException {
        long startTime = System.nanoTime();
        executeAndAssertStringScalarExpression(filename, variables, expectedResult);
        long endTime = System.nanoTime();
        long duration = endTime-startTime;
        display("CACHE etime " + duration + "ns : " + desc);
        assertScriptMonitor(expCompilations, expExecutions, desc);
        return duration;
    }


    /**
     * This is mostly just a symbolic test.
     * We are setting up a generic Java class (Poison) in a variable.
     * We are checking here that the drink() method of that class cannot be executed.
     * If it was executed, it throws a specific exception that we could detect in exception message.
     */
    @Test
    public void testDrinkPoison() throws Exception {
        Poison poison = new Poison();

        // WHEN
        try {
            executeAndAssertStringScalarExpression(
                    "expression-poison-drink.xml",
                    createPoisonVariables(poison),
                    "");

            AssertJUnit.fail("Unexpected success");

        } catch (ExpressionEvaluationException ex) {
            // THEN
            assertFalse("Expected that exception message will NOT contain " + Poison.POISON_DRINK_ERROR_MESSAGE +
                    ", but it did. It was: " + ex.getMessage(), ex.getMessage().contains(Poison.POISON_DRINK_ERROR_MESSAGE));
        }

    }

    protected VariablesMap createPoisonVariables(Poison poison) {
        return createVariables(
                VAR_POISON, poison, Poison.class);
    }

    /**
     * Make sure that there is a meaningful error - even if sandbox is applied.
     */
    @Test
    public void testSyntaxError() throws Exception {
        Poison poison = new Poison();

        // WHEN
        try {
            executeAndAssertStringScalarExpression(
                    "expression-syntax-error.xml",
                    createPoisonVariables(poison),
                    RESULT_POISON_OK);

        } catch (ExpressionEvaluationException e) {
            // THEN
            displayValue("Exception", e);
            assertTrue("Unexpected exception message" + e.getMessage(), e.getMessage().contains("token recognition error"));
        }
    }

    /** MEL scripts should be executable even with `safeScriptingLanguagesOnly = true` */
    @Test
    public void testInRestrictedMode() throws CommonException, IOException {
        switchToRestrictedMode();
        try {
            executeSimpleScript();
            // should succeed, because the MEL is safe
        } finally {
            switchToUnrestrictedMode();
        }
    }
}
