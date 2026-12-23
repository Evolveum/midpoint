/*
 * Copyright (C) 2010-2021 Evolveum and contributors
 *
 * Licensed under the EUPL-1.2 or later.
 */

package com.evolveum.midpoint.gui;

import static org.testng.AssertJUnit.*;

import static com.evolveum.midpoint.web.AdminGuiTestConstants.*;

import java.io.File;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.stream.Collectors;

import jakarta.xml.bind.JAXBElement;
import javax.xml.datatype.Duration;
import javax.xml.datatype.XMLGregorianCalendar;
import javax.xml.namespace.QName;

import org.apache.commons.lang3.SerializationUtils;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.testng.AssertJUnit;
import org.testng.annotations.Test;

import com.evolveum.midpoint.gui.api.factory.wrapper.ItemWrapperFactory;
import com.evolveum.midpoint.gui.api.factory.wrapper.PrismObjectWrapperFactory;
import com.evolveum.midpoint.gui.api.factory.wrapper.WrapperContext;
import com.evolveum.midpoint.gui.api.prism.ItemStatus;
import com.evolveum.midpoint.gui.api.prism.wrapper.ItemWrapper;
import com.evolveum.midpoint.gui.api.prism.wrapper.PrismContainerValueWrapper;
import com.evolveum.midpoint.gui.api.prism.wrapper.PrismContainerWrapper;
import com.evolveum.midpoint.gui.api.prism.wrapper.PrismObjectWrapper;
import com.evolveum.midpoint.gui.api.prism.wrapper.PrismPropertyWrapper;
import com.evolveum.midpoint.gui.api.util.ModelServiceLocator;
import com.evolveum.midpoint.gui.api.util.WebPrismUtil;
import com.evolveum.midpoint.gui.impl.factory.wrapper.ProfilingClassLoggerWrapperFactoryImpl;
import com.evolveum.midpoint.gui.impl.prism.wrapper.PrismPropertyValueWrapper;
import com.evolveum.midpoint.gui.test.TestMidPointSpringApplication;
import com.evolveum.midpoint.prism.*;
import com.evolveum.midpoint.prism.delta.ItemDelta;
import com.evolveum.midpoint.prism.delta.ObjectDelta;
import com.evolveum.midpoint.prism.equivalence.ParameterizedEquivalenceStrategy;
import com.evolveum.midpoint.prism.impl.PrismPropertyValueImpl;
import com.evolveum.midpoint.prism.path.ItemName;
import com.evolveum.midpoint.prism.path.ItemPath;
import com.evolveum.midpoint.prism.polystring.PolyString;
import com.evolveum.midpoint.prism.util.PrismTestUtil;
import com.evolveum.midpoint.prism.xml.XmlTypeConverter;
import com.evolveum.midpoint.schema.constants.ObjectTypes;
import com.evolveum.midpoint.schema.constants.SchemaConstants;
import com.evolveum.midpoint.schema.result.OperationResult;
import com.evolveum.midpoint.schema.util.ObjectTypeUtil;
import com.evolveum.midpoint.task.api.Task;
import com.evolveum.midpoint.test.asserter.UserAsserter;
import com.evolveum.midpoint.util.QNameUtil;
import com.evolveum.midpoint.util.exception.SchemaException;
import com.evolveum.midpoint.web.AbstractInitializedGuiIntegrationTest;
import com.evolveum.midpoint.web.component.prism.ValueStatus;
import com.evolveum.midpoint.web.util.ExpressionUtil;
import com.evolveum.midpoint.xml.ns._public.common.common_3.*;
import com.evolveum.prism.xml.ns._public.types_3.ItemPathType;
import com.evolveum.prism.xml.ns._public.types_3.ModificationTypeType;
import com.evolveum.prism.xml.ns._public.types_3.ProtectedStringType;

@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@ActiveProfiles("test")
@SpringBootTest(classes = TestMidPointSpringApplication.class)
public class TestWrapperDelta extends AbstractInitializedGuiIntegrationTest {

    private static final String TEST_DIR = "src/test/resources/delta";

    private static final File USER_ELAINE = new File(TEST_DIR, "user-elaine.xml");
    private static final String USER_ELAINE_OID = "00998628-b2fd-11e5-88c0-4f82a8602266";
    private static final ItemPath RECIPIENT_FILTER_EXPRESSION_PATH =
            ItemPath.create(
                    SystemConfigurationType.F_MESSAGE_TRANSPORT_CONFIGURATION,
                    MessageTransportConfigurationType.F_MAIL,
                    GeneralTransportConfigurationType.F_RECIPIENT_FILTER_EXPRESSION);

    @Override
    public void initSystem(Task initTask, OperationResult initResult) throws Exception {
        super.initSystem(initTask, initResult);

        importObjectFromFile(USER_ELAINE, initTask, initResult);
    }

    @Test
    public void test100modifyUserFullname() throws Exception {
        Task task = getTestTask();

        OperationResult result = task.getResult();

        PrismObject<UserType> userElaineBefore = getUser(USER_ELAINE_OID);

        WrapperContext ctx = new WrapperContext(task, result);
        PrismObjectWrapper<UserType> objectWrapper = createObjectWrapper(userElaineBefore, ItemStatus.NOT_CHANGED, ctx);

        PrismPropertyWrapper<PolyString> fullName = objectWrapper.findProperty(UserType.F_FULL_NAME);
        fullName.getValue().setRealValue(PrismTestUtil.createPolyString("Sparrow-Marley"));

        //GIVEN
        ObjectDelta<UserType> elaineDelta = objectWrapper.getObjectDelta();
        assertModificationsSize(elaineDelta, 1);

        assertModification(elaineDelta, UserType.F_FULL_NAME, ModificationTypeType.REPLACE, PrismTestUtil.createPolyString("Sparrow-Marley"));

        //WHEN
        executeChanges(elaineDelta, null, task, result);

        //THEN
        PrismObject<UserType> userElaineAfter = getUser(USER_ELAINE_OID);
        UserAsserter.forUser(userElaineAfter).assertFullName("Sparrow-Marley");
    }

    @Test
    public void test101modifyUserWeapon() throws Exception {
        Task task = getTestTask();
        OperationResult result = task.getResult();

        PrismObject<UserType> userElaineBefore = getUser(USER_ELAINE_OID);

        WrapperContext ctx = new WrapperContext(task, result);
        PrismObjectWrapper<UserType> objectWrapper = createObjectWrapper(userElaineBefore, ItemStatus.NOT_CHANGED, ctx);

        PrismPropertyWrapper<String> weapon = objectWrapper.findProperty(ItemPath.create(UserType.F_EXTENSION, PIRACY_WEAPON));
        for (PrismPropertyValueWrapper<String> valueWrapper : weapon.getValues()) {
            valueWrapper.setRealValue(null);
        }

        ModelServiceLocator locator = getServiceLocator(task);
        PrismPropertyValueWrapper<String> newValue = locator.createValueWrapper(
                weapon, new PrismPropertyValueImpl<>("revolver"), ValueStatus.ADDED, ctx);
        weapon.getValues().add(newValue);

        ObjectDelta<UserType> elaineDelta = objectWrapper.getObjectDelta();
        assertModificationsSize(elaineDelta, 1);

        assertModification(elaineDelta, ItemPath.create(UserType.F_EXTENSION, PIRACY_WEAPON), ModificationTypeType.ADD, "revolver");
        assertModification(elaineDelta, ItemPath.create(UserType.F_EXTENSION, PIRACY_WEAPON), ModificationTypeType.DELETE, "pistol", "mouth");

        executeChanges(elaineDelta, null, task, result);

        PrismObject<UserType> userElaineAfter = getUser(USER_ELAINE_OID);
        logger.info("ELAINE AFTER: {}", userElaineAfter.debugDump());
        UserAsserter.forUser(userElaineAfter).extension().assertPropertyValuesEqual(PIRACY_WEAPON, "revolver");

    }

    @Test
    public void test110modifyUserAddAssignment() throws Exception {
        Task task = getTestTask();
        OperationResult result = task.getResult();

        PrismObject<UserType> userElaineBefore = getUser(USER_ELAINE_OID);

        WrapperContext ctx = new WrapperContext(task, result);
        ctx.setCreateIfEmpty(true);
        PrismObjectWrapper<UserType> objectWrapper =
                createObjectWrapper(userElaineBefore, ItemStatus.NOT_CHANGED, ctx);

        PrismContainerValue<AssignmentType> newAssignmentClone =
                createDummyResourceAssignment(objectWrapper, 0, task, result);

        ObjectDelta<UserType> delta = objectWrapper.getObjectDelta();
        assertModificationsSize(delta, 1);

        assertModification(delta, UserType.F_ASSIGNMENT, ModificationTypeType.ADD, newAssignmentClone.asContainerable());

        executeChanges(delta, null, task, result);
        display(result);
        assertSuccess(result);

        PrismObject<UserType> userElaineAfter = getUser(USER_ELAINE_OID);
        UserAsserter.forUser(userElaineAfter).assignments().assertAssignments(1);

        PrismContainer<AssignmentType> assignmentAfter = userElaineAfter.findContainer(UserType.F_ASSIGNMENT);
        List<PrismContainerValue<AssignmentType>> assignmentValues = assignmentAfter.getValues();
        assertEquals("Unexpected number of assignments " + assignmentValues.size(), 1, assignmentValues.size());

        PrismContainerValue<AssignmentType> assignmentValue = assignmentValues.iterator().next();
        assertTrue(newAssignmentClone.equals(assignmentValue, ParameterizedEquivalenceStrategy.REAL_VALUE_CONSIDER_DIFFERENT_IDS));

    }

    @Test
    public void test111modifyUserAssignment() throws Exception {
        Task task = getTestTask();
        OperationResult result = task.getResult();

        PrismObject<UserType> userElaineBefore = getUser(USER_ELAINE_OID);

        WrapperContext ctx = new WrapperContext(task, result);
        ctx.setCreateIfEmpty(true);
        PrismObjectWrapper<UserType> objectWrapper = createObjectWrapper(userElaineBefore, ItemStatus.NOT_CHANGED, ctx);

        PrismContainerWrapper<AssignmentType> assignment = objectWrapper.findContainer(UserType.F_ASSIGNMENT);
        assertNotNull("unexpected null assignment wrapper", assignment);
        assertEquals("Unexpected values for assignment " + assignment.getValues().size(), 1, assignment.getValues().size());

        PrismContainerValueWrapper<AssignmentType> assignmentValue = assignment.getValues().iterator().next();
        PrismContainerWrapper<ResourceAttributeDefinitionType> resourceAttrDefWrapper = assignmentValue.findContainer(ItemPath.create(AssignmentType.F_CONSTRUCTION, ConstructionType.F_ATTRIBUTE));
        assertNotNull("unexpected null assignment wrapper", resourceAttrDefWrapper);
        assertEquals("Unexpected values for assignment " + resourceAttrDefWrapper.getValues().size(), 1, resourceAttrDefWrapper.getValues().size());

        ModelServiceLocator locator = getServiceLocator(task);

        PrismContainerValue<ResourceAttributeDefinitionType> newAttribute = resourceAttrDefWrapper.getItem().createNewValue();

        PrismContainerValueWrapper<ResourceAttributeDefinitionType> resourceAttrDefValueWrapper = locator.createValueWrapper(resourceAttrDefWrapper, newAttribute, ValueStatus.ADDED, ctx);
        resourceAttrDefWrapper.getValues().add(resourceAttrDefValueWrapper);

        PrismPropertyWrapper<ItemPathType> attributeRefWrapper = resourceAttrDefValueWrapper.findProperty(ResourceAttributeDefinitionType.F_REF);
        attributeRefWrapper.getValue().setRealValue(new ItemPathType(ItemPath.create(SchemaConstants.ICFS_NAME)));

        PrismPropertyWrapper<QName> matchingRule = resourceAttrDefValueWrapper.findProperty(ResourceAttributeDefinitionType.F_MATCHING_RULE);
        matchingRule.getValue().setRealValue(PrismConstants.STRING_IGNORE_CASE_MATCHING_RULE_NAME);

        PrismContainerWrapper<MappingType> outbound = resourceAttrDefValueWrapper.findContainer(ResourceAttributeDefinitionType.F_OUTBOUND);

        PrismContainerValueWrapper<MappingType> mapping = outbound.getValue();

        MappingType mappingType = mapping.getRealValue();
        mappingType.setExpression(createAsIsExpression());

        ObjectDelta<UserType> delta = objectWrapper.getObjectDelta();
        assertModificationsSize(delta, 1);
        logger.info("Attr delta: {}", delta.debugDump());

        ResourceAttributeDefinitionType expectedvalue = new ResourceAttributeDefinitionType(locator.getPrismContext());
        expectedvalue.setRef(new ItemPathType(ItemPath.create(SchemaConstants.ICFS_NAME)));
        expectedvalue.setMatchingRule(PrismConstants.STRING_IGNORE_CASE_MATCHING_RULE_NAME);
        OutboundMappingType expectedMapping = new OutboundMappingType();
        expectedMapping.setExpression(createAsIsExpression());
        expectedvalue.setOutbound(expectedMapping);

        assertModification(delta, resourceAttrDefValueWrapper.getPath(), ModificationTypeType.ADD, expectedvalue);

        executeChanges(delta, executeOptions().raw(), task, result);
        display(result);
        assertSuccess(result);

        PrismObject<UserType> userElaineAfter = getUser(USER_ELAINE_OID);
        PrismContainer<AssignmentType> assignmentAfter = userElaineAfter.findContainer(UserType.F_ASSIGNMENT);
        assertNotNull("Unexpected null assignment container for " + userElaineAfter, assignmentAfter);

        assertEquals("Unexpected number of assignments, " + assignmentAfter.debugDump(), 1, assignmentAfter.getValues().size());
        PrismContainerValue<AssignmentType> assignmentTypeAfter = assignmentAfter.getValues().iterator().next();

        AssignmentType expected = new AssignmentType(locator.getPrismContext());
        ConstructionType constructionType = new ConstructionType(locator.getPrismContext());
        ObjectReferenceType ref = ObjectTypeUtil.createObjectRef(resourceDummy.getOid(), ObjectTypes.RESOURCE);
        ref.setRelation(SchemaConstants.ORG_DEFAULT);
        constructionType.setResourceRef(ref);
        constructionType.setKind(ShadowKindType.ACCOUNT);
        constructionType.setIntent("default");

        constructionType.getAttribute().add(expectedvalue);

        expected.setConstruction(constructionType);
        ActivationType activationType = new ActivationType(locator.getPrismContext());
        activationType.setEffectiveStatus(ActivationStatusType.ENABLED);
        expected.setActivation(activationType);

        //TODO assertions after

    }

    @Test
    public void test200createUser() throws Exception {
//        Task task = getTestTask(); // TODO we don't want customized task here?
        Task task = createPlainTask();
        OperationResult result = task.getResult();

        PrismObjectDefinition<UserType> def = getServiceLocator(task).getPrismContext().getSchemaRegistry().findObjectDefinitionByCompileTimeClass(UserType.class);
        PrismObject<UserType> user = def.instantiate();
        WrapperContext ctx = new WrapperContext(task, result);
        ctx.setCreateIfEmpty(true);

        PrismObjectWrapper<UserType> userWrapper = createObjectWrapper(user, ItemStatus.ADDED, ctx);

        PrismPropertyWrapper<PolyString> username = userWrapper.findProperty(UserType.F_NAME);
        username.getValue().setRealValue(PrismTestUtil.createPolyString("guybrush"));

        PrismPropertyWrapper<PolyString> fullName = userWrapper.findProperty(UserType.F_FULL_NAME);
        fullName.getValue().setRealValue(PrismTestUtil.createPolyString("Guybrush Threepwood"));

        PrismPropertyWrapper<ProtectedStringType> password = userWrapper.findProperty(SchemaConstants.PATH_PASSWORD_VALUE);
        ProtectedStringType pwd = new ProtectedStringType();
        pwd.setClearValue("ChuckIsNumber1");
        password.getValue().setRealValue(pwd);

        PrismContainerValue<AssignmentType> newAssignment = createDummyResourceAssignment(userWrapper, 0, task, result);

        ObjectDelta<UserType> delta = userWrapper.getObjectDelta();
        assertModificationsSize(delta, 0);

        PrismObject<UserType> objectToAdd = delta.getObjectToAdd();
        assertNotNull("Unexpected null object to add", objectToAdd);

        assertUserProperty(objectToAdd, UserType.F_NAME, PrismTestUtil.createPolyString("guybrush"));
        assertUserProperty(objectToAdd, UserType.F_FULL_NAME, PrismTestUtil.createPolyString("Guybrush Threepwood"));

        UserAsserter.forUser(objectToAdd)
                .assertName("guybrush")
                .assertFullName("Guybrush Threepwood")
                .assertAssignments(1);

        PrismProperty<ProtectedStringType> passwordBeforeSave = objectToAdd.findProperty(SchemaConstants.PATH_PASSWORD_VALUE);
        assertNotNull("Unexpected null password property", passwordBeforeSave);
        assertEquals("Unexpected password in delta: " + passwordBeforeSave.getRealValue(), pwd, passwordBeforeSave.getRealValue());

        executeChanges(delta, null, task, result);

        PrismObject<UserType> userAfter = findUserByUsername("guybrush");

        UserAsserter.forUser(userAfter)
                .assertName("guybrush")
                .assertFullName("Guybrush Threepwood")
                .assertAssignments(1);

    }

    @Test
    public void test300SaveSystemConfigWithoutChanges() throws Exception {
        Task task = getTestTask();
        OperationResult result = task.getResult();

        SystemConfigurationType systemConfig = getSystemConfiguration();

        WrapperContext ctx = new WrapperContext(task, result);
        PrismObjectWrapper<UserType> objectWrapper = createObjectWrapper(systemConfig.asPrismContainer(), ItemStatus.NOT_CHANGED, ctx);

        //GIVEN
        ObjectDelta<UserType> systemConfigDelta = objectWrapper.getObjectDelta();
        assertModificationsSize(systemConfigDelta, 0);
    }

    @Test
    public void test301ModifyProfilingClassLoggerOfSystemConfig() throws Exception {
        Task task = getTestTask();
        OperationResult result = task.getResult();

        SystemConfigurationType systemConfigBefore = getSystemConfiguration();

        WrapperContext ctx = new WrapperContext(task, result);
        ctx.setCreateIfEmpty(true);
        PrismObjectWrapper objectWrapper = createObjectWrapper(systemConfigBefore.asPrismContainer(), ItemStatus.NOT_CHANGED, ctx);

        PrismContainerWrapper<LoggingConfigurationType> loggingConfig = objectWrapper.findContainer(SystemConfigurationType.F_LOGGING);
        PrismContainerWrapper<Containerable> profilingClassLogger = loggingConfig.findContainer(ItemName.fromQName(ProfilingClassLoggerWrapperFactoryImpl.PROFILING_LOGGER_PATH));
        PrismPropertyWrapper<LoggingLevelType> loggerLevel = profilingClassLogger.getValue().findProperty(ClassLoggerConfigurationType.F_LEVEL);
        PrismPropertyWrapper<String> appenderLevel = profilingClassLogger.getValue().findProperty(ClassLoggerConfigurationType.F_APPENDER);
        loggerLevel.getValue().setRealValue(LoggingLevelType.DEBUG);
        appenderLevel.getValues().get(0).setRealValue("MIDPOINT_PROFILE_LOG");

        //GIVEN
        ObjectDelta<UserType> systemConfigDelta = objectWrapper.getObjectDelta();
        assertModificationsSize(systemConfigDelta, 1);

        assertModification(systemConfigDelta, ItemPath.create(SystemConfigurationType.F_LOGGING, LoggingConfigurationType.F_CLASS_LOGGER, ClassLoggerConfigurationType.F_LEVEL),
                ModificationTypeType.ADD, LoggingLevelType.DEBUG);
        assertModification(systemConfigDelta, ItemPath.create(SystemConfigurationType.F_LOGGING, LoggingConfigurationType.F_CLASS_LOGGER, ClassLoggerConfigurationType.F_APPENDER),
                ModificationTypeType.ADD, "MIDPOINT_PROFILE_LOG");
        //WHEN
        executeChanges(systemConfigDelta, null, task, result);

        //THEN
        SystemConfigurationType systemConfigAfter = getSystemConfiguration();
        loggingConfig = objectWrapper.findContainer(SystemConfigurationType.F_LOGGING);
        profilingClassLogger = loggingConfig.findContainer(ItemName.fromQName(ProfilingClassLoggerWrapperFactoryImpl.PROFILING_LOGGER_PATH));
        loggerLevel = profilingClassLogger.getValue().findProperty(ClassLoggerConfigurationType.F_LEVEL);
        appenderLevel = profilingClassLogger.getValue().findProperty(ClassLoggerConfigurationType.F_APPENDER);

        if (!loggerLevel.getValue().getRealValue().equals(LoggingLevelType.DEBUG)) {
            AssertJUnit.fail("Expected value: " + LoggingLevelType.DEBUG + " after executing of changes. Values present: " + loggerLevel.getValue().getRealValue());
        }
        if (!appenderLevel.getValues().get(0).getRealValue().equals("MIDPOINT_PROFILE_LOG")) {
            AssertJUnit.fail("Expected value: " + "MIDPOINT_PROFILE_LOG" + " after executing of changes. Values present: " + appenderLevel.getValues().get(0).getRealValue());
        }

    }

    @Test
    public void test310modifySystemConfigurationAddCollectionView() throws Exception {
        Task task = getTestTask();
        OperationResult result = task.getResult();

        ModelServiceLocator locator = getServiceLocator(task);

        SystemConfigurationType systemConfigBefore = getSystemConfiguration();

        WrapperContext ctx = new WrapperContext(task, result);
        ctx.setCreateIfEmpty(true);
        PrismObjectWrapper objectWrapper = createObjectWrapper(systemConfigBefore.asPrismContainer(), ItemStatus.NOT_CHANGED, ctx);
        ItemPath guiObjectViewPath = ItemPath.create(SystemConfigurationType.F_ADMIN_GUI_CONFIGURATION, AdminGuiConfigurationType.F_OBJECT_COLLECTION_VIEWS, GuiObjectListViewsType.F_OBJECT_COLLECTION_VIEW);
        PrismContainerWrapper<GuiObjectListViewType> collections = objectWrapper.findContainer(guiObjectViewPath);

        //GIVEN
        PrismContainerValue<GuiObjectListViewType> newCollection = collections.getItem().createNewValue();
        ctx.setShowEmpty(true);
        PrismContainerValueWrapper<GuiObjectListViewType> newCollectionValueWrapper = locator.createValueWrapper(collections, newCollection, ValueStatus.ADDED, ctx);
        collections.getValues().add(newCollectionValueWrapper);

        PrismPropertyWrapper<QName> type = newCollectionValueWrapper.findProperty(GuiObjectListViewType.F_TYPE);
        type.getValue().setRealValue(new QName("RoleType"));

        PrismPropertyWrapper<String> identifier = newCollectionValueWrapper.findProperty(GuiObjectListViewType.F_IDENTIFIER);
        identifier.getValue().setRealValue("my-roles-collection");

        // WHEN
        ObjectDelta<SystemConfigurationType> delta = objectWrapper.getObjectDelta();
        GuiObjectListViewType expectedValue = new GuiObjectListViewType(prismContext);
        expectedValue.setIdentifier("my-roles-collection");
        expectedValue.setType(new QName("RoleType"));
        assertModification(delta, guiObjectViewPath, ModificationTypeType.ADD, expectedValue);

        executeChanges(delta, null, task, result);

        //THEN
        SystemConfigurationType systemConfigAfter = getSystemConfiguration();
        AdminGuiConfigurationType adminGuiConfig = systemConfigAfter.getAdminGuiConfiguration();
        assertNotNull("Unexpected empty admin gui configuration.", adminGuiConfig);

        GuiObjectListViewsType collectionViews = adminGuiConfig.getObjectCollectionViews();
        assertNotNull("Unexpected empty gui object collection views", collectionViews);

        GuiObjectListViewType myRolesCollection = null;
        for (GuiObjectListViewType collectionView : collectionViews.getObjectCollectionView()) {
            if ("my-roles-collection".equals(collectionView.getIdentifier())) {
                myRolesCollection = collectionView;
            }
        }

        assertNotNull("Newly added collection view not present in system configuration, something strange", myRolesCollection);
        assertFalse("c:RoleType should not be equals to RoleType", RoleType.COMPLEX_TYPE.equals(myRolesCollection.getType()));
        assertTrue("c:RoleType should match RoleType", QNameUtil.match(RoleType.COMPLEX_TYPE, myRolesCollection.getType()));

    }

    @Test
    public void test311modifySystemConfigurationModifyCollectionType() throws Exception {
        Task task = getTestTask();
        OperationResult result = task.getResult();

        ModelServiceLocator locator = getServiceLocator(task);

        SystemConfigurationType systemConfigBefore = getSystemConfiguration();

        WrapperContext ctx = new WrapperContext(task, result);
        ctx.setCreateIfEmpty(true);
        PrismObjectWrapper objectWrapper = createObjectWrapper(systemConfigBefore.asPrismContainer(), ItemStatus.NOT_CHANGED, ctx);
        ItemPath guiObjectViewPath = ItemPath.create(SystemConfigurationType.F_ADMIN_GUI_CONFIGURATION, AdminGuiConfigurationType.F_OBJECT_COLLECTION_VIEWS, GuiObjectListViewsType.F_OBJECT_COLLECTION_VIEW);
        PrismContainerWrapper<GuiObjectListViewType> collections = objectWrapper.findContainer(guiObjectViewPath);

        PrismContainerValueWrapper<GuiObjectListViewType> foundCollection = null;
        for (PrismContainerValueWrapper<GuiObjectListViewType> collection : collections.getValues()) {
            GuiObjectListViewType collectionRealValue = collection.getRealValue();
            if ("my-roles-collection".equals(collectionRealValue.getIdentifier())) {
                foundCollection = collection;
                break;
            }
        }
        // GIVEN
        PrismPropertyWrapper<QName> collectionType = foundCollection.findProperty(GuiObjectListViewType.F_TYPE);
        collectionType.getValue().setRealValue(RoleType.COMPLEX_TYPE);

        // WHEN
        ObjectDelta<SystemConfigurationType> systemConfigDelta = objectWrapper.getObjectDelta();
        assertTrue("Delta should be empty!", systemConfigDelta.isEmpty());

    }

    @Test
    public void test320DoNotCreateDeltaForNewEmptyRecipientFilterExpression() throws Exception {
        given();
        PrismObjectWrapper<SystemConfigurationType> objectWrapper = createMailTransportObjectWrapper(null);
        PrismPropertyWrapper<ExpressionType> recipientFilterExpression =
                findRecipientFilterExpressionWrapper(objectWrapper);

        // Simulates Literal -> add empty row -> Undefined, leaving a non-null but semantically empty expression.
        recipientFilterExpression.getValue().setRealValue(new ExpressionType());

        when();
        ObjectDelta<SystemConfigurationType> delta = objectWrapper.getObjectDelta();

        then();
        assertModificationsSize(delta, 0);
        assertNull(
                "Empty recipient filter expression must not produce a delta",
                delta.findItemDelta(RECIPIENT_FILTER_EXPRESSION_PATH));
    }

    @Test
    public void test321CreateDeleteDeltaWhenExistingRecipientFilterExpressionIsCleared() throws Exception {
        given();
        PrismObjectWrapper<SystemConfigurationType> objectWrapper =
                createMailTransportObjectWrapper(createAsIsExpression());
        PrismPropertyWrapper<ExpressionType> recipientFilterExpression =
                findRecipientFilterExpressionWrapper(objectWrapper);

        recipientFilterExpression.getValue().setRealValue(new ExpressionType());

        when();
        ObjectDelta<SystemConfigurationType> delta = objectWrapper.getObjectDelta();

        then();
        assertModificationsSize(delta, 1);
        ItemDelta<?, ?> recipientFilterDelta = delta.findItemDelta(RECIPIENT_FILTER_EXPRESSION_PATH);
        assertNotNull("Unexpected null recipient filter expression delta", recipientFilterDelta);
        assertTrue("Expected delete modification but was " + recipientFilterDelta, recipientFilterDelta.isDelete());
        assertEquals("Unexpected number of deleted values", 1, recipientFilterDelta.getValuesToDelete().size());
        ExpressionType deletedExpression =
                (ExpressionType) recipientFilterDelta.getValuesToDelete().iterator().next().getRealValue();
        assertFalse(
                "Deleted recipient filter expression should not be empty",
                ExpressionUtil.isEmpty(deletedExpression));
    }

    @Test
    public void test400AddNewEmptySynchronizationAction() throws Exception {
        given("Resource with reaction without add focus action");
        Task task = getTestTask();
        WrapperContext ctx = createPageContext(task);
        ctx.setConfigureMappingType(true);
        PrismObjectWrapper<ResourceType> objectWrapper =
                createObjectWrapper(createResourceWithSynchronizationReaction().asPrismObject(), ItemStatus.NOT_CHANGED, ctx);

        PrismContainerWrapper<ResourceObjectTypeDefinitionType> objectType = objectWrapper.findContainer(
                ItemPath.create(ResourceType.F_SCHEMA_HANDLING, SchemaHandlingType.F_OBJECT_TYPE));
        PrismContainerWrapper<SynchronizationReactionType> reaction = objectType.getValues().get(0).findContainer(
                ItemPath.create(ResourceObjectTypeDefinitionType.F_SYNCHRONIZATION, SynchronizationReactionsType.F_REACTION));
        PrismContainerWrapper<SynchronizationActionsType> actions =
                reaction.getValues().get(0).findContainer(SynchronizationReactionType.F_ACTIONS);
        PrismContainerValueWrapper<SynchronizationActionsType> actionsValue = actions.getValues().get(0);
        assertNull("Add focus wrapper should not exist yet", actionsValue.findContainer(SynchronizationActionsType.F_ADD_FOCUS));

        when("Empty add focus action added as in actions drop-down");
        PrismContainerWrapper<Containerable> addFocus = addEmptyAddFocusAction(actionsValue, task);
        ObjectDelta<ResourceType> delta = objectWrapper.getObjectDelta();

        then("Action found once and added to resource");
        assertSame("Added wrapper should be found exactly once",
                addFocus, actionsValue.findContainer(SynchronizationActionsType.F_ADD_FOCUS));
        assertModificationsSize(delta, 1);
        ItemDelta<?, ?> addFocusDelta = delta.getModifications().iterator().next();
        assertTrue("Expected add modification but was " + addFocusDelta, addFocusDelta.isAdd());
        assertEquals("Unexpected number of added values", 1, addFocusDelta.getValuesToAdd().size());
        assertTrue("Unexpected added value " + addFocusDelta,
                addFocusDelta.getValuesToAdd().iterator().next().getRealValue() instanceof AddFocusSynchronizationActionType);
    }

    @Test
    public void test410ModifyPropertyInVirtualContainer() throws Exception {
        given("User with description in virtual container");
        Task task = getTestTask();

        VirtualContainersSpecificationType virtualContainer = new VirtualContainersSpecificationType()
                .identifier("test-virtual-container");
        virtualContainer.beginItem().path(new ItemPathType(UserType.F_DESCRIPTION));
        ContainerPanelConfigurationType panel = new ContainerPanelConfigurationType()
                .identifier("test-panel");
        panel.getContainer().add(virtualContainer);

        WrapperContext ctx = createPageContext(task);
        ctx.setDetailsPageTypeConfiguration(List.of(panel));
        PrismObjectWrapper<UserType> objectWrapper =
                createObjectWrapper(getUser(USER_ELAINE_OID), ItemStatus.NOT_CHANGED, ctx);

        PrismContainerWrapper<Containerable> virtualContainerWrapper =
                objectWrapper.getValue().findContainer("test-virtual-container");
        assertNotNull("Unexpected null virtual container wrapper", virtualContainerWrapper);
        List<VirtualContainerItemSpecificationType> virtualItems = virtualContainerWrapper.getValues().get(0).getVirtualItems();
        assertEquals("Unexpected number of virtual container items", 1, virtualItems.size());
        assertTrue("Virtual container should refer to description",
                UserType.F_DESCRIPTION.equivalent(virtualItems.get(0).getPath().getItemPath()));

        when("Description changed in virtual container");
        PrismPropertyWrapper<String> description = objectWrapper.findProperty(UserType.F_DESCRIPTION);
        description.getValue().setRealValue("Changed in virtual container");
        ObjectDelta<UserType> delta = objectWrapper.getObjectDelta();

        then("One modification of description");
        assertModificationsSize(delta, 1);
        assertModification(delta, UserType.F_DESCRIPTION, ModificationTypeType.REPLACE, "Changed in virtual container");
    }

    @Test
    public void test420IgnoreDirectChangeOfPrismObjectAfterWrapperCreation() throws Exception {
        given("User opened in form");
        Task task = getTestTask();
        PrismObjectWrapper<UserType> objectWrapper =
                createObjectWrapper(getUser(USER_ELAINE_OID), ItemStatus.NOT_CHANGED, createPageContext(task));

        when("Description changed directly in prism object after wrapper creation");
        objectWrapper.getObject().asObjectable().setDescription("Changed directly");
        ObjectDelta<UserType> delta = objectWrapper.getObjectDelta();

        then("No modification");
        assertModificationsSize(delta, 0);
    }

    @Test
    public void test430NoDeltaForUntouchedObjects() throws Exception {
        Task task = getTestTask();

        when("User and system configuration opened as on details page");
        ObjectDelta<UserType> userDelta =
                createObjectWrapper(getUser(USER_JACK_OID), ItemStatus.NOT_CHANGED, createPageContext(task)).getObjectDelta();
        ObjectDelta<SystemConfigurationType> systemConfigDelta = createObjectWrapper(
                getSystemConfiguration().asPrismObject(), ItemStatus.NOT_CHANGED, createPageContext(task)).getObjectDelta();

        then("No modification");
        assertModificationsSize(userDelta, 0);
        assertModificationsSize(systemConfigDelta, 0);
    }

    @Test
    public void test440FillPropertyInMissingNestedContainers() throws Exception {
        given("System configuration without cleanup policy");
        Task task = getTestTask();
        PrismObject<SystemConfigurationType> systemConfig = getSystemConfiguration().asPrismObject().clone();
        systemConfig.removeContainer(SystemConfigurationType.F_CLEANUP_POLICY);
        PrismObjectWrapper<SystemConfigurationType> objectWrapper =
                createObjectWrapper(systemConfig, ItemStatus.NOT_CHANGED, createPageContext(task));

        when("Max age of audit records filled");
        PrismPropertyWrapper<Duration> maxAge = objectWrapper.findProperty(ItemPath.create(
                SystemConfigurationType.F_CLEANUP_POLICY, CleanupPoliciesType.F_AUDIT_RECORDS, CleanupPolicyType.F_MAX_AGE));
        maxAge.getValue().setRealValue(XmlTypeConverter.createDuration("P30D"));
        ObjectDelta<SystemConfigurationType> delta = objectWrapper.getObjectDelta();

        then("One add of whole cleanup policy");
        assertModificationsSize(delta, 1);
        ItemDelta<?, ?> cleanupDelta = delta.findItemDelta(SystemConfigurationType.F_CLEANUP_POLICY);
        assertNotNull("Unexpected null cleanup policy delta", cleanupDelta);
        assertTrue("Expected add modification but was " + cleanupDelta, cleanupDelta.isAdd());
        CleanupPoliciesType added = (CleanupPoliciesType) cleanupDelta.getValuesToAdd().iterator().next().getRealValue();
        assertNotNull("Audit records policy missing in " + added, added.getAuditRecords());
        assertEquals("Unexpected max age", XmlTypeConverter.createDuration("P30D"), added.getAuditRecords().getMaxAge());
    }

    @Test
    public void test450NewObjectContainsOnlyFilledNestedValues() throws Exception {
        given("New user opened in form");
        Task task = getTestTask();
        PrismObject<UserType> newUser = getServiceLocator(task).getPrismContext().getSchemaRegistry()
                .findObjectDefinitionByCompileTimeClass(UserType.class).instantiate();
        WrapperContext ctx = createPageContext(task);
        ctx.setObjectStatus(ItemStatus.ADDED);
        PrismObjectWrapper<UserType> objectWrapper = createObjectWrapper(newUser, ItemStatus.ADDED, ctx);

        when("Name and administrative status filled");
        objectWrapper.findProperty(UserType.F_NAME).getValue().setRealValue(PrismTestUtil.createPolyString("lazy-new-user"));
        objectWrapper.findProperty(ItemPath.create(UserType.F_ACTIVATION, ActivationType.F_ADMINISTRATIVE_STATUS))
                .getValue().setRealValue(ActivationStatusType.DISABLED);
        ObjectDelta<UserType> delta = objectWrapper.getObjectDelta();

        then("Only filled values in added user, no empty containers");
        assertTrue("Expected add delta but was " + delta, delta.isAdd());
        UserType userToAdd = delta.getObjectToAdd().asObjectable();
        assertEquals("Unexpected name", "lazy-new-user", userToAdd.getName().getOrig());
        assertNotNull("Activation missing", userToAdd.getActivation());
        assertEquals("Unexpected administrative status", ActivationStatusType.DISABLED,
                userToAdd.getActivation().getAdministrativeStatus());
        assertNull("Empty admin GUI configuration must not be added", userToAdd.getAdminGuiConfiguration());
        assertNull("Empty credentials must not be added", userToAdd.getCredentials());
    }

    @Test
    public void test460ReadOnlyAfterSerialization() throws Exception {
        given("Read-only form of user without activation");
        Task task = getTestTask();
        WrapperContext ctx = createPageContext(task);
        ctx.setReadOnly(true);
        PrismObjectWrapper<UserType> objectWrapper =
                createObjectWrapper(getUser(USER_EMPTY_OID), ItemStatus.NOT_CHANGED, ctx);

        when("Page serialized, activation property opened");
        PrismObjectWrapper<UserType> deserialized = SerializationUtils.clone(objectWrapper);
        PrismPropertyWrapper<XMLGregorianCalendar> validFrom =
                deserialized.findProperty(ItemPath.create(UserType.F_ACTIVATION, ActivationType.F_VALID_FROM));

        then("Property still read-only");
        assertNotNull("Unexpected null validFrom wrapper", validFrom);
        assertTrue("Property in a container that did not exist must stay read-only", validFrom.isReadOnly());
    }

    @Test
    public void test470SameDeltaAfterSerialization() throws Exception {
        given("User without activation and its serialized copy");
        Task task = getTestTask();
        XMLGregorianCalendar validFrom = XmlTypeConverter.createXMLGregorianCalendar("2030-01-01T00:00:00Z");
        PrismObjectWrapper<UserType> objectWrapper =
                createObjectWrapper(getUser(USER_EMPTY_OID), ItemStatus.NOT_CHANGED, createPageContext(task));
        PrismObjectWrapper<UserType> deserialized = SerializationUtils.clone(objectWrapper);

        when("Valid from filled in both");
        ItemPath validFromPath = ItemPath.create(UserType.F_ACTIVATION, ActivationType.F_VALID_FROM);
        objectWrapper.<XMLGregorianCalendar>findProperty(validFromPath).getValue().setRealValue(validFrom);
        deserialized.<XMLGregorianCalendar>findProperty(validFromPath).getValue().setRealValue(validFrom);

        then("Same modification in both");
        ObjectDelta<UserType> delta = objectWrapper.getObjectDelta();
        ObjectDelta<UserType> deserializedDelta = deserialized.getObjectDelta();
        assertModificationsSize(delta, 1);
        assertTrue("Delta after serialization differs: " + deserializedDelta + " vs " + delta,
                delta.equivalent(deserializedDelta));
    }

    @Test
    public void test480NoResourceDeltaAfterSerialization() throws Exception {
        given("Resource opened as on resource page");
        Task task = getTestTask();
        WrapperContext ctx = createPageContext(task);
        ctx.setConfigureMappingType(true);
        PrismObjectWrapper<ResourceType> objectWrapper = createObjectWrapper(
                getObject(ResourceType.class, RESOURCE_DUMMY_OID), ItemStatus.NOT_CHANGED, ctx);

        when("Page serialized, whole tree created");
        PrismObjectWrapper<ResourceType> deserialized = SerializationUtils.clone(objectWrapper);
        List<ItemWrapper> allWrappers = new ArrayList<>();
        WebPrismUtil.collectWrappers(deserialized, allWrappers);

        then("No modification");
        assertModificationsSize(deserialized.getObjectDelta(), 0);
    }

    private WrapperContext createPageContext(Task task) {
        WrapperContext ctx = new WrapperContext(task, task.getResult());
        ctx.setCreateIfEmpty(true);
        return ctx;
    }

    private PrismContainerWrapper<Containerable> addEmptyAddFocusAction(
            PrismContainerValueWrapper<SynchronizationActionsType> actionsValue, Task task) throws Exception {
        PrismContainer<Containerable> addFocusContainer =
                actionsValue.getNewValue().findOrCreateContainer(SynchronizationActionsType.F_ADD_FOCUS);
        ItemWrapperFactory<PrismContainerWrapper<Containerable>, ?, ?> factory = getServiceLocator(task).getRegistry()
                .findWrapperFactory(addFocusContainer.getDefinition(), actionsValue.getNewValue());
        PrismContainerWrapper<Containerable> addFocus =
                factory.createWrapper(actionsValue, addFocusContainer, ItemStatus.ADDED, createPageContext(task));
        if (addFocus.isMultiValue()) {
            addFocus.getValues().add(getServiceLocator(task).createValueWrapper(
                    addFocus, addFocusContainer.createNewValue(), ValueStatus.ADDED, createPageContext(task)));
        }
        actionsValue.addItem(addFocus);
        return addFocus;
    }

    private ResourceType createResourceWithSynchronizationReaction() {
        ResourceType resource = new ResourceType()
                .name("resource with synchronization reaction");
        ResourceObjectTypeDefinitionType objectType = resource.beginSchemaHandling()
                .beginObjectType()
                .kind(ShadowKindType.ACCOUNT)
                .intent("default");
        objectType.beginSynchronization()
                .beginReaction()
                .situation(SynchronizationSituationType.UNMATCHED)
                .beginActions()
                .beginLink();
        return resource;
    }

    private PrismObjectWrapper<SystemConfigurationType> createMailTransportObjectWrapper(ExpressionType existingExpression)
            throws Exception {
        Task task = getTestTask();
        OperationResult result = task.getResult();

        SystemConfigurationType systemConfig = getSystemConfiguration().clone();
        MessageTransportConfigurationType transportConfiguration = new MessageTransportConfigurationType();
        MailTransportConfigurationType mailTransport = new MailTransportConfigurationType();
        mailTransport.setName("test");
        mailTransport.setRedirectToFile("target/mail-notifications.log");
        if (existingExpression != null) {
            mailTransport.setRecipientFilterExpression(existingExpression);
        }
        transportConfiguration.getMail().add(mailTransport);
        systemConfig.setMessageTransportConfiguration(transportConfiguration);

        WrapperContext ctx = new WrapperContext(task, result);
        ctx.setCreateIfEmpty(true);
        return createObjectWrapper(systemConfig.asPrismObject(), ItemStatus.NOT_CHANGED, ctx);
    }

    private PrismPropertyWrapper<ExpressionType> findRecipientFilterExpressionWrapper(
            PrismObjectWrapper<SystemConfigurationType> objectWrapper) throws SchemaException {
        PrismContainerWrapper<MailTransportConfigurationType> mailTransportWrapper = objectWrapper.findContainer(
                ItemPath.create(
                        SystemConfigurationType.F_MESSAGE_TRANSPORT_CONFIGURATION,
                        MessageTransportConfigurationType.F_MAIL));
        assertNotNull("Unexpected null mail transport wrapper", mailTransportWrapper);
        assertEquals("Unexpected number of mail transport wrapper values", 1, mailTransportWrapper.getValues().size());

        PrismPropertyWrapper<ExpressionType> recipientFilterExpression =
                mailTransportWrapper.getValues().get(0)
                        .findProperty(GeneralTransportConfigurationType.F_RECIPIENT_FILTER_EXPRESSION);
        assertNotNull("Unexpected null recipient filter expression wrapper", recipientFilterExpression);
        return recipientFilterExpression;
    }

    private PrismContainerValue<AssignmentType> createDummyResourceAssignment(PrismObjectWrapper<UserType> objectWrapper, int existingAssignments, Task task, OperationResult result) throws Exception {
        PrismContainerWrapper<AssignmentType> assignment = objectWrapper.findContainer(UserType.F_ASSIGNMENT);
        assertNotNull("unexpected null assignment wrapper", assignment);
        assertEquals("Unexpected values for assignment " + assignment.getValues().size(), existingAssignments, assignment.getValues().size());

        ModelServiceLocator locator = getServiceLocator(task);

        PrismContainerValue<AssignmentType> newAssignment = assignment.getItem().createNewValue();
        AssignmentType newAssignmentType = newAssignment.asContainerable();

        ConstructionType constructionType = new ConstructionType(locator.getPrismContext());
        constructionType.setResourceRef(ObjectTypeUtil.createObjectRef(resourceDummy, locator.getPrismContext()));
        constructionType.setKind(ShadowKindType.ACCOUNT);
        constructionType.setIntent("default");

        newAssignmentType.setConstruction(constructionType);

        PrismContainerValue<AssignmentType> newAssignmentClone = newAssignment.clone();

        WrapperContext ctx = new WrapperContext(task, result);
        ctx.setCreateIfEmpty(true);
        PrismContainerValueWrapper vw = locator.createValueWrapper(assignment, newAssignment, ValueStatus.ADDED, ctx);
        assignment.getValues().add(vw);

        return newAssignmentClone;
    }

    private ExpressionType createAsIsExpression() {
        ExpressionType expressionType = new ExpressionType();
        ObjectFactory objectFactory = new ObjectFactory();
        AsIsExpressionEvaluatorType asIsEvaluator = objectFactory.createAsIsExpressionEvaluatorType();
        JAXBElement<AsIsExpressionEvaluatorType> asIsJaxb = objectFactory.createAsIs(asIsEvaluator);

        expressionType.getExpressionEvaluator().add(asIsJaxb);
        return expressionType;
    }

    private <O extends ObjectType> void assertModificationsSize(ObjectDelta<O> delta, int expectedModifications) {
        assertNotNull("Unexpeted null delta", delta);
        logger.trace("Delta: {}", delta.debugDump());

        Collection<? extends ItemDelta<?, ?>> modifications = delta.getModifications();
        assertEquals("Unexpected modifications size", expectedModifications, modifications.size());

    }

    private <O extends ObjectType, D extends ItemDelta> void assertModification(ObjectDelta<O> delta, ItemPath itemPath, ModificationTypeType modificationType, Object... expectedValues) {
        D modification = (D) delta.findItemDelta(itemPath);
        assertNotNull("Unexpected null delta for " + itemPath, modification);
        Collection<? extends PrismValue> modificationValues = null;
        switch (modificationType) {
            case ADD:
                assertTrue("Expected add modification but was" + modification, modification.isAdd());
                modificationValues = modification.getValuesToAdd();
                break;
            case REPLACE:
                assertTrue("Expected replace modification but was" + modification, modification.isReplace());
                modificationValues = modification.getValuesToReplace();
                break;
            case DELETE:
                assertTrue("Expected delete modification but was" + modification, modification.isDelete());
                modificationValues = modification.getValuesToDelete();
                break;
        }

        assertEquals("Unexpected numbers of values", expectedValues.length, modificationValues.size());
        List<Object> realValues = modificationValues.stream().map(v -> v.getRealValue()).collect(Collectors.toList());
        for (Object expectedValue : expectedValues) {
            if (!realValues.contains(expectedValue)) {
                AssertJUnit.fail("Expected value: " + expectedValue + " not present in delta. Values present: " + realValues);
            }
        }

    }

    private <O extends ObjectType> PrismObjectWrapper<O> createObjectWrapper(
            PrismObject<O> object, ItemStatus status, WrapperContext context) throws Exception {
        ModelServiceLocator locator = getServiceLocator(context.getTask());
        PrismObjectWrapperFactory<O> objectFactory = locator.findObjectWrapperFactory(object.getDefinition());

        return objectFactory.createObjectWrapper(object, status, context);
    }
}
