/*
 * Copyright (C) 2010-2023 Evolveum and contributors
 *
 * Licensed under the EUPL-1.2 or later.
 */

package com.evolveum.midpoint.model.common.stringpolicy;

import java.util.*;

import org.apache.commons.lang3.mutable.MutableBoolean;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import com.evolveum.midpoint.model.api.validator.StringLimitationResult;
import com.evolveum.midpoint.model.common.ModelCommonBeans;
import com.evolveum.midpoint.prism.*;
import com.evolveum.midpoint.prism.crypto.Protector;
import com.evolveum.midpoint.prism.path.ItemName;
import com.evolveum.midpoint.prism.path.ItemPath;
import com.evolveum.midpoint.repo.common.expression.ExpressionFactory;
import com.evolveum.midpoint.repo.common.expression.ExpressionUtil;
import com.evolveum.midpoint.schema.ResultHandler;
import com.evolveum.midpoint.schema.constants.ExpressionConstants;
import com.evolveum.midpoint.schema.constants.SchemaConstants;
import com.evolveum.midpoint.schema.expression.VariablesMap;
import com.evolveum.midpoint.schema.result.OperationResult;
import com.evolveum.midpoint.schema.util.LocalizationUtil;
import com.evolveum.midpoint.task.api.Task;
import com.evolveum.midpoint.util.LocalizableMessage;
import com.evolveum.midpoint.util.LocalizableMessageBuilder;
import com.evolveum.midpoint.util.exception.*;
import com.evolveum.midpoint.util.logging.Trace;
import com.evolveum.midpoint.util.logging.TraceManager;
import com.evolveum.midpoint.xml.ns._public.common.common_3.*;
import com.evolveum.prism.xml.ns._public.types_3.ItemPathType;
import com.evolveum.prism.xml.ns._public.types_3.PolyStringTranslationType;
import com.evolveum.prism.xml.ns._public.types_3.PolyStringType;

/**
 * Checks string values against the string policy.
 *
 * Provides both "brief" {@link #checkExpressionsAndProhibitions(String, OperationResult)} and "full" checks
 * ({@link #checkFully(String, OperationResult)}); the former are to be used e.g. to check generated values
 * for aspects that we cannot guarantee when generating.
 *
 * NOTE: Not using {@link ModelCommonBeans} because of low-level tests where that component is not available.
 */
class ValueChecker {

    private static final Trace LOGGER = TraceManager.getTrace(ValueChecker.class);

    private static final String KEY_PROHIBITED_VALUE_EQUALS = "ValuePolicy.prohibitedValue.equals";
    private static final String KEY_PROHIBITED_VALUE_SUBSTRING = "ValuePolicy.prohibitedValue.substring";
    private static final String KEY_PROHIBITED_VALUE_HELP_EQUALS = "ValuePolicy.prohibitedValue.help.equals";
    private static final String KEY_PROHIBITED_VALUE_HELP_SUBSTRING = "ValuePolicy.prohibitedValue.help.substring";
    private static final String KEY_PROHIBITED_VALUE_ITEM_PREFIX = "ValuePolicy.prohibitedValue.item.";

    @NotNull private final StringPolicy stringPolicy;

    @Nullable private final ProhibitedValuesType prohibitedValues;
    @Nullable private final ObjectBasedValuePolicyOriginResolver<?> originResolver;
    @NotNull private final String shortDesc;
    @NotNull private final Protector protector;
    @NotNull private final ExpressionFactory expressionFactory;
    @NotNull private final Task task;

    @NotNull private final ProhibitedValueMatcherFactory prohibitedValueMatcherFactory;

    /** Matchers created for the prohibited items, one per item, so that the configuration is read only once. */
    @NotNull private final Map<ProhibitedValueItemType, ProhibitedValueMatcher> prohibitedValueMatchers =
            new IdentityHashMap<>();

    ValueChecker(
            @NotNull StringPolicy stringPolicy,
            @Nullable ProhibitedValuesType prohibitedValues,
            @Nullable ObjectBasedValuePolicyOriginResolver<?> originResolver,
            @NotNull String shortDesc,
            @NotNull Protector protector,
            @NotNull ExpressionFactory expressionFactory,
            @NotNull Task task) {
        this.stringPolicy = stringPolicy;
        this.prohibitedValues = prohibitedValues;
        this.originResolver = originResolver;
        this.shortDesc = shortDesc;
        this.protector = protector;
        this.expressionFactory = expressionFactory;
        this.task = task;
        this.prohibitedValueMatcherFactory = new ProhibitedValueMatcherFactory(
                protector, s -> PrismContext.get().getDefaultPolyStringNormalizer().normalize(s));
    }

    private @NotNull ProhibitedValueMatcher getProhibitedValueMatcher(@NotNull ProhibitedValueItemType item)
            throws ConfigurationException {
        ProhibitedValueMatcher matcher = prohibitedValueMatchers.get(item);
        if (matcher == null) {
            matcher = prohibitedValueMatcherFactory.create(
                    item, prohibitedValues != null ? prohibitedValues.getDefaultMatching() : null);
            prohibitedValueMatchers.put(item, matcher);
        }
        return matcher;
    }

    private @NotNull ItemPath getItemPath(@NotNull ProhibitedValueItemType item) throws SchemaException {
        ItemPathType itemPathType = item.getPath();
        if (itemPathType == null) {
            throw new SchemaException("No item path defined in prohibited item in " + shortDesc);
        }
        return itemPathType.getItemPath();
    }

    /**
     * Name of the item shown to the user: `display/label` if set, otherwise the localization key
     * `ValuePolicy.prohibitedValue.item.<last path segment>` with the segment itself as the fallback.
     */
    private @NotNull PolyStringType getItemLabel(@NotNull ProhibitedValueItemType item) throws SchemaException {
        DisplayType display = item.getDisplay();
        if (display != null && display.getLabel() != null) {
            return display.getLabel();
        }
        ItemPath itemPath = getItemPath(item);
        ItemName lastName = itemPath.lastName();
        String segment = lastName != null ? lastName.getLocalPart() : itemPath.toString();

        PolyStringType label = new PolyStringType(segment);
        PolyStringTranslationType translation = new PolyStringTranslationType();
        translation.setKey(KEY_PROHIBITED_VALUE_ITEM_PREFIX + segment);
        translation.setFallback(segment);
        label.setTranslation(translation);
        return label;
    }

    /**
     * Converts the label to a message, as poly strings used as message arguments are not translated in GUI operation
     * results, and only their `orig` is kept when the message is serialized (REST, stored operation results).
     *
     * Labels with `lang` or with translation arguments cannot be converted without loss, so they are used as they are.
     */
    private static @NotNull Object asMessageArgument(@NotNull PolyStringType label) {
        PolyStringTranslationType translation = label.getTranslation();
        if (label.getLang() != null && !label.getLang().isEmpty()
                || translation != null && !translation.getArgument().isEmpty()) {
            return label;
        }
        return new LocalizableMessageBuilder()
                .key(translation != null ? translation.getKey() : null)
                .fallbackMessage(label.getOrig())
                .build();
    }

    boolean checkExpressionsAndProhibitions(@NotNull String value, @NotNull OperationResult result)
            throws SchemaException, ObjectNotFoundException, ExpressionEvaluationException,
            CommunicationException, ConfigurationException, SecurityViolationException, SubscriptionComplianceException {
        return new Operation(value)
                .executeForExpressionsAndProhibitions(result);
    }

    List<StringLimitationResult> checkFully(@NotNull String value, @NotNull OperationResult result)
            throws SchemaException, ObjectNotFoundException, ExpressionEvaluationException,
            CommunicationException, ConfigurationException, SecurityViolationException, SubscriptionComplianceException {
        return new Operation(value)
                .executeFully(result);
    }

    /** Single "value check" operation. */
    class Operation {

        /** Value being checked. */
        @NotNull private final String value;

        /** Value decomposed into characters. */
        @NotNull private final Set<Character> distinctCharacters;

        /** Result of the operation. Used only for {@link #executeFully(OperationResult)}. */
        @NotNull private final List<StringLimitationResult> resultList = new ArrayList<>();

        Operation(@NotNull String value) {
            this.value = value;
            this.distinctCharacters = StringPolicyUtils.stringAsCharacters(value);
        }

        /**
         * Quick check used when generating values.
         *
         * It only returns the verdict and does not fill the {@link #resultList}. That is why the dictionary
         * is checked directly by {@link #isCommonPassword()} and not by {@link #testDictionary()},
         * which records a limitation result.
         */
        boolean executeForExpressionsAndProhibitions(OperationResult result)
                throws SchemaException, ObjectNotFoundException, ExpressionEvaluationException,
                CommunicationException, ConfigurationException, SecurityViolationException, SubscriptionComplianceException {
            if (!checkExpressions(result)) {
                LOGGER.trace("Check expression returned false for value in {}", shortDesc);
                return false;
            }
            if (!checkProhibitedValues(result)) {
                LOGGER.trace("Value is prohibited in {}", shortDesc);
                return false;
            }
            if (isCommonPassword()) {
                LOGGER.trace("Value is a common password in {}", shortDesc);
                return false;
            }
            return true;
        }

        List<StringLimitationResult> executeFully(OperationResult result)
                throws SchemaException, ExpressionEvaluationException, CommunicationException, SecurityViolationException,
                ConfigurationException, ObjectNotFoundException, SubscriptionComplianceException {

            testLength();
            testMinimalUniqueCharacters();
            testProhibitedValues(result);
            testDictionary();
            testCheckExpression(result);
            testCharacterClasses();

            return resultList;
        }

        /** Returns false if the value is prohibited by any of the items. Used by the quick check. */
        private boolean checkProhibitedValues(OperationResult result)
                throws SchemaException, ObjectNotFoundException, ExpressionEvaluationException,
                CommunicationException, ConfigurationException, SecurityViolationException, SubscriptionComplianceException {

            if (prohibitedValues == null || originResolver == null) {
                return true;
            }
            for (ProhibitedValueItemType item : prohibitedValues.getItem()) {
                if (isProhibitedBy(item, result)) {
                    return false;
                }
            }
            return true;
        }

        /** Whether the value matches any value of the item, on any of the objects given by the item origin. */
        private <R extends ObjectType> boolean isProhibitedBy(ProhibitedValueItemType item, OperationResult result)
                throws SchemaException, ObjectNotFoundException, ExpressionEvaluationException,
                CommunicationException, ConfigurationException, SecurityViolationException, SubscriptionComplianceException {

            assert originResolver != null;

            ItemPath itemPath = getItemPath(item);
            ProhibitedValueMatcher matcher = getProhibitedValueMatcher(item);
            MutableBoolean prohibited = new MutableBoolean(false);

            ResultHandler<R> handler = (object, lResult) -> {

                // Not providing own operation result, as the processing is minimal here.

                PrismProperty<Object> objectProperty = object.findProperty(itemPath);
                if (objectProperty == null) {
                    return true;
                }

                if (matcher.matches(value, objectProperty.getRealValues())) {
                    // The value itself must never get into the log.
                    LOGGER.trace("Value is prohibited by item {} ({}) in {}", itemPath, item.getOrigin(), shortDesc);
                    prohibited.setValue(true);
                    return false;
                }

                return true;
            };
            originResolver.resolve(item, handler, shortDesc, task, result);

            return prohibited.booleanValue();
        }

        /** See also {@link #testCharacterClass(StringPolicy.CharacterClassLimitation)}. */
        private void testLength() {
            int requiredMinLength = stringPolicy.getMinLength();
            Integer requiredMaxLength = stringPolicy.getDeclaredMaxLength();
            int requiredMaxLengthEffective = stringPolicy.getEffectiveMaxLength();

            if (requiredMinLength == 0 && requiredMaxLength == null) {
                return;
            }

            StringLimitationResult limResult = new StringLimitationResult();

            PolyStringType name = new PolyStringType("characters");
            PolyStringTranslationType translation = new PolyStringTranslationType();
            translation.setKey("ValuePolicy.characters");
            name.setTranslation(translation);
            limResult.setName(name);

            limResult.setMinOccurs(requiredMinLength);
            if (value.length() < requiredMinLength) {
                limResult.recordFailure(new LocalizableMessageBuilder()
                        .key("ValuePolicy.minimalSizeNotMet")
                        .arg(requiredMinLength)
                        .arg(value.length())
                        .build());
            }

            limResult.setMaxOccurs(requiredMaxLength);
            if (value.length() > requiredMaxLengthEffective) {
                limResult.recordFailure(new LocalizableMessageBuilder()
                        .key("ValuePolicy.maximalSizeExceeded")
                        .arg(requiredMaxLengthEffective)
                        .arg(value.length())
                        .build());
            }
            addResult(limResult);
        }

        private void testMinimalUniqueCharacters() {
            int requiredMinUniqueChars = stringPolicy.getMinUniqueChars();
            if (requiredMinUniqueChars == 0) {
                return;
            }

            StringLimitationResult limResult = new StringLimitationResult();

            PolyStringType name = new PolyStringType("unique characters");
            PolyStringTranslationType translation = new PolyStringTranslationType();
            translation.setKey("ValuePolicy.uniqueCharacters");
            name.setTranslation(translation);
            limResult.setName(name);

            limResult.setMinOccurs(requiredMinUniqueChars);

            if (distinctCharacters.size() < requiredMinUniqueChars) {
                limResult.recordFailure(new LocalizableMessageBuilder()
                        .key("ValuePolicy.minimalUniqueCharactersNotMet")
                        .arg(requiredMinUniqueChars)
                        .arg(distinctCharacters.size())
                        .build());
            }
            addResult(limResult);
        }

        /**
         * Items without matching configuration (legacy) are reported together as one limitation with a generic message,
         * as before 4.12. Each item with matching configuration is reported as its own limitation named after the item,
         * so that the user knows which attribute the value must not be equal to or contain.
         */
        private void testProhibitedValues(OperationResult result)
                throws SchemaException, ObjectNotFoundException, ExpressionEvaluationException,
                CommunicationException, ConfigurationException, SecurityViolationException, SubscriptionComplianceException {

            if (prohibitedValues == null || originResolver == null) {
                return;
            }

            List<ProhibitedValueItemType> legacyItems = new ArrayList<>();
            List<StringLimitationResult> itemResults = new ArrayList<>();

            for (ProhibitedValueItemType item : prohibitedValues.getItem()) {
                if (getProhibitedValueMatcher(item) instanceof ConfiguredProhibitedValueMatcher configured) {
                    itemResults.add(testProhibitedValueItem(item, configured, result));
                } else {
                    legacyItems.add(item);
                }
            }

            // Without any configured item, the result is the same as before 4.12 (even for no items at all).
            if (!legacyItems.isEmpty() || itemResults.isEmpty()) {
                addResult(testLegacyProhibitedValueItems(legacyItems, result));
            }
            itemResults.forEach(this::addResult);
        }

        private StringLimitationResult testLegacyProhibitedValueItems(
                List<ProhibitedValueItemType> items, OperationResult result)
                throws SchemaException, ObjectNotFoundException, ExpressionEvaluationException,
                CommunicationException, ConfigurationException, SecurityViolationException, SubscriptionComplianceException {

            StringLimitationResult limResult = new StringLimitationResult();
            PolyStringType name = new PolyStringType("prohibited value");
            PolyStringTranslationType translation = new PolyStringTranslationType();
            translation.setKey("ValuePolicy.prohibitedValueName");
            name.setTranslation(translation);
            limResult.setName(name);
            PolyStringType help = new PolyStringType("");
            PolyStringTranslationType helpTranslation = new PolyStringTranslationType();
            helpTranslation.setKey("ValuePolicy.prohibitedValue");
            help.setTranslation(helpTranslation);
            limResult.setHelp(help);

            for (ProhibitedValueItemType item : items) {
                if (isProhibitedBy(item, result)) {
                    limResult.recordFailure(new LocalizableMessageBuilder()
                            .key("ValuePolicy.prohibitedValue")
                            .build());
                }
            }
            return limResult;
        }

        private StringLimitationResult testProhibitedValueItem(
                ProhibitedValueItemType item, ConfiguredProhibitedValueMatcher matcher, OperationResult result)
                throws SchemaException, ObjectNotFoundException, ExpressionEvaluationException,
                CommunicationException, ConfigurationException, SecurityViolationException, SubscriptionComplianceException {

            PolyStringType label = getItemLabel(item);
            boolean substring = matcher.isSubstring();

            StringLimitationResult limResult = new StringLimitationResult();
            limResult.setName(label);

            DisplayType display = item.getDisplay();
            if (display != null && display.getHelp() != null) {
                limResult.setHelp(display.getHelp());
            } else {
                PolyStringType help = new PolyStringType("");
                PolyStringTranslationType helpTranslation = new PolyStringTranslationType();
                helpTranslation.setKey(substring ? KEY_PROHIBITED_VALUE_HELP_SUBSTRING : KEY_PROHIBITED_VALUE_HELP_EQUALS);
                help.setTranslation(helpTranslation);
                limResult.setHelp(help);
            }

            if (isProhibitedBy(item, result)) {
                // No fallback message here: REST would return it instead of the translated one.
                limResult.recordFailure(new LocalizableMessageBuilder()
                        .key(substring ? KEY_PROHIBITED_VALUE_SUBSTRING : KEY_PROHIBITED_VALUE_EQUALS)
                        .arg(asMessageArgument(label))
                        .build());
            }
            return limResult;
        }

        private boolean isCommonPassword() {
            return !stringPolicy.isValidAgainstDictionaries(value);
        }

        private void testDictionary() {
            if (!stringPolicy.isDictionaryCheckEnabled()) {
                return;
            }

            StringLimitationResult limResult = new StringLimitationResult();
            PolyStringType name = new PolyStringType("common password");
            PolyStringTranslationType translation = new PolyStringTranslationType();
            translation.setKey("ValuePolicy.commonPasswordName");
            name.setTranslation(translation);
            limResult.setName(name);
            PolyStringType help = new PolyStringType("");
            PolyStringTranslationType helpTranslation = new PolyStringTranslationType();
            helpTranslation.setKey("ValuePolicy.commonPassword");
            help.setTranslation(helpTranslation);
            limResult.setHelp(help);

            if (isCommonPassword()) {
                limResult.recordFailure(new LocalizableMessageBuilder()
                        .key("ValuePolicy.commonPassword")
                        .build());
            }
            addResult(limResult);
        }

        private void testCheckExpression(OperationResult result)
                throws SchemaException, ObjectNotFoundException, ExpressionEvaluationException, CommunicationException,
                ConfigurationException, SecurityViolationException, SubscriptionComplianceException {

            for (CheckExpressionType checkExpression : stringPolicy.getCheckExpressions()) {
                ExpressionType expression = checkExpression.getExpression();
                if (expression == null) {
                    continue;
                }
                StringLimitationResult limResult = new StringLimitationResult();
                PolyStringType name = null;
                if (checkExpression.getDisplay() != null) {
                    name = checkExpression.getDisplay().getLabel();
                    limResult.setHelp(checkExpression.getDisplay().getHelp());
                }
                if (name == null) {
                    name = new PolyStringType("Check expression");
                    PolyStringTranslationType translation = new PolyStringTranslationType();
                    translation.setKey("ValuePolicy.checkExpression");
                    name.setTranslation(translation);
                }
                limResult.setName(name);

                if (!checkExpression(expression, result)) {
                    LocalizableMessage msg;
                    if (checkExpression.getLocalizableFailureMessage() != null) {
                        msg = LocalizationUtil.toLocalizableMessage(checkExpression.getLocalizableFailureMessage());
                    } else if (checkExpression.getFailureMessage() != null) {
                        msg = LocalizableMessageBuilder.buildFallbackMessage(checkExpression.getFailureMessage());
                    } else {
                        msg = LocalizableMessageBuilder.buildKey("ValuePolicy.checkExpressionFailed");
                    }
                    limResult.recordFailure(msg);
                }

                addResult(limResult);
            }
        }

        private boolean checkExpressions(OperationResult result)
                throws SchemaException, ObjectNotFoundException, ExpressionEvaluationException,
                CommunicationException, ConfigurationException, SecurityViolationException, SubscriptionComplianceException {
            for (CheckExpressionType checkExpression : stringPolicy.getCheckExpressions()) {
                if (!checkExpression(checkExpression.getExpression(), result)) {
                    return false;
                }
            }
            return true;
        }

        @SuppressWarnings("BooleanMethodIsAlwaysInverted")
        private boolean checkExpression(
                ExpressionType expression, OperationResult result)
                throws SchemaException, ObjectNotFoundException, ExpressionEvaluationException, CommunicationException,
                ConfigurationException, SecurityViolationException, SubscriptionComplianceException {
            VariablesMap variables = new VariablesMap();

            PrismPropertyDefinition<Object> inputDef = PrismContext.get().definitionFactory().newPropertyDefinition(
                    new ItemName(SchemaConstants.NS_C, ExpressionConstants.VAR_INPUT),
                    PrimitiveType.STRING.getQname());
            variables.addVariableDefinition(ExpressionConstants.VAR_INPUT, value, inputDef);

            PrismObject<? extends ObjectType> object = null;
            PrismObjectDefinition<? extends ObjectType> objectDef = null;
            if (originResolver != null) {
                object = originResolver.getObject();
                if (object != null) {
                    objectDef = object.getDefinition();
                }
            }
            if (objectDef == null) {
                objectDef = PrismContext.get().getSchemaRegistry().findObjectDefinitionByCompileTimeClass(ObjectType.class);
            }
            variables.addVariableDefinition(ExpressionConstants.VAR_OBJECT, object, objectDef);

            return ExpressionUtil.evaluateConditionDefaultFalse(
                    variables, expression, expressionFactory, shortDesc, task, result);
        }

        private void testCharacterClasses() {
            var classLimitations = stringPolicy.getCharacterClassLimitations();
            if (classLimitations.isEmpty()) {
                return;
            }

            HashSet<Character> allValidChars = new HashSet<>();
            for (var classLimitation : classLimitations) {
                CharacterClass characterClass = classLimitation.characterClass();
                testCharacterClass(classLimitation);
                allValidChars.addAll(characterClass.characters);
            }
            testInvalidCharacters(allValidChars);
        }

        /** See also {@link #testLength()}. */
        private void testCharacterClass(StringPolicy.CharacterClassLimitation classLimitation) {

            int requiredMinOccurrences = classLimitation.minOccurrences();
            Integer requiredMaxOccurrences = classLimitation.declaredMaxOccurrences();
            int requiredMaxOccurrencesEffective = classLimitation.effectiveMaxOccurrences();
            boolean mustBeFirst = classLimitation.mustBeFirst();

            if (requiredMinOccurrences == 0 && requiredMaxOccurrences == null && !mustBeFirst) {
                return;
            }

            String limitationDescription = classLimitation.getDescription();
            var characterClass = classLimitation.characterClass();
            int count = characterClass.countOccurrences(value);

            StringLimitationResult limResult = new StringLimitationResult();

            PolyStringType name = classLimitation.getName();
            if (name == null) {
                name = new PolyStringType(Objects.requireNonNullElse(limitationDescription, "limitation"));
                if (limitationDescription != null) {
                    PolyStringTranslationType translation = new PolyStringTranslationType();
                    translation.setKey(limitationDescription);
                    name.setTranslation(translation);
                }
            }
            limResult.setName(name);
            PolyStringType help = new PolyStringType(characterClass.getCharactersAsString());
            limResult.setHelp(help);
            limResult.setCharactersSequence(true);

            if (requiredMinOccurrences > 0) {
                limResult.setMinOccurs(requiredMinOccurrences);
            }
            limResult.setMaxOccurs(requiredMaxOccurrences);
            limResult.setMustBeFirst(mustBeFirst);

            if (count < requiredMinOccurrences) {
                limResult.recordFailure(new LocalizableMessageBuilder()
                        .key("ValuePolicy.minimalOccurrenceNotMet")
                        .arg(requiredMinOccurrences)
                        .arg(limitationDescription)
                        .arg(count)
                        .build());
            }
            if (count > requiredMaxOccurrencesEffective) {
                limResult.recordFailure(new LocalizableMessageBuilder()
                        .key("ValuePolicy.maximalOccurrenceExceeded")
                        .arg(requiredMaxOccurrences)
                        .arg(limitationDescription)
                        .arg(count)
                        .build());
            }
            if (mustBeFirst && !value.isEmpty() && !characterClass.characters.contains(value.charAt(0))) {
                LocalizableMessage msg = new LocalizableMessageBuilder()
                        .key("ValuePolicy.firstCharacterNotAllowed")
                        .arg(characterClass.getCharactersAsString())
                        .build();
                limResult.recordFailure(msg);
            }

            addResult(limResult);
        }

        private void testInvalidCharacters(Set<Character> validChars) {

            StringBuilder invalidCharacters = new StringBuilder();
            for (Character character : distinctCharacters) {
                if (!validChars.contains(character)) {
                    invalidCharacters.append(character);
                }
            }

            StringLimitationResult limResult = new StringLimitationResult();
            PolyStringType name = new PolyStringType("invalid characters");
            PolyStringTranslationType translation = new PolyStringTranslationType();
            translation.setKey("ValuePolicy.invalidCharacters");
            name.setTranslation(translation);
            limResult.setName(name);
            PolyStringType help = new PolyStringType(StringPolicyUtils.charactersAsString(validChars));
            limResult.setHelp(help);
            limResult.setCharactersSequence(true);

            if (!invalidCharacters.isEmpty()) {
                LocalizableMessage msg = new LocalizableMessageBuilder()
                        .key("ValuePolicy.charactersNotAllowed")
                        .arg(invalidCharacters)
                        .build();
                limResult.recordFailure(msg);
            }

            addResult(limResult);
        }

        private void addResult(StringLimitationResult limResult) {
            resultList.add(limResult);
        }
    }
}
