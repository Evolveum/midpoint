/*
 * Copyright (C) 2010-2025 Evolveum and contributors
 *
 * This work is dual-licensed under the Apache License 2.0
 * and European Union Public License. See LICENSE file for details.
 */

package com.evolveum.midpoint.smart.impl;

import static com.evolveum.midpoint.schema.constants.SchemaConstants.ICFS_NAME;
import static com.evolveum.midpoint.schema.constants.SchemaConstants.ICFS_NAME_PATH;
import static com.evolveum.midpoint.schema.constants.SchemaConstants.ICFS_UID;
import static com.evolveum.midpoint.schema.constants.SchemaConstants.NS_RI;
import static com.evolveum.midpoint.schema.processor.ResourceObjectTypeIdentification.ACCOUNT_DEFAULT;
import static com.evolveum.midpoint.smart.impl.DescriptiveItemPath.asStringSimple;
import static com.evolveum.midpoint.test.util.MidPointTestConstants.TEST_RESOURCES_DIR;
import static com.evolveum.midpoint.xml.ns._public.common.common_3.ObjectClassSizeEstimationPrecisionType.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.testng.Assert.expectThrows;
import static org.testng.AssertJUnit.assertEquals;
import static org.testng.AssertJUnit.assertNotNull;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.ZonedDateTime;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;
import javax.sql.DataSource;
import javax.xml.namespace.QName;

import com.evolveum.midpoint.schema.util.SmartIntegrationArtifactUtil;
import com.evolveum.midpoint.smart.api.ClientCallContext;
import com.evolveum.midpoint.smart.api.InsufficientPermissionsException;
import com.evolveum.midpoint.smart.api.ServiceClient;

import org.jetbrains.annotations.NotNull;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ContextConfiguration;
import org.testng.annotations.Test;

import com.evolveum.midpoint.model.test.CommonInitialObjects;
import com.evolveum.midpoint.model.test.smart.MockServiceClientImpl;
import com.evolveum.midpoint.prism.PrismContext;
import com.evolveum.midpoint.prism.path.ItemName;
import com.evolveum.midpoint.prism.path.ItemPath;
import com.evolveum.midpoint.prism.xml.XmlTypeConverter;
import com.evolveum.midpoint.repo.common.activity.ActivityInterruptedException;
import com.evolveum.midpoint.schema.processor.ResourceObjectTypeIdentification;
import com.evolveum.midpoint.schema.result.OperationResult;
import com.evolveum.midpoint.schema.util.Resource;
import com.evolveum.midpoint.schema.util.SmartMetadataUtil;
import com.evolveum.midpoint.smart.impl.DummyScenario.Account;
import com.evolveum.midpoint.smart.impl.activities.ObjectClassStatisticsComputer;
import com.evolveum.midpoint.smart.impl.activities.ObjectTypeStatisticsComputer;
import com.evolveum.midpoint.task.api.Task;
import com.evolveum.midpoint.test.DummyTestResource;
import com.evolveum.midpoint.test.TestObject;
import com.evolveum.midpoint.util.exception.CommonException;
import com.evolveum.midpoint.util.exception.SchemaException;
import com.evolveum.midpoint.xml.ns._public.common.common_3.*;

/**
 * Unit tests for the Smart Integration Service implementation.
 *
 * It is unclear if this class will ever be used.
 */
@ContextConfiguration(locations = { "classpath:ctx-smart-integration-test-main.xml" })
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
public class TestSmartIntegrationServiceImpl extends AbstractSmartIntegrationTest {

    private static final File TEST_DIR = new File(TEST_RESOURCES_DIR, "smart");

    private static final File TEST_100_STATISTICS = new File(TEST_DIR, "test-100-statistics.xml");
    private static final File TEST_1XX_STATISTICS = new File(TEST_DIR, "test-1xx-statistics.xml");
    private static final File TEST_110_EXPECTED_REQUEST = new File(TEST_DIR, "test-110-expected-request.json");

    private static final TestObject<UserType> USER_JACK = TestObject.file(TEST_DIR, "user-jack.xml", "84d2ff68-9b32-4ef4-b87b-02536fd5e83c");
    private static final TestObject<UserType> USER_JIM = TestObject.file(TEST_DIR, "user-jim.xml", "8f433649-6cc4-401b-910f-10fa5449f14c");
    private static final TestObject<UserType> USER_ALICE = TestObject.file(TEST_DIR, "user-alice.xml", "79df4c1f-6480-4eb8-9db7-863e25d5b5fa");
    private static final TestObject<UserType> USER_BOB = TestObject.file(TEST_DIR, "user-bob.xml", "30cef119-71b6-42b3-9762-5c649b2a2b6a");

    private static final TestObject<UserType> USER1 = TestObject.file(TEST_DIR, "user1.xml", "00000000-0000-0000-0000-999000001001");
    private static final TestObject<UserType> USER2 = TestObject.file(TEST_DIR, "user2.xml", "00000000-0000-0000-0000-999000001002");
    private static final TestObject<UserType> USER3 = TestObject.file(TEST_DIR, "user3.xml", "00000000-0000-0000-0000-999000001003");
    private static final TestObject<SchemaType> SCHEMA_MY_CUSTOMER = TestObject.file(TEST_DIR, "schema-my-customer.xml", "f9fa99f6-51b7-4eb1-9c72-46ecb9133e1f");
    private static final String NS_MY_CUSTOMER = "http://evolveum.com/myCustomer/poc";
    private static final ItemName EXT_DEPARTMENT_NUMBER = new ItemName(NS_MY_CUSTOMER, "departmentNumber", "myCustomer");
    private static final ItemPath EXT_DEPARTMENT_NUMBER_PATH = ItemPath.create(ObjectType.F_EXTENSION, EXT_DEPARTMENT_NUMBER);

    private static final ResourceObjectTypeIdentification GENERIC_ORGANIZATIONAL_UNIT =
            ResourceObjectTypeIdentification.of(ShadowKindType.GENERIC, "organizationalUnit");

    private static DummyScenario dummyForObjectTypes;
    private static DummyScenario dummyForMappingsAndCorrelation;

    private static final DummyTestResource RESOURCE_DUMMY_FOR_COUNTING_NO_PAGING = new DummyTestResource(
            TEST_DIR, "resource-dummy-for-counting-no-paging.xml", "66b5be3a-5ea8-4d4d-ba11-89b190815da7",
            "for-counting-no-paging",
            c -> DummyScenario.on(c).initialize());
    private static final DummyTestResource RESOURCE_DUMMY_FOR_COUNTING_WITH_PAGING = new DummyTestResource(
            TEST_DIR, "resource-dummy-for-counting-with-paging.xml", "8032d4d4-bb93-4837-a35e-274407f00f36",
            "for-counting-with-paging",
            c -> DummyScenario.on(c).initialize());
    private static final DummyTestResource RESOURCE_DUMMY_FOR_SUGGEST_OBJECT_TYPES = new DummyTestResource(
            TEST_DIR, "resource-dummy-for-suggest-object-types.xml", "4e673bd5-661e-4037-9e19-557ea485238b",
            "for-suggest-object-types",
            c -> dummyForObjectTypes = DummyScenario.on(c).initialize());
    private static final DummyTestResource RESOURCE_DUMMY_FOR_SUGGEST_MAPPINGS_AND_CORRELATION = new DummyTestResource(
            TEST_DIR, "resource-dummy-for-suggest-mappings-and-correlation.xml", "a51dac70-6fbb-4c9a-9827-465c844afdc6",
            "for-suggest-mappings-and-correlation",
            c -> dummyForMappingsAndCorrelation = DummyScenario.on(c).initialize());
    private static final DummyTestResource RESOURCE_DUMMY_FOR_STATS_CALCULATION = new DummyTestResource(
            TEST_DIR, "resource-dummy-for-stats-calculation.xml", "c54f62c3-689b-4e99-9bde-4165559ed546",
            "for-stats",
            c -> DummyScenario.on(c).initialize());

    @Autowired
    private StatisticsService statisticsService;

    @Autowired
    private SchemaMatchService schemaMatchService;

    @Autowired
    private DataSource dataSource;

    @Override
    public void initSystem(Task initTask, OperationResult initResult) throws Exception {
        super.initSystem(initTask, initResult);

        initTestObjects(initTask, initResult,
                CommonInitialObjects.ARCHETYPE_VALUE_ORIGIN,
                CommonInitialObjects.SERVICE_ORIGIN_ARTIFICIAL_INTELLIGENCE);
        addObject(SCHEMA_MY_CUSTOMER, initTask, initResult);

        initAndTestDummyResource(RESOURCE_DUMMY_FOR_COUNTING_NO_PAGING, initTask, initResult);
        initAndTestDummyResource(RESOURCE_DUMMY_FOR_COUNTING_WITH_PAGING, initTask, initResult);
        initAndTestDummyResource(RESOURCE_DUMMY_FOR_SUGGEST_OBJECT_TYPES, initTask, initResult);
        initAndTestDummyResource(RESOURCE_DUMMY_FOR_SUGGEST_MAPPINGS_AND_CORRELATION, initTask, initResult);
        initAndTestDummyResource(RESOURCE_DUMMY_FOR_STATS_CALCULATION, initTask, initResult);

        createDummyAccounts();

        initTestObjects(initTask, initResult, USER_JACK, USER_JIM, USER_ALICE, USER_BOB, USER1, USER2, USER3);
        createAndLinkAccounts(initTask, initResult);
        populateMappingSuggestionExtensionSamples(initTask, initResult);
    }

    private void createDummyAccounts() throws Exception {
        var c = dummyForObjectTypes.getController();
        c.addAccount("jack")
                .addAttributeValues(DummyScenario.Account.AttributeNames.FULLNAME.local(), "Jack Sparrow")
                .addAttributeValues(DummyScenario.Account.AttributeNames.PERSONAL_NUMBER.local(), "admin")
                .addAttributeValues(DummyScenario.Account.AttributeNames.EMAIL.local(), "jack@evolveum.com")
                .addAttributeValues(DummyScenario.Account.AttributeNames.STATUS.local(), "active")
                .addAttributeValues(DummyScenario.Account.AttributeNames.TYPE.local(), "employee")
                .addAttributeValues(DummyScenario.Account.AttributeNames.PHONE.local(), "+420601040027");

        c.addAccount("jim")
                .addAttributeValues(DummyScenario.Account.AttributeNames.FULLNAME.local(), "Jim Hacker")
                .addAttributeValues(DummyScenario.Account.AttributeNames.PERSONAL_NUMBER.local(), "admin")
                .addAttributeValues(DummyScenario.Account.AttributeNames.EMAIL.local(), "jim@evolveum.com")
                .addAttributeValues(DummyScenario.Account.AttributeNames.STATUS.local(), "inactive");

        c.addAccount("alice")
                .addAttributeValues(DummyScenario.Account.AttributeNames.FULLNAME.local(), "Alice Wonderland")
                .addAttributeValues(DummyScenario.Account.AttributeNames.PERSONAL_NUMBER.local(), "admin")
                .addAttributeValues(DummyScenario.Account.AttributeNames.EMAIL.local(), "alice@evolveum.com")
                .addAttributeValues(DummyScenario.Account.AttributeNames.PHONE.local(), "+421900111222")
                .addAttributeValues(DummyScenario.Account.AttributeNames.STATUS.local(), "active")
                .addAttributeValues(DummyScenario.Account.AttributeNames.TYPE.local(), "manager")
                .addAttributeValues(DummyScenario.Account.AttributeNames.DEPARTMENT.local(), "Sales");

        c.addAccount("bob")
                .addAttributeValues(DummyScenario.Account.AttributeNames.FULLNAME.local(), "Bob Builder")
                .addAttributeValues(DummyScenario.Account.AttributeNames.PERSONAL_NUMBER.local(), "admin")
                .addAttributeValues(DummyScenario.Account.AttributeNames.EMAIL.local(), "bob@evolveum.com")
                .addAttributeValues(DummyScenario.Account.AttributeNames.PHONE.local(), "+421900333444")
                .addAttributeValues(DummyScenario.Account.AttributeNames.STATUS.local(), "inactive")
                .addAttributeValues(DummyScenario.Account.AttributeNames.TYPE.local(), "contractor")
                .addAttributeValues(DummyScenario.Account.AttributeNames.DEPARTMENT.local(), "Engineering");

        c.addAccount("eve")
                .addAttributeValues(DummyScenario.Account.AttributeNames.FULLNAME.local(), "Eve Adams")
                .addAttributeValues(DummyScenario.Account.AttributeNames.PERSONAL_NUMBER.local(), "admin")
                .addAttributeValues(DummyScenario.Account.AttributeNames.EMAIL.local(), "eve@evolveum.com")
                .addAttributeValues(DummyScenario.Account.AttributeNames.STATUS.local(), "inactive")
                .addAttributeValues(DummyScenario.Account.AttributeNames.TYPE.local(), "employee")
                .addAttributeValue(DummyScenario.Account.AttributeNames.CREATED.local(), ZonedDateTime.parse("2023-09-01T12:00:00Z"));
    }

    private void createAndLinkAccounts(Task initTask, OperationResult initResult) throws Exception {
        var a = dummyForMappingsAndCorrelation.account;
        a.add("jack")
                .addAttributeValues(DummyScenario.Account.AttributeNames.FULLNAME.local(), "Jack Sparrow")
                .addAttributeValues(DummyScenario.Account.AttributeNames.STATUS.local(), "a")
                .addAttributeValues(DummyScenario.Account.AttributeNames.TYPE.local(), "e")
                .addAttributeValues(DummyScenario.Account.AttributeNames.PHONE.local(), "+420-601-040-027");
        linkAccount(USER_JACK, initTask, initResult);
        a.add("jim")
                .addAttributeValues(DummyScenario.Account.AttributeNames.FULLNAME.local(), "Jim Hacker")
                .addAttributeValues(DummyScenario.Account.AttributeNames.STATUS.local(), "i")
                .addAttributeValues(DummyScenario.Account.AttributeNames.PHONE.local(), "+99-123-456-789");
        linkAccount(USER_JIM, initTask, initResult);
        a.add("alice")
                .addAttributeValues(DummyScenario.Account.AttributeNames.FULLNAME.local(), "Alice Wonderland")
                .addAttributeValues(DummyScenario.Account.AttributeNames.PHONE.local(), "+421-900-111-222")
                .addAttributeValues(DummyScenario.Account.AttributeNames.STATUS.local(), "a")
                .addAttributeValues(DummyScenario.Account.AttributeNames.TYPE.local(), "c");
        linkAccount(USER_ALICE, initTask, initResult);
        a.add("bob")
                .addAttributeValues(DummyScenario.Account.AttributeNames.FULLNAME.local(), "Bob Builder")
                .addAttributeValues(DummyScenario.Account.AttributeNames.PHONE.local(), "+421-900-333-444")
                .addAttributeValues(DummyScenario.Account.AttributeNames.STATUS.local(), "i")
                .addAttributeValues(DummyScenario.Account.AttributeNames.TYPE.local(), "c");
        linkAccount(USER_BOB, initTask, initResult);
    }

    private void populateMappingSuggestionExtensionSamples(Task task, OperationResult result) throws Exception {
        populateMappingSuggestionExtensionSample(USER_ALICE, "A", task, result);
        populateMappingSuggestionExtensionSample(USER_BOB, "B", task, result);
        populateMappingSuggestionExtensionSample(USER_JACK, "C", task, result);
        populateMappingSuggestionExtensionSample(USER_JIM, "D", task, result);
    }

    private void populateMappingSuggestionExtensionSample(
            TestObject<UserType> user, String value, Task task, OperationResult result) throws Exception {
        modifyUserReplace(user.oid, EXT_DEPARTMENT_NUMBER_PATH, task, result, value);
        dummyForMappingsAndCorrelation.account.getByNameRequired(user.getNameOrig())
                .replaceAttributeValues(Account.AttributeNames.DEPARTMENT.local(), value);
    }

    private void linkAccount(TestObject<?> user, Task task, OperationResult result) throws CommonException, IOException {
        var shadow = findShadowRequest()
                .withResource(RESOURCE_DUMMY_FOR_SUGGEST_MAPPINGS_AND_CORRELATION.getObjectable())
                .withDefaultAccountType()
                .withNameValue(user.getNameOrig())
                .build().findRequired(task, result);
        executeChanges(
                PrismContext.get().deltaFor(UserType.class)
                        .item(UserType.F_LINK_REF)
                        .add(shadow.getRef())
                        .asObjectDelta(user.oid),
                null, task, result);
    }

    private String pickWeightedRandom(String[] values, int[] weights, Random rand) {
        int totalWeight = 0;
        for (int w : weights) {totalWeight += w;}
        int r = rand.nextInt(totalWeight);
        int cumulative = 0;
        for (int i = 0; i < values.length; i++) {
            cumulative += weights[i];
            if (r < cumulative) {
                return values[i];
            }
        }
        return values[values.length - 1];
    }

    private void addDummyAccountsExceedingLimit() throws Exception {
        var c = dummyForObjectTypes.getController();
        String[] departments = { "HR", "Engineering", "Sales", "Marketing", "IT", "Finance", "Support" };
        int[] departmentWeights = { 1, 5, 3, 2, 4, 2, 1 };

        String[] types = { "employee", "manager", "contractor", "intern" };
        int[] typeWeights = { 7, 1, 3, 1 };

        String[] statuses = { "active", "inactive" };
        int[] statusWeights = { 8, 2 };

        Random rand = new Random();

        for (int i = 1; i <= 100; i++) {
            String username = "user" + i;
            String personalNumber = String.format("%08d", 10000000 + i);
            String department = pickWeightedRandom(departments, departmentWeights, rand);
            String type = pickWeightedRandom(types, typeWeights, rand);
            String status = pickWeightedRandom(statuses, statusWeights, rand);
            String phone = String.format("+1555%07d", i);
            String fullname = "User Fullname " + i;
            String description = "Test user number " + i;
            String email = username + "@example.com";

            if (c.getDummyResource().getAccountByName(username) == null) {
                c.addAccount(username)
                        .addAttributeValues(DummyScenario.Account.AttributeNames.PERSONAL_NUMBER.local(), personalNumber)
                        .addAttributeValues(DummyScenario.Account.AttributeNames.DEPARTMENT.local(), department)
                        .addAttributeValues(DummyScenario.Account.AttributeNames.TYPE.local(), type)
                        .addAttributeValues(DummyScenario.Account.AttributeNames.STATUS.local(), status)
                        .addAttributeValues(DummyScenario.Account.AttributeNames.PHONE.local(), phone)
                        .addAttributeValues(DummyScenario.Account.AttributeNames.DESCRIPTION.local(), description)
                        .addAttributeValues(DummyScenario.Account.AttributeNames.FULLNAME.local(), fullname)
                        .addAttributeValues(DummyScenario.Account.AttributeNames.EMAIL.local(), email);
            }
        }
    }

    private void addDummyAccountsWithAffixes() throws Exception {
        var c = dummyForObjectTypes.getController();
        c.addAccount("carol")
                .addAttributeValues(DummyScenario.Account.AttributeNames.FULLNAME.local(), "Carol Danvers")
                .addAttributeValues(DummyScenario.Account.AttributeNames.PERSONAL_NUMBER.local(), "adm_12šč3")
                .addAttributeValues(DummyScenario.Account.AttributeNames.EMAIL.local(), "carol.prod@evolveum.com")
                .addAttributeValues(DummyScenario.Account.AttributeNames.STATUS.local(), "active")
                .addAttributeValues(DummyScenario.Account.AttributeNames.TYPE.local(), "employee")
                .addAttributeValues(DummyScenario.Account.AttributeNames.DEPARTMENT.local(), "IT");

        c.addAccount("dave")
                .addAttributeValues(DummyScenario.Account.AttributeNames.FULLNAME.local(), "Dave Grohl")
                .addAttributeValues(DummyScenario.Account.AttributeNames.PERSONAL_NUMBER.local(), "456admin")
                .addAttributeValues(DummyScenario.Account.AttributeNames.EMAIL.local(), "dave.priv@evolveum.com")
                .addAttributeValues(DummyScenario.Account.AttributeNames.STATUS.local(), "inactive")
                .addAttributeValues(DummyScenario.Account.AttributeNames.TYPE.local(), "manager")
                .addAttributeValues(DummyScenario.Account.AttributeNames.DEPARTMENT.local(), "Finance");

        c.addAccount("susan")
                .addAttributeValues(DummyScenario.Account.AttributeNames.FULLNAME.local(), "Susan Calvin")
                .addAttributeValues(DummyScenario.Account.AttributeNames.PERSONAL_NUMBER.local(), "789_prod")
                .addAttributeValues(DummyScenario.Account.AttributeNames.EMAIL.local(), "susan.adm@evolveum.com")
                .addAttributeValues(DummyScenario.Account.AttributeNames.STATUS.local(), "active")
                .addAttributeValues(DummyScenario.Account.AttributeNames.TYPE.local(), "contractor")
                .addAttributeValues(DummyScenario.Account.AttributeNames.DEPARTMENT.local(), "Engineering");

        c.addAccount("tom")
                .addAttributeValues(DummyScenario.Account.AttributeNames.FULLNAME.local(), "Tom Sawyer")
                .addAttributeValues(DummyScenario.Account.AttributeNames.PERSONAL_NUMBER.local(), "usr_321")
                .addAttributeValues(DummyScenario.Account.AttributeNames.EMAIL.local(), "tom.usr@evolveum.com")
                .addAttributeValues(DummyScenario.Account.AttributeNames.STATUS.local(), "inactive")
                .addAttributeValues(DummyScenario.Account.AttributeNames.TYPE.local(), "intern")
                .addAttributeValues(DummyScenario.Account.AttributeNames.DEPARTMENT.local(), "Marketing");

        c.addAccount("greg")
                .addAttributeValues(DummyScenario.Account.AttributeNames.FULLNAME.local(), "Greg House")
                .addAttributeValues(DummyScenario.Account.AttributeNames.PERSONAL_NUMBER.local(), "adm_654")
                .addAttributeValues(DummyScenario.Account.AttributeNames.EMAIL.local(), "greg.user@evolveum.com")
                .addAttributeValues(DummyScenario.Account.AttributeNames.STATUS.local(), "active")
                .addAttributeValues(DummyScenario.Account.AttributeNames.TYPE.local(), "employee")
                .addAttributeValues(DummyScenario.Account.AttributeNames.DEPARTMENT.local(), "Support");

        c.addAccount("lisa")
                .addAttributeValues(DummyScenario.Account.AttributeNames.FULLNAME.local(), "Lisa Simpson")
                .addAttributeValues(DummyScenario.Account.AttributeNames.PERSONAL_NUMBER.local(), "ADM_987")
                .addAttributeValues(DummyScenario.Account.AttributeNames.EMAIL.local(), "lisa.eng@evolveum.com")
                .addAttributeValues(DummyScenario.Account.AttributeNames.STATUS.local(), "active")
                .addAttributeValues(DummyScenario.Account.AttributeNames.TYPE.local(), "manager")
                .addAttributeValues(DummyScenario.Account.AttributeNames.DEPARTMENT.local(), "Engineering");

        c.addAccount("mark")
                .addAttributeValues(DummyScenario.Account.AttributeNames.FULLNAME.local(), "Mark Watney")
                .addAttributeValues(DummyScenario.Account.AttributeNames.PERSONAL_NUMBER.local(), "int-741")
                .addAttributeValues(DummyScenario.Account.AttributeNames.EMAIL.local(), "mark.ops@evolveum.com")
                .addAttributeValues(DummyScenario.Account.AttributeNames.STATUS.local(), "inactive")
                .addAttributeValues(DummyScenario.Account.AttributeNames.TYPE.local(), "contractor")
                .addAttributeValues(DummyScenario.Account.AttributeNames.DEPARTMENT.local(), "IT");

        c.addAccount("nina")
                .addAttributeValues(DummyScenario.Account.AttributeNames.FULLNAME.local(), "Nina Sharp")
                .addAttributeValues(DummyScenario.Account.AttributeNames.PERSONAL_NUMBER.local(), "svc_852.int")
                .addAttributeValues(DummyScenario.Account.AttributeNames.EMAIL.local(), "nina.svc@evolveum.com")
                .addAttributeValues(DummyScenario.Account.AttributeNames.STATUS.local(), "active")
                .addAttributeValues(DummyScenario.Account.AttributeNames.TYPE.local(), "intern")
                .addAttributeValues(DummyScenario.Account.AttributeNames.DEPARTMENT.local(), "HR");

        c.addAccount("oliver")
                .addAttributeValues(DummyScenario.Account.AttributeNames.FULLNAME.local(), "Oliver Queen")
                .addAttributeValues(DummyScenario.Account.AttributeNames.PERSONAL_NUMBER.local(), "int.963_int")
                .addAttributeValues(DummyScenario.Account.AttributeNames.EMAIL.local(), "oliver.int@evolveum.com")
                .addAttributeValues(DummyScenario.Account.AttributeNames.STATUS.local(), "inactive")
                .addAttributeValues(DummyScenario.Account.AttributeNames.TYPE.local(), "employee")
                .addAttributeValues(DummyScenario.Account.AttributeNames.DEPARTMENT.local(), "Sales");

        c.addAccount("peter")
                .addAttributeValues(DummyScenario.Account.AttributeNames.FULLNAME.local(), "Peter Parker")
                .addAttributeValues(DummyScenario.Account.AttributeNames.PERSONAL_NUMBER.local(), "int_159")
                .addAttributeValues(DummyScenario.Account.AttributeNames.EMAIL.local(), "peter.ext@evolveum.com")
                .addAttributeValues(DummyScenario.Account.AttributeNames.STATUS.local(), "active")
                .addAttributeValues(DummyScenario.Account.AttributeNames.TYPE.local(), "manager")
                .addAttributeValues(DummyScenario.Account.AttributeNames.DEPARTMENT.local(), "Marketing");

        c.addAccount("quinn")
                .addAttributeValues(DummyScenario.Account.AttributeNames.FULLNAME.local(), "Quinn Fabray")
                .addAttributeValues(DummyScenario.Account.AttributeNames.PERSONAL_NUMBER.local(), "INT.753")
                .addAttributeValues(DummyScenario.Account.AttributeNames.EMAIL.local(), "quinn.ro@evolveum.com")
                .addAttributeValues(DummyScenario.Account.AttributeNames.STATUS.local(), "inactive")
                .addAttributeValues(DummyScenario.Account.AttributeNames.TYPE.local(), "intern")
                .addAttributeValues(DummyScenario.Account.AttributeNames.DEPARTMENT.local(), "Finance");

        c.addAccount("rachel")
                .addAttributeValues(DummyScenario.Account.AttributeNames.FULLNAME.local(), "Rachel Green")
                .addAttributeValues(DummyScenario.Account.AttributeNames.PERSONAL_NUMBER.local(), "int-357")
                .addAttributeValues(DummyScenario.Account.AttributeNames.EMAIL.local(), "rachel.rw@evolveum.com")
                .addAttributeValues(DummyScenario.Account.AttributeNames.STATUS.local(), "active")
                .addAttributeValues(DummyScenario.Account.AttributeNames.TYPE.local(), "employee")
                .addAttributeValues(DummyScenario.Account.AttributeNames.DEPARTMENT.local(), "HR");
    }

    private void addDummyAccountsWithDN() throws Exception {
        var c = dummyForObjectTypes.getController();
        c.addAccount("alex")
                .addAttributeValues(DummyScenario.Account.AttributeNames.FULLNAME.local(), "Alex Murphy")
                .addAttributeValues(DummyScenario.Account.AttributeNames.PERSONAL_NUMBER.local(), "usr_001")
                .addAttributeValues(DummyScenario.Account.AttributeNames.EMAIL.local(), "alex.eng@evolveum.com")
                .addAttributeValues(DummyScenario.Account.AttributeNames.STATUS.local(), "active")
                .addAttributeValues(DummyScenario.Account.AttributeNames.TYPE.local(), "employee")
                .addAttributeValues(DummyScenario.Account.AttributeNames.DEPARTMENT.local(), "Engineering")
                .addAttributeValues(DummyScenario.Account.AttributeNames.DN.local(), "CN=alex\\,OU=Employees,DC=evolveum,DC=com");

        c.addAccount("brenda")
                .addAttributeValues(DummyScenario.Account.AttributeNames.FULLNAME.local(), "Brenda Starr")
                .addAttributeValues(DummyScenario.Account.AttributeNames.PERSONAL_NUMBER.local(), "adm_002")
                .addAttributeValues(DummyScenario.Account.AttributeNames.EMAIL.local(), "brenda.it@evolveum.com")
                .addAttributeValues(DummyScenario.Account.AttributeNames.STATUS.local(), "inactive")
                .addAttributeValues(DummyScenario.Account.AttributeNames.TYPE.local(), "manager")
                .addAttributeValues(DummyScenario.Account.AttributeNames.DEPARTMENT.local(), "IT")
                .addAttributeValues(DummyScenario.Account.AttributeNames.DN.local(), "CN\\=brenda,OU\\=Employees,OU\\=IT,DC\\=evolveum,DC\\=com");

        c.addAccount("carl")
                .addAttributeValues(DummyScenario.Account.AttributeNames.FULLNAME.local(), "Carl Johnson")
                .addAttributeValues(DummyScenario.Account.AttributeNames.PERSONAL_NUMBER.local(), "adm_003")
                .addAttributeValues(DummyScenario.Account.AttributeNames.EMAIL.local(), "carl.hr@evolveum.com")
                .addAttributeValues(DummyScenario.Account.AttributeNames.STATUS.local(), "active")
                .addAttributeValues(DummyScenario.Account.AttributeNames.TYPE.local(), "contractor")
                .addAttributeValues(DummyScenario.Account.AttributeNames.DEPARTMENT.local(), "HR")
                .addAttributeValues(DummyScenario.Account.AttributeNames.DN.local(), "CN=carl,DC=evolveum,DC=com");

        c.addAccount("dina")
                .addAttributeValues(DummyScenario.Account.AttributeNames.FULLNAME.local(), "Dina Mendez")
                .addAttributeValues(DummyScenario.Account.AttributeNames.PERSONAL_NUMBER.local(), "int_556")
                .addAttributeValues(DummyScenario.Account.AttributeNames.EMAIL.local(), "dina.sales@evolveum.com")
                .addAttributeValues(DummyScenario.Account.AttributeNames.STATUS.local(), "active")
                .addAttributeValues(DummyScenario.Account.AttributeNames.TYPE.local(), "intern")
                .addAttributeValues(DummyScenario.Account.AttributeNames.DEPARTMENT.local(), "Sales")
                .addAttributeValues(DummyScenario.Account.AttributeNames.DN.local(), "CN\\=dina\\,OU\\=Employees\\,DC\\=evolveum\\,DC\\=com");

        c.addAccount("elena")
                .addAttributeValues(DummyScenario.Account.AttributeNames.FULLNAME.local(), "Elena Gilbert")
                .addAttributeValues(DummyScenario.Account.AttributeNames.PERSONAL_NUMBER.local(), "int_110")
                .addAttributeValues(DummyScenario.Account.AttributeNames.EMAIL.local(), "elena.eng@evolveum.com")
                .addAttributeValues(DummyScenario.Account.AttributeNames.STATUS.local(), "inactive")
                .addAttributeValues(DummyScenario.Account.AttributeNames.TYPE.local(), "manager")
                .addAttributeValues(DummyScenario.Account.AttributeNames.DEPARTMENT.local(), "Engineering")
                .addAttributeValues(DummyScenario.Account.AttributeNames.DN.local(), "CN=elena,OU=Employees,DC=evolveum,DC=com");

        c.addAccount("felix")
                .addAttributeValues(DummyScenario.Account.AttributeNames.FULLNAME.local(), "Felix Leiter")
                .addAttributeValues(DummyScenario.Account.AttributeNames.PERSONAL_NUMBER.local(), "emp_007")
                .addAttributeValues(DummyScenario.Account.AttributeNames.EMAIL.local(), "felix.it@evolveum.com")
                .addAttributeValues(DummyScenario.Account.AttributeNames.STATUS.local(), "active")
                .addAttributeValues(DummyScenario.Account.AttributeNames.TYPE.local(), "employee")
                .addAttributeValues(DummyScenario.Account.AttributeNames.DEPARTMENT.local(), "IT")
                .addAttributeValues(DummyScenario.Account.AttributeNames.DN.local(), "CN=felix,OU=Employees,OU=IT,DC=evolveum,DC=com");

        c.addAccount("gina")
                .addAttributeValues(DummyScenario.Account.AttributeNames.FULLNAME.local(), "Gina Torres")
                .addAttributeValues(DummyScenario.Account.AttributeNames.PERSONAL_NUMBER.local(), "svc_204")
                .addAttributeValues(DummyScenario.Account.AttributeNames.EMAIL.local(), "gina.hr@evolveum.com")
                .addAttributeValues(DummyScenario.Account.AttributeNames.STATUS.local(), "active")
                .addAttributeValues(DummyScenario.Account.AttributeNames.TYPE.local(), "employee")
                .addAttributeValues(DummyScenario.Account.AttributeNames.DEPARTMENT.local(), "HR")
                .addAttributeValues(DummyScenario.Account.AttributeNames.DN.local(), "CN=gina,OU=Employees,OU=HR,DC=evolveum,DC=com");

        c.addAccount("henry")
                .addAttributeValues(DummyScenario.Account.AttributeNames.FULLNAME.local(), "Henry Cavill")
                .addAttributeValues(DummyScenario.Account.AttributeNames.PERSONAL_NUMBER.local(), "adm_888")
                .addAttributeValues(DummyScenario.Account.AttributeNames.EMAIL.local(), "henry.sales@evolveum.com")
                .addAttributeValues(DummyScenario.Account.AttributeNames.STATUS.local(), "inactive")
                .addAttributeValues(DummyScenario.Account.AttributeNames.TYPE.local(), "contractor")
                .addAttributeValues(DummyScenario.Account.AttributeNames.DEPARTMENT.local(), "Sales")
                .addAttributeValues(DummyScenario.Account.AttributeNames.DN.local(), "CN=henry,OU=Contractors,OU=IT,OU=Contractors,OU=IT,DC=evolveum,DC=com");

        c.addAccount("isabel")
                .addAttributeValues(DummyScenario.Account.AttributeNames.FULLNAME.local(), "Isabel Archer")
                .addAttributeValues(DummyScenario.Account.AttributeNames.PERSONAL_NUMBER.local(), "usr_034")
                .addAttributeValues(DummyScenario.Account.AttributeNames.EMAIL.local(), "isabel.hr@evolveum.com")
                .addAttributeValues(DummyScenario.Account.AttributeNames.STATUS.local(), "active")
                .addAttributeValues(DummyScenario.Account.AttributeNames.TYPE.local(), "intern")
                .addAttributeValues(DummyScenario.Account.AttributeNames.DEPARTMENT.local(), "HR")
                .addAttributeValues(DummyScenario.Account.AttributeNames.DN.local(), "CN=isabel,OU=Employees,OU=IT,DC=evolveum,DC=com");

        c.addAccount("jackie")
                .addAttributeValues(DummyScenario.Account.AttributeNames.FULLNAME.local(), "Jack Sparrow")
                .addAttributeValues(DummyScenario.Account.AttributeNames.PERSONAL_NUMBER.local(), "emp_375")
                .addAttributeValues(DummyScenario.Account.AttributeNames.EMAIL.local(), "jack.sales@evolveum.com")
                .addAttributeValues(DummyScenario.Account.AttributeNames.STATUS.local(), "active")
                .addAttributeValues(DummyScenario.Account.AttributeNames.TYPE.local(), "employee")
                .addAttributeValues(DummyScenario.Account.AttributeNames.DEPARTMENT.local(), "Sales")
                .addAttributeValues(DummyScenario.Account.AttributeNames.DN.local(), "CN=jack,OU=Employees,OU=HR,DC=evolveum,DC=com");
    }

    @Test
    public void test040DescriptiveItemPath() {
        QName Q_GIVEN_NAME = new QName("http://midpoint.evolveum.com/xml/ns/public/common/common-3", "givenName", "c");
        QName Q_EMAIL = new QName("http://midpoint.evolveum.com/xml/ns/public/common/common-3", "email", "c");
        QName Q_VALUE = new QName("http://midpoint.evolveum.com/xml/ns/public/common/common-3", "value", "c");

        // Test Empty
        DescriptiveItemPath path = DescriptiveItemPath.empty();
        assertThat(path).isNotNull();
        assertThat(path.asString()).isEqualTo("");
        assertThat(path.getItemPath().size()).isEqualTo(0);

        // Test Append
        path = path
                .append(Q_GIVEN_NAME, false)
                .append(Q_EMAIL, true)
                .append(Q_VALUE, false);
        assertThat(path).isNotNull();
        String str = path.asString();
        assertThat(str).contains("givenName");
        assertThat(str).contains("value");
        assertThat(str).contains("email[*]");

        // Test getItemPath
        ItemPath itemPath = path.getItemPath();
        assertThat(itemPath.size()).isEqualTo(3);
        assertThat(ItemPath.toName(itemPath.first())).isEqualTo(Q_GIVEN_NAME);
        assertThat(ItemPath.toName(itemPath.last())).isEqualTo(Q_VALUE);

        // Test asStringSimple
        ItemPath ip = ItemPath.create(Q_EMAIL, Q_VALUE);
        String s = DescriptiveItemPath.asStringSimple(ip);
        assertThat(s).contains("email");
        assertThat(s).contains("value");
        assertThat(s).doesNotContain("[*]");

        // Test without definition
        ItemPath ip2 = ItemPath.create(Q_EMAIL, Q_GIVEN_NAME);
        DescriptiveItemPath dip = DescriptiveItemPath.of(ip2, null);
        String s2 = dip.asString();
        assertThat(s2).contains("email");
        assertThat(s2).contains("givenName");
        assertThat(s2).doesNotContain("[*]");
    }

    @Test
    public void test050CountingAccountsNoPaging() throws Exception {
        executeCountingTest(
                RESOURCE_DUMMY_FOR_COUNTING_NO_PAGING,
                new ObjectClassSizeEstimationType().value(0).precision(EXACTLY),
                new ObjectClassSizeEstimationType().value(3).precision(EXACTLY),
                new ObjectClassSizeEstimationType().value(5).precision(AT_LEAST));
    }

    @Test
    public void test060CountingAccountsWithPaging() throws Exception {
        executeCountingTest(
                RESOURCE_DUMMY_FOR_COUNTING_WITH_PAGING,
                new ObjectClassSizeEstimationType().value(0).precision(EXACTLY),
                new ObjectClassSizeEstimationType().value(3).precision(EXACTLY),
                new ObjectClassSizeEstimationType().value(33).precision(APPROXIMATELY));
    }

    private void executeCountingTest(
            DummyTestResource resource,
            ObjectClassSizeEstimationType expected0,
            ObjectClassSizeEstimationType expected3,
            ObjectClassSizeEstimationType expected33) throws Exception {
        var task = getTestTask();
        var result = task.getResult();

        when("counting accounts on the resource");
        var count0 = countAccounts(resource, task, result);

        then("the count is correct");
        displayDumpable("count", count0);
        assertThat(count0).isEqualTo(expected0);

        when("adding few accounts");
        createDummyAccounts(resource, 1, 3);

        when("counting accounts on the resource");
        var count3 = countAccounts(resource, task, result);

        then("the count is correct");
        displayDumpable("count", count3);
        assertThat(count3).isEqualTo(expected3);

        when("adding many accounts");
        createDummyAccounts(resource, 10, 30);

        when("counting accounts on the resource");
        var count33 = countAccounts(resource, task, result);

        then("the count is correct");
        displayDumpable("count", count33);
        assertThat(count33).isEqualTo(expected33);
    }

    private void createDummyAccounts(DummyTestResource resource, int from, int count) throws Exception {
        for (int i = from; i < from + count; i++) {
            resource.addAccount("account-%04d".formatted(i));
        }
    }

    private ObjectClassSizeEstimationType countAccounts(DummyTestResource resource, Task task, OperationResult result)
            throws CommonException {
        return smartIntegrationService.estimateObjectClassSize(
                resource.oid, OC_ACCOUNT_QNAME, 5, task, result);
    }

    @Test
    public void test090ServiceClientAsyncPreservesExplicitContext() {
        var task = getTestTask();
        var result = task.getResult();
        var context = ClientCallContext.of(task, result, null);
        var client = new MockServiceClientImpl(new SiSuggestMappingResponseType());

        client.invokeAsync(
                        ServiceClient.Method.SUGGEST_MAPPING,
                        new SiSuggestMappingRequestType(),
                        SiSuggestMappingResponseType.class,
                        context)
                .join();

        assertThat(client.getLastMethod()).isEqualTo(ServiceClient.Method.SUGGEST_MAPPING);
        assertThat(client.getLastCallContext()).isSameAs(context);
    }

    @Test
    public void test091ComputeSchemaMatchPassesOperationContext() throws CommonException {
        skipIfRealService();

        var mockClient = new MockServiceClientImpl(new SiMatchSchemaResponseType());
        TestServiceClientFactory.mockServiceClient(this.clientFactoryMock, mockClient);

        var task = getTestTask();
        var result = task.getResult();
        var resource = RESOURCE_DUMMY_FOR_SUGGEST_MAPPINGS_AND_CORRELATION.getObjectable();

        smartIntegrationService.computeSchemaMatch(
                resource.getOid(),
                ACCOUNT_DEFAULT,
                true,
                task,
                result);

        var context = mockClient.getLastCallContext();
        assertThat(mockClient.getLastMethod()).isEqualTo(ServiceClient.Method.MATCH_SCHEMA);
        assertThat(context.task()).isSameAs(task);
        assertThat(context.result()).isSameAs(result.getLastSubresult());
        assertThat(context.resource()).isNotNull();
        assertThat(context.resource().getOid()).isEqualTo(resource.getOid());
    }

    @Test
    public void test092SuggestArchetypeWithOptionalSchema() throws CommonException {
        skipIfRealService();

        var task = getTestTask();
        var result = task.getResult();
        var archetypeOid = addObject(
                new ArchetypeType()
                        .name("Employee archetype for suggestion")
                        .assignment(new AssignmentType().assignmentRelation(
                                new AssignmentRelationType().holderType(UserType.COMPLEX_TYPE))),
                task, result);
        var configuredArchetypeOid = addObject(
                new ArchetypeType()
                        .name("Generic user archetype for suggestion")
                        .assignment(new AssignmentType().assignmentRelation(
                                new AssignmentRelationType().holderType(UserType.COMPLEX_TYPE))),
                task, result);
        var definition = archetypeSuggestionDefinition();
        definition.getFocus().setArchetypeRef(new ObjectReferenceType().oid(configuredArchetypeOid));

        for (boolean shareSchema : List.of(false, true)) {
            var mockClient = new MockServiceClientImpl(
                    new SiSuggestArchetypeResponseType().candidateId(archetypeOid).reason("Matches employee intent."));
            TestServiceClientFactory.mockServiceClient(clientFactoryMock, mockClient);
            var permissions = new ArrayList<>(List.of(
                    DataAccessPermissionType.OBJECT_TYPE_DETAILS_ACCESS, DataAccessPermissionType.ARCHETYPE_ACCESS));
            if (shareSchema) {
                permissions.add(DataAccessPermissionType.SCHEMA_ACCESS);
            }

            var suggestion = smartIntegrationService.suggestArchetype(
                    RESOURCE_DUMMY_FOR_SUGGEST_OBJECT_TYPES.oid, definition, permissions, task, result);

            assertThat(mockClient.getLastMethod()).isEqualTo(ServiceClient.Method.SUGGEST_ARCHETYPE);
            var request = (SiSuggestArchetypeRequestType) mockClient.getLastRequest();
            assertThat(request.getSchema() != null).as("Schema included with permission").isEqualTo(shareSchema);
            assertThat(request.getObjectType().getIntent()).isEqualTo("employee");
            assertThat(request.getCandidates()).extracting(SiArchetypeCandidateType::getId)
                    .contains(archetypeOid, configuredArchetypeOid);
            assertThat(definition.getFocus().getArchetypeRef().getOid()).isEqualTo(configuredArchetypeOid);
            assertThat(suggestion).isNotNull();
            assertThat(suggestion.getOid()).isEqualTo(archetypeOid);
            assertThat(suggestion.getTargetName().getOrig()).isEqualTo("Employee archetype for suggestion");
        }
        assertSuccess(result);
    }

    @Test
    public void test093SuggestArchetypeRequiresObjectTypeDetailsPermission() {
        skipIfRealService();

        var mockClient = new MockServiceClientImpl();
        TestServiceClientFactory.mockServiceClient(clientFactoryMock, mockClient);
        var task = getTestTask();

        expectThrows(InsufficientPermissionsException.class, () -> smartIntegrationService.suggestArchetype(
                RESOURCE_DUMMY_FOR_SUGGEST_OBJECT_TYPES.oid, archetypeSuggestionDefinition(),
                List.of(DataAccessPermissionType.SCHEMA_ACCESS, DataAccessPermissionType.ARCHETYPE_ACCESS),
                task, task.getResult()));
        assertThat(mockClient.getLastRequest()).isNull();
    }

    private static ResourceObjectTypeDefinitionType archetypeSuggestionDefinition() {
        return new ResourceObjectTypeDefinitionType()
                .kind(ShadowKindType.ACCOUNT)
                .intent("employee")
                .delineation(new ResourceObjectTypeDelineationType().objectClass(OC_ACCOUNT_QNAME))
                .focus(new ResourceObjectFocusSpecificationType().type(UserType.COMPLEX_TYPE));
    }

    /** Calls the remote service directly. */
    @Test
    public void test100SuggestObjectTypes() throws CommonException, IOException {
        if (DefaultServiceClientImpl.hasServiceUrlOverride()) {
            // We'll go with the real service client. Hence, this test will not check the actual response; only in rough contours.
        } else {
            TestServiceClientFactory.mockServiceClient(this.clientFactoryMock, new MockServiceClientImpl(
                    new SiSuggestObjectTypesResponseType()
                            .objectType(new SiSuggestedObjectTypeType()
                                    .kind("account")
                                    .intent("default")),
                    new SiSuggestObjectTypesResponseType()
                            .objectType(new SiSuggestedObjectTypeType()
                                    .kind("account")
                                    .intent("default"))));
        }

        var task = getTestTask();
        var result = task.getResult();

        var shadowObjectClassStatistics = parseStatistics(TEST_100_STATISTICS);

        when("suggesting object types");
        var objectTypes = smartIntegrationService.suggestObjectTypes(
                RESOURCE_DUMMY_FOR_SUGGEST_OBJECT_TYPES.oid, OC_ACCOUNT_QNAME, shadowObjectClassStatistics, null, null, task, result);

        then("there is at least one suggested object type");
        assertSuccess(result);
        assertThat(objectTypes).isNotNull();
        assertThat(objectTypes.getObjectType()).isNotEmpty();

        and("response is marked as generated by AI");
        objectTypes.getObjectType().forEach(
                o -> {
                    assertAiProvidedMarkPresentRequired(o,
                            ResourceObjectTypeDefinitionType.F_KIND,
                            ResourceObjectTypeDefinitionType.F_INTENT);
                    assertAiProvidedMarkPresent(o,
                            ResourceObjectTypeDefinitionType.F_DELINEATION.append(ResourceObjectTypeDelineationType.F_FILTER));
                    assertAiProvidedMarkAbsentRequired(o,
                            ResourceObjectTypeDefinitionType.F_DELINEATION.append(ResourceObjectTypeDelineationType.F_OBJECT_CLASS));
                });
    }

    /** All features: both filters and base context, plus multiple object types. */
    @Test
    public void test110SuggestObjectTypesWithFiltersAndBaseContext() throws CommonException, IOException {
        skipIfRealService();

        var mockClient = new MockServiceClientImpl(
                new SiSuggestObjectTypesResponseType()
                        .objectType(new SiSuggestedObjectTypeType()
                                .kind("account")
                                .intent("employee")
                                .filter("attributes/type = 'employee'")
                                .baseContextObjectClassName("organizationalUnit")
                                .baseContextFilter("attributes/cn = 'evolveum'"))
                        .objectType(new SiSuggestedObjectTypeType()
                                .kind("account")
                                .intent("other")
                                .filter("attributes/type != 'employee'")));
        TestServiceClientFactory.mockServiceClient(this.clientFactoryMock, mockClient);

        var task = getTestTask();
        var result = task.getResult();

        var shadowObjectClassStatistics = parseStatistics(TEST_1XX_STATISTICS);

        when("suggesting object types");
        var objectTypes = smartIntegrationService.suggestObjectTypes(
                RESOURCE_DUMMY_FOR_SUGGEST_OBJECT_TYPES.oid, OC_ACCOUNT_QNAME, shadowObjectClassStatistics, null, null, task, result);

        then("there is at least one suggested object type");
        assertSuccess(result);
        assertThat(objectTypes).isNotNull();
        assertThat(objectTypes.getObjectType()).as("suggested object types").hasSize(2);

        var employeeType = objectTypes.getObjectType().get(0);
        assertThat(employeeType.getKind()).isEqualTo(ShadowKindType.ACCOUNT);
        assertThat(employeeType.getIntent()).isEqualTo("employee");
        var employeeDelineation = employeeType.getDelineation();
        assertThat(employeeDelineation).isNotNull();
        assertThat(employeeDelineation.getObjectClass()).isEqualTo(new QName(NS_RI, "account"));
        assertThat(employeeDelineation.getFilter()).hasSize(1);
        assertThat(employeeDelineation.getFilter().get(0).getText()).isEqualTo("attributes/type = 'employee'");
        assertThat(employeeDelineation.getBaseContext()).isNotNull();
        assertThat(employeeDelineation.getBaseContext().getObjectClass())
                .isEqualTo(new QName(NS_RI, "organizationalUnit"));
        assertThat(employeeDelineation.getBaseContext().getFilter()).isNotNull();
        assertThat(employeeDelineation.getBaseContext().getFilter().getText())
                .isEqualTo("attributes/cn = 'evolveum'");

        var otherType = objectTypes.getObjectType().get(1);
        assertThat(otherType.getKind()).isEqualTo(ShadowKindType.ACCOUNT);
        assertThat(otherType.getIntent()).isEqualTo("other");
        var otherDelineation = otherType.getDelineation();
        assertThat(otherDelineation).isNotNull();
        assertThat(otherDelineation.getObjectClass()).isEqualTo(new QName(NS_RI, "account"));
        assertThat(otherDelineation.getFilter()).hasSize(1);
        assertThat(otherDelineation.getFilter().get(0).getText()).isEqualTo("attributes/type != 'employee'");
        assertThat(otherDelineation.getBaseContext()).isNull();

        var realRequest = normalizeSiSuggestObjectTypesRequest(mockClient.getLastRequest());
        var expectedRequest = normalizeSiSuggestObjectTypesRequest(
                parseFile(TEST_110_EXPECTED_REQUEST, SiSuggestObjectTypesRequestType.class));

        // Comparing ItemPathType is not straightforward, so let's compare the JSON serialization.
        var realRequestJson = PrismContext.get().jsonSerializer().serializeRealValueContent(realRequest);
        var expectedRequestJson = PrismContext.get().jsonSerializer().serializeRealValueContent(expectedRequest);

        assertThat(realRequestJson)
                .as("request (normalized)")
                .isEqualTo(expectedRequestJson);

        and("response is marked as generated by AI");
        objectTypes.getObjectType().forEach(
                o -> {
                    assertAiProvidedMarkPresentRequired(o,
                            ResourceObjectTypeDefinitionType.F_KIND,
                            ResourceObjectTypeDefinitionType.F_INTENT);
                    ResourceObjectTypeDefinitionType.F_DELINEATION.append(ResourceObjectTypeDelineationType.F_FILTER);
                    assertAiProvidedMarkPresent(o,
                            ItemPath.create(
                                    ResourceObjectTypeDefinitionType.F_DELINEATION,
                                    ResourceObjectTypeDelineationType.F_BASE_CONTEXT,
                                    ResourceObjectReferenceType.F_OBJECT_CLASS),
                            ItemPath.create(
                                    ResourceObjectTypeDefinitionType.F_DELINEATION,
                                    ResourceObjectTypeDelineationType.F_BASE_CONTEXT,
                                    ResourceObjectReferenceType.F_FILTER));
                    assertAiProvidedMarkAbsentRequired(o,
                            ResourceObjectTypeDefinitionType.F_DELINEATION.append(ResourceObjectTypeDelineationType.F_OBJECT_CLASS));
                });
    }

    private SiSuggestObjectTypesRequestType normalizeSiSuggestObjectTypesRequest(Object rawData) {
        var data = (SiSuggestObjectTypesRequestType) rawData;
        data.getSchema().getAttribute().sort(Comparator.comparing(a -> a.getName()));
        data.getStatistics().getAttribute().sort(Comparator.comparing(a -> a.getRef().toString()));
        return data;
    }

    /** What if the service returns an error in the filter? */
    @Test
    public void test120SuggestObjectTypesWithErrorInFilter() throws CommonException {
        skipIfRealService();

        var mockClient = new MockServiceClientImpl(
                new SiSuggestObjectTypesResponseType()
                        .objectType(new SiSuggestedObjectTypeType()
                                .kind("account")
                                .intent("employee")
                                .filter("attributes/unknown-attribute = 'employee'")),
                new SiSuggestObjectTypesResponseType()
                        .objectType(new SiSuggestedObjectTypeType()
                                .kind("account")
                                .intent("employee")
                                .filter("attributes/unknown-attribute = 'employee'")));
        TestServiceClientFactory.mockServiceClient(this.clientFactoryMock, mockClient);

        var task = getTestTask();
        var result = task.getResult();

        when("suggesting object types with invalid filter");
        var objectTypes = smartIntegrationService.suggestObjectTypes(
                RESOURCE_DUMMY_FOR_SUGGEST_OBJECT_TYPES.oid, OC_ACCOUNT_QNAME, new ObjectSetStatisticsType(), null, null, task, result);

        then("there is at least one suggestion with non-empty filter");
        assertSuccess(result);
        assertThat(objectTypes).isNotNull();
        assertThat(objectTypes.getObjectType()).isNotEmpty();
        assertThat(objectTypes.getObjectType().get(0).getDelineation().getFilter()).isNotEmpty();

        and("response is marked as generated by AI");
        objectTypes.getObjectType().forEach(
                o -> {
                    assertAiProvidedMarkPresentRequired(o,
                            ResourceObjectTypeDefinitionType.F_KIND,
                            ResourceObjectTypeDefinitionType.F_INTENT);
                    assertAiProvidedMarkPresent(o,
                            ResourceObjectTypeDefinitionType.F_DELINEATION.append(ResourceObjectTypeDelineationType.F_FILTER));
                    assertAiProvidedMarkAbsentRequired(o,
                            ResourceObjectTypeDefinitionType.F_DELINEATION.append(ResourceObjectTypeDelineationType.F_OBJECT_CLASS));
                });
    }

    /** What if the service returns an error in the base context object class? */
    @Test
    public void test130SuggestObjectTypesWithErrorInBaseContextObjectClass() throws CommonException {
        skipIfRealService();

        var mockClient = new MockServiceClientImpl(
                new SiSuggestObjectTypesResponseType()
                        .objectType(new SiSuggestedObjectTypeType()
                                .kind("account")
                                .intent("employee")
                                .baseContextFilter("attributes/cn = 'evolveum'")
                                .baseContextObjectClassName("unknownObjectClass")),
                new SiSuggestObjectTypesResponseType()
                        .objectType(new SiSuggestedObjectTypeType()
                                .kind("account")
                                .intent("employee")
                                .baseContextFilter("attributes/cn = 'evolveum'")
                                .baseContextObjectClassName("unknownObjectClass")));
        TestServiceClientFactory.mockServiceClient(this.clientFactoryMock, mockClient);

        var task = getTestTask();
        var result = task.getResult();

        when("suggesting object types");
        var objectTypes = smartIntegrationService.suggestObjectTypes(
                RESOURCE_DUMMY_FOR_SUGGEST_OBJECT_TYPES.oid, OC_ACCOUNT_QNAME,
                new ObjectSetStatisticsType(), null, null, task, result);

        then("validation error is handled and partial result is returned");
        assertSuccess(result);
        assertThat(objectTypes).isNotNull();
        assertThat(objectTypes.getObjectType()).isNotEmpty();
        var first = objectTypes.getObjectType().get(0);
        assertThat(first.getDelineation()).isNotNull();
        assertThat(first.getDelineation().getFilter()).as("filters after validation error").isEmpty();
        assertThat(first.getDelineation().getBaseContext()).as("base context after validation error").isNull();
    }

    /** All features: both filters and base context, plus multiple object types. */
    @Test
    public void test140ConflictingObjectTypes() throws CommonException, IOException {
        skipIfRealService();

        var mockClient = new MockServiceClientImpl(
                new SiSuggestObjectTypesResponseType()
                        .objectType(new SiSuggestedObjectTypeType()
                                .kind("account")
                                .intent("employee")
                                .filter("attributes/type = 'employee1'")
                                .baseContextObjectClassName("organizationalUnit")
                                .baseContextFilter("attributes/cn = 'evolveum'"))
                        .objectType(new SiSuggestedObjectTypeType()
                                .kind("account")
                                .intent("employee") // the same as above
                                .filter("attributes/type = 'employee2'")
                                .baseContextObjectClassName("organizationalUnit")
                                .baseContextFilter("attributes/cn = 'evolveum'"))
                        .objectType(new SiSuggestedObjectTypeType()
                                .kind("account")
                                .intent("employee") // the same as above, but different base context
                                .filter("attributes/type = 'employee3'")));
        TestServiceClientFactory.mockServiceClient(this.clientFactoryMock, mockClient);

        var task = getTestTask();
        var result = task.getResult();

        var shadowObjectClassStatistics = parseStatistics(TEST_1XX_STATISTICS);

        when("suggesting object types");
        var objectTypes = smartIntegrationService.suggestObjectTypes(
                RESOURCE_DUMMY_FOR_SUGGEST_OBJECT_TYPES.oid, OC_ACCOUNT_QNAME, shadowObjectClassStatistics, null, null, task, result);

        then("suggested types are correct");
        assertSuccess(result);
        displayValueAsXml("suggested object types", objectTypes);
        assertThat(objectTypes.getObjectType()).as("suggested object types").hasSize(1);

        var employeeType = objectTypes.getObjectType().get(0);
        assertThat(employeeType.getKind()).isEqualTo(ShadowKindType.ACCOUNT);
        assertThat(employeeType.getIntent()).isEqualTo("employee");
        var delineation = employeeType.getDelineation();
        assertThat(delineation).isNotNull();
        assertThat(delineation.getObjectClass()).isEqualTo(new QName(NS_RI, "account"));
        assertThat(delineation.getFilter()).hasSize(1);
        assertThat(delineation.getFilter().get(0).getText()).isEqualTo("attributes/type = 'employee1'");
        assertThat(delineation.getBaseContext()).isNotNull();
        assertThat(delineation.getBaseContext().getObjectClass())
                .isEqualTo(new QName(NS_RI, "organizationalUnit"));
        assertThat(delineation.getBaseContext().getFilter()).isNotNull();
        assertThat(delineation.getBaseContext().getFilter().getText())
                .isEqualTo("attributes/cn = 'evolveum'");
    }

    /** Tests the accounts statistics computer. */
    @Test
    public void test200ComputeAccountStatistics() throws CommonException {
        var task = getTestTask();
        var result = task.getResult();

        when("computing statistics for accounts");
        var statistics = computeStatistics(OC_ACCOUNT_QNAME, task, result);

        then("the statistics are OK");
        displayValue("statistics", PrismContext.get().jsonSerializer().serializeRealValueContent(statistics));
        assertThat(statistics).isNotNull();
        assertThat(statistics.getAttribute()).isNotEmpty();
        assertThat(statistics.getSize()).isEqualTo(5);
        Set<String> attributeNames = statistics.getAttribute().stream()
                .map(attr -> attr.getRef().toString())
                .collect(Collectors.toSet());
        // All defined attributes are included, even those with no values
        assertThat(attributeNames).contains(
                s(ICFS_NAME),
                s(ICFS_UID),
                s(Account.AttributeNames.PERSONAL_NUMBER.q()),
                s(Account.AttributeNames.TYPE.q()),
                s(Account.AttributeNames.STATUS.q()),
                s(Account.AttributeNames.FULLNAME.q()),
                s(Account.AttributeNames.EMAIL.q()),
                s(Account.AttributeNames.PHONE.q()),
                s(Account.AttributeNames.CREATED.q()),
                s(Account.AttributeNames.DEPARTMENT.q())
        );

        var personalNumberAttribute = statistics.getAttribute().stream()
                .filter(attr -> attr.getRef().toString().equals(s(Account.AttributeNames.PERSONAL_NUMBER.q())))
                .findFirst().orElseThrow();
        assertThat(personalNumberAttribute.getMissingValueCount()).isEqualTo(0);
        assertThat(personalNumberAttribute.getUniqueValueCount()).isEqualTo(1);
        assertThat(personalNumberAttribute.getValueCount().size()).isEqualTo(1);

        testStatusAttributeStatistics();
        testTypeAttributeStatistics();
    }

    /** Returns the string representation of the attribute name. To be used */
    private String s(QName attrName) {
        return ShadowType.F_ATTRIBUTES.append(attrName).toBean().toString();
    }

    /** Tests status attribute statistics. */
    private void testStatusAttributeStatistics() throws CommonException {
        var task = getTestTask();
        var result = task.getResult();

        var statistics = computeStatistics(OC_ACCOUNT_QNAME, task, result);

        var statusAttribute = statistics.getAttribute().stream()
                .filter(attr -> attr.getRef().toString().equals(s(Account.AttributeNames.STATUS.q())))
                .findFirst().orElseThrow();

        assertThat(statusAttribute.getMissingValueCount()).isEqualTo(0);
        assertThat(statusAttribute.getUniqueValueCount()).isEqualTo(2);
        assertThat(statusAttribute.getValueCount().size()).isEqualTo(2);

        Map<String, Integer> valueCounts = statusAttribute.getValueCount().stream()
                .collect(Collectors.toMap(ShadowAttributeValueCountType::getValue, ShadowAttributeValueCountType::getCount));

        assertThat(valueCounts).containsEntry("active", 2);
        assertThat(valueCounts).containsEntry("inactive", 3);
    }

    /** Tests type attribute statistics. */
    private void testTypeAttributeStatistics() throws CommonException {
        var task = getTestTask();
        var result = task.getResult();

        var statistics = computeStatistics(OC_ACCOUNT_QNAME, task, result);

        var typeAttribute = statistics.getAttribute().stream()
                .filter(attr -> attr.getRef().toString().equals(s(Account.AttributeNames.TYPE.q())))
                .findFirst().orElseThrow();

        assertThat(typeAttribute.getMissingValueCount()).isEqualTo(1);
        assertThat(typeAttribute.getUniqueValueCount()).isEqualTo(3);
        Map<String, Integer> valueCounts = typeAttribute.getValueCount().stream()
                .collect(Collectors.toMap(ShadowAttributeValueCountType::getValue, ShadowAttributeValueCountType::getCount));
        assertThat(valueCounts).containsEntry("employee", 2);
        assertThat(valueCounts).containsEntry("manager", 1);
        assertThat(valueCounts).containsEntry("contractor", 1);
    }

    private static <T, R extends Comparable<? super R>> boolean isSortedDesc(List<T> list, Function<T, R> f) {
        Comparator<T> comp = Comparator.comparing(f);
        for (int i = 0; i < list.size() - 1; ++i) {
            T left = list.get(i);
            T right = list.get(i + 1);
            if (comp.compare(left, right) < 0) {
                return false;
            }
        }
        return true;
    }

    @Test
    public void test220ComputeAffixesStatistics() throws Exception {
        var task = getTestTask();
        var result = task.getResult();

        when("additional accounts are created, exceeding the percentage limit for unique attribute values");
        addDummyAccountsWithAffixes();

        when("computing statistics for accounts");
        var statistics = computeStatistics(OC_ACCOUNT_QNAME, task, result);

        then("the statistics are OK, value stats for particular attributes are eliminated");
        displayValue("statistics", PrismContext.get().jsonSerializer().serializeRealValueContent(statistics));
        assertThat(statistics).isNotNull();
        assertThat(statistics.getAttribute()).isNotEmpty();

        // PersonalNumber should have patterns detected
        var personalNumberAttr = statistics.getAttribute().stream()
                .filter(attribute -> attribute.getRef().toString().equals(s(Account.AttributeNames.PERSONAL_NUMBER.q())))
                .findFirst().orElseThrow();
        assertThat(personalNumberAttr.getValuePatternCount()).isNotEmpty();
        assertThat(personalNumberAttr.getValuePatternCount().size()).isEqualTo(20);
        for (ShadowAttributeValuePatternCountType patternCount : personalNumberAttr.getValuePatternCount()) {
            assertThat(patternCount.getValue()).isNotEmpty();
            assertThat(patternCount.getType()).isNotNull();
            assertThat(patternCount.getCount()).isGreaterThanOrEqualTo(1);
        }
    }

    @Test
    public void test230ComputeDNattributeStatistics() throws Exception {
        var task = getTestTask();
        var result = task.getResult();

        when("additional accounts are created, exceeding the percentage limit for unique attribute values");
        addDummyAccountsWithDN();

        when("computing statistics for accounts");
        var statistics = computeStatistics(OC_ACCOUNT_QNAME, task, result);

        then("the statistics are OK, value stats for particular attributes are eliminated");
        displayValue("statistics", PrismContext.get().jsonSerializer().serializeRealValueContent(statistics));
        assertThat(statistics).isNotNull();
        assertThat(statistics.getAttribute()).isNotEmpty();
        var dnAttribute = statistics.getAttribute().stream()
                .filter(attr -> attr.getRef().toString().equals(s(Account.AttributeNames.DN.q())))
                .findFirst().orElseThrow();
        assertThat(dnAttribute.getValuePatternCount()).isNotEmpty();
        assertThat(dnAttribute.getValuePatternCount().size()).isEqualTo(4);
        for (ShadowAttributeValuePatternCountType entry : dnAttribute.getValuePatternCount()) {
            assertThat(entry.getValue()).isNotEmpty();
            assertThat(entry.getValue()).startsWithIgnoringCase("ou=");
            assertThat(entry.getValue()).doesNotStartWithIgnoringCase("cn=");
            assertThat(entry.getCount()).isGreaterThanOrEqualTo(1);
            assertThat(entry.getType()).isNotNull();
            assertThat(entry.getType()).isEqualTo(ShadowValuePatternType.DN_SUFFIX);
        }
    }

    @SuppressWarnings("SameParameterValue")
    private ObjectSetStatisticsType computeStatistics(QName objectClassName, Task task, OperationResult result)
            throws CommonException {
        var resource = Resource.of(RESOURCE_DUMMY_FOR_SUGGEST_OBJECT_TYPES.get());
        var accountDef = resource
                .getCompleteSchemaRequired()
                .findObjectClassDefinitionRequired(objectClassName);
        var computer = new ObjectClassStatisticsComputer(accountDef);
        var shadows = provisioningService.searchShadows(
                resource.queryFor(objectClassName).build(),
                null,
                task, result);
        for (var shadow : shadows) {
            computer.process(shadow.getBean());
        }
        computer.postProcessStatistics();
        return computer.getStatistics();
    }

    private static ObjectSetStatisticsType parseStatistics(File file) throws IOException, SchemaException {
        return parseFile(file, ObjectSetStatisticsType.class);
    }

    private static <T> T parseFile(File file, Class<T> clazz) throws IOException, SchemaException {
        return PrismContext.get().parserFor(file).parseRealValue(clazz);
    }

    /** Computes statistics for a specific type identification (kind/intent) using ObjectTypeRelatedStatisticsComputer. */
    private ObjectSetStatisticsType computeStatistics(
            DummyTestResource resource,
            ResourceObjectTypeIdentification typeIdentification,
            Task task,
            OperationResult result) throws CommonException {
        var res = Resource.of(resource.get());
        var typeDefinition = res.getCompleteSchemaRequired().getObjectTypeDefinitionRequired(typeIdentification);
        var computer = new ObjectTypeStatisticsComputer(typeDefinition);
        var shadows = provisioningService.searchShadows(
                res.queryFor(typeIdentification).build(),
                null,
                task, result);
        for (var shadow : shadows) {
            computer.process(shadow.getBean());
        }
        computer.postProcessStatistics();
        return computer.getStatistics();
    }

    private void skipIfRealService() {
        skipTestIf(DefaultServiceClientImpl.hasServiceUrlOverride(), "Not applicable with a real service");
    }

    @Test
    public void test300SuggestMappings() throws CommonException, ActivityInterruptedException {
        skipIfRealService();

        var schemaMatchResponse = new SiMatchSchemaResponseType()
                .attributeMatch(new SiAttributeMatchSuggestionType()
                        .applicationAttribute(asStringSimple(ICFS_NAME_PATH))
                        .midPointAttribute(asStringSimple(UserType.F_NAME)))
                .attributeMatch(new SiAttributeMatchSuggestionType()
                        .applicationAttribute(asStringSimple(Account.AttributeNames.FULLNAME.path()))
                        .midPointAttribute(asStringSimple(UserType.F_FULL_NAME)))
                .attributeMatch(new SiAttributeMatchSuggestionType()
                        .applicationAttribute(asStringSimple(Account.AttributeNames.TYPE.path()))
                        .midPointAttribute(asStringSimple(UserType.F_DESCRIPTION)))
                .attributeMatch(new SiAttributeMatchSuggestionType()
                        .applicationAttribute(asStringSimple(Account.AttributeNames.PHONE.path()))
                        .midPointAttribute(asStringSimple(UserType.F_TELEPHONE_NUMBER)));

        var mockClient = new MockServiceClientImpl(request -> {
            if (request instanceof SiMatchSchemaRequestType) {
                return schemaMatchResponse;
            } else if (request instanceof SiSuggestMappingRequestType mappingRequest) {
                String attrName = mappingRequest.getApplicationAttribute().getName();
                if (attrName.contains("type")) {
                    throw new RuntimeException("LLM went crazy here");
                } else if (attrName.contains("phone") || attrName.contains("telephoneNumber")) {
                    return new SiSuggestMappingResponseType().transformationScript("input.replace('-', '')");
                }
            }
            return null;
        });
        TestServiceClientFactory.mockServiceClient(this.clientFactoryMock, mockClient);

        var task = getTestTask();
        var result = task.getResult();

        when("suggesting mappings");
        var match = smartIntegrationService.computeSchemaMatch(
                RESOURCE_DUMMY_FOR_SUGGEST_MAPPINGS_AND_CORRELATION.oid,
                ACCOUNT_DEFAULT,
                true,
                task, result);
        var suggestedMappings = smartIntegrationService.suggestMappings(
                RESOURCE_DUMMY_FOR_SUGGEST_MAPPINGS_AND_CORRELATION.oid,
                ACCOUNT_DEFAULT,
                match, true, true, null, null, null, task, result);

        then("suggestion is correct");
        displayValueAsXml("suggested mappings", suggestedMappings);
        assertThat(suggestedMappings.getExtensionItem()).isEmpty(); // not implemented yet
        var attrMappings = suggestedMappings.getAttributeMappings();
        assertThat(attrMappings).as("attribute mappings").hasSize(3);
        assertSuggestion(attrMappings, ICFS_NAME, UserType.F_NAME);
        assertSuggestion(attrMappings, Account.AttributeNames.FULLNAME.q(), UserType.F_FULL_NAME);
        // Suggestion from type to description is skipped, as there's a simulated LLM error there
        // Later, we'll probably create a partial suggestion, with just the other attributes
        assertSuggestion(attrMappings, Account.AttributeNames.PHONE.q(), UserType.F_TELEPHONE_NUMBER);
        // TODO asserting scripts
    }

    private void assertSuggestion(List<AttributeMappingsSuggestionType> attrMappings, ItemName attrName, ItemName focusItemName) {
        var def = findAttributeMappings(attrMappings, attrName).getDefinition();
        var inboundAsserter = assertThat(def.getInbound()).as("inbounds")
                .hasSize(1)
                .element(0);
        inboundAsserter
                .extracting(a -> a.getTarget().getPath().getItemPath())
                .satisfies(p -> focusItemName.equivalent(p));

        var suggestion = findAttributeMappings(attrMappings, attrName);
        assertThat(SmartMetadataUtil.isMarkedAsAiProvided(suggestion.asPrismContainerValue()))
                .as("Mapping should be marked as AI-provided")
                .isTrue();

//        assertThat(def.getOutbound()).as("outbound")
//                .extracting(a -> a.getSource(), listAsserterFactory(VariableBindingDefinitionType.class))
//                .hasSize(1)
//                .element(0)
//                .extracting(v -> v.getPath().getItemPath())
//                .satisfies(p -> focusItemName.equivalent(p));
    }

    private @NotNull AttributeMappingsSuggestionType findAttributeMappings(
            List<AttributeMappingsSuggestionType> suggestions, ItemPath path) {
        return suggestions.stream()
                .filter(s ->
                        path.equivalent(s.getDefinition().getRef().getItemPath()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("No suggestion found for " + path));
    }

    /**
     * This is to test whether the matching request for an org has appropriate number of attributes, i.e. that unimportant
     * ones are avoided.
     */
    @Test
    public void test310SuggestMappingsForOrg() throws CommonException, ActivityInterruptedException {
        skipIfRealService();

        var mockClient = new MockServiceClientImpl(new SiMatchSchemaResponseType()); // not important for this test
        TestServiceClientFactory.mockServiceClient(this.clientFactoryMock, mockClient);

        var task = getTestTask();
        var result = task.getResult();

        when("suggesting mappings");
        var match = smartIntegrationService.computeSchemaMatch(
                RESOURCE_DUMMY_FOR_SUGGEST_MAPPINGS_AND_CORRELATION.oid,
                ACCOUNT_DEFAULT,
                true,
                task, result);
        smartIntegrationService.suggestMappings(
                RESOURCE_DUMMY_FOR_SUGGEST_MAPPINGS_AND_CORRELATION.oid,
                GENERIC_ORGANIZATIONAL_UNIT,
                match, true, true, null, null, null, task, result);

        then("the number of attributes in the request is appropriate");
        var request = (SiMatchSchemaRequestType) mockClient.getLastRequest();
        displayValueAsXml("match schema request", request);
        var midPointAttributesNumber = request.getMidPointSchema().getAttribute().size();
        displayValue("midpoint attributes number", midPointAttributesNumber);
        assertThat(midPointAttributesNumber)
                .as("number of midPoint attributes in request")
                .isLessThanOrEqualTo(100);
    }

    /**
     * Verifies that mapping-suggestion tasks preserve dynamic extension namespaces
     * in persisted ItemPath values.
     */
    @Test
    public void test320SuggestMappingsTaskPersistsCustomExtensionOutboundSourcePathNamespace() throws Exception {
        skipIfRealService();

        Task task = getTestTask();
        OperationResult result = task.getResult();

        ItemPath sourcePath = EXT_DEPARTMENT_NUMBER_PATH;
        ItemPath shadowAttributePath = Account.AttributeNames.DEPARTMENT.path();

        given("a cached schema match using a custom-extension focus path");
        schemaMatchService.saveSchemaMatch(
                RESOURCE_DUMMY_FOR_SUGGEST_MAPPINGS_AND_CORRELATION.oid,
                ACCOUNT_DEFAULT,
                new SchemaMatchResultType()
                        .timestamp(XmlTypeConverter.createXMLGregorianCalendar(new Date()))
                        .schemaMatchResult(new SchemaMatchOneResultType()
                                .shadowAttributePath(
                                        PrismContext.get().itemPathSerializer()
                                                .serializeStandalone(shadowAttributePath))
                                .focusPropertyPath(
                                        PrismContext.get().itemPathSerializer()
                                                .serializeStandalone(sourcePath))
                                .isSystemProvided(true)),
                task,
                result);

        TestServiceClientFactory.mockServiceClient(clientFactoryMock, new MockServiceClientImpl());

        when("the mapping-suggestion task is executed");
        String taskOid = smartIntegrationService.submitSuggestMappingsOperation(
                RESOURCE_DUMMY_FOR_SUGGEST_MAPPINGS_AND_CORRELATION.oid,
                ACCOUNT_DEFAULT,
                false,
                null,
                List.of(DataAccessPermissionType.SCHEMA_ACCESS),
                false,
                true,
                task,
                result);

        waitForTaskFinish(taskOid);

        then("the persisted task contains a self-contained custom-extension source path");
        String rawTaskJson = getRawSqaleFullObjectJson(taskOid);

        assertThat(rawTaskJson)
                .contains("c:extension/myCustomer:departmentNumber")
                .contains("\"myCustomer\"")
                .contains(NS_MY_CUSTOMER);
    }

    private String getRawSqaleFullObjectJson(String oid) throws Exception {
        try (var connection = dataSource.getConnection();
                var statement = connection.prepareStatement("select fullobject from m_task where oid = ?")) {

            statement.setObject(1, UUID.fromString(oid));

            try (var resultSet = statement.executeQuery()) {
                assertThat(resultSet.next()).isTrue();
                return new String(resultSet.getBytes(1), StandardCharsets.UTF_8);
            }
        }
    }

    @Test
    public void test400SuggestCorrelationRules() throws CommonException {
        skipIfRealService();

        var mockClient = createClient(
                new MockMapping(ItemPath.create(UserType.F_FULL_NAME), Account.AttributeNames.FULLNAME.path()),
                new MockMapping(ItemPath.create(UserType.F_EMAIL_ADDRESS), Account.AttributeNames.EMAIL.path()),
                new MockMapping(ItemPath.create(UserType.F_NAME), ICFS_NAME_PATH)
        );
        TestServiceClientFactory.mockServiceClient(this.clientFactoryMock, mockClient);

        var task = getTestTask();
        var result = task.getResult();

        when("suggesting correlation rules");
        var statistics = computeStatistics(
                RESOURCE_DUMMY_FOR_SUGGEST_MAPPINGS_AND_CORRELATION,
                ACCOUNT_DEFAULT,
                task, result);
        var match = smartIntegrationService.computeSchemaMatch(
                RESOURCE_DUMMY_FOR_SUGGEST_MAPPINGS_AND_CORRELATION.oid,
                ACCOUNT_DEFAULT,
                true,
                task, result);
        var suggestedCorrelations = smartIntegrationService.suggestCorrelation(
                RESOURCE_DUMMY_FOR_SUGGEST_MAPPINGS_AND_CORRELATION.oid,
                ACCOUNT_DEFAULT,
                match, null, null, task, result);

        then("suggestions are correct");
        displayValueAsXml("suggested correlations", suggestedCorrelations);
        var suggestion1 = suggestedCorrelations.getSuggestion().get(0);
        var attrMappings1 = suggestion1.getAttributes();
        assertThat(attrMappings1).as("attribute mappings").hasSize(1);
        assertCorrAttrSuggestion(attrMappings1, ICFS_NAME, UserType.F_NAME);
        var correlation1 = suggestion1.getCorrelation();
        assertThat(correlation1).as("correlation definition").isNotNull();
        CompositeCorrelatorType correlators1 = correlation1.getCorrelators();
        assertThat(correlators1).as("correlators").isNotNull();
        assertThat(correlators1.asPrismContainerValue().getItems()).as("correlators items").hasSize(1);
        assertThat(correlators1.getItems()).as("items correlators definitions").hasSize(1);
        var itemsCorrelator1 = correlators1.getItems().get(0);
        assertThat(itemsCorrelator1.getItem()).as("items correlators items").hasSize(1);
        var correlationItem1 = itemsCorrelator1.getItem().get(0);
        var correlationItemRef1 = correlationItem1.getRef();
        assertThat(correlationItemRef1).as("item correlators item ref").isNotNull();
        assertThat(correlationItemRef1.getItemPath().asSingleName()).as("correlator item").isEqualTo(UserType.F_NAME);

        // Comment while excluding correlators with score 0
        /*
        var suggestion2 = suggestedCorrelations.getSuggestion().get(1);
        var attrMappings2 = suggestion2.getAttributes();
        assertThat(attrMappings2).as("attribute mappings").hasSize(1);
        assertCorrAttrSuggestion(attrMappings2, Account.AttributeNames.EMAIL.q(), UserType.F_EMAIL_ADDRESS);
        var correlation2 = suggestion2.getCorrelation();
        assertThat(correlation2).as("correlation definition").isNotNull();
        CompositeCorrelatorType correlators2 = correlation2.getCorrelators();
        assertThat(correlators2).as("correlators").isNotNull();
        assertThat(correlators2.asPrismContainerValue().getItems()).as("correlators items").hasSize(1);
        assertThat(correlators2.getItems()).as("items correlators definitions").hasSize(1);
        var itemsCorrelator2 = correlators2.getItems().get(0);
        assertThat(itemsCorrelator2.getItem()).as("items correlators items").hasSize(1);
        var correlationItem2 = itemsCorrelator2.getItem().get(0);
        var correlationItemRef2 = correlationItem2.getRef();
        assertThat(correlationItemRef2).as("item correlators item ref").isNotNull();
        assertThat(correlationItemRef2.getItemPath().asSingleName()).as("correlator item").isEqualTo(UserType.F_EMAIL_ADDRESS);
         */

        and("response is marked as generated by AI");
        assertAiProvidedMarkPresentRequired(correlationItem1, CorrelationItemType.F_REF); // selected by AI
        //assertAiProvidedMarkPresentRequired(correlationItem2, CorrelationItemType.F_REF); // selected by AI
    }

    @Test
    public void test500FocusObjectStatisticsWithLinkedAndCorrelatedShadows() throws Exception {
        Task task = getTestTask();
        OperationResult result = task.getResult();

        given("Three accounts exists on the resource");
        createDummyAccounts(RESOURCE_DUMMY_FOR_STATS_CALCULATION, 1, 3);
        var shadow1 = findShadowRequest()
                .withResource(RESOURCE_DUMMY_FOR_STATS_CALCULATION.getObjectable())
                .withNameValue("account-0001")
                .build().findRequired(task, result);

        and("One account is linked with a user");
        executeChanges(
                PrismContext.get().deltaFor(UserType.class)
                        .item(UserType.F_LINK_REF)
                        .add(shadow1.getRef())
                        .asObjectDelta(USER1.oid),
                null, task, result);

        and("One account is only correlated with another user");
        var shadow2 = findShadowRequest()
                .withResource(RESOURCE_DUMMY_FOR_STATS_CALCULATION.getObjectable())
                .withDefaultAccountType()
                .withNameValue("account-0002")
                .build().findRequired(task, result);
        executeChanges(
                PrismContext.get().deltaFor(ShadowType.class)
                        .item(ShadowType.F_CORRELATION, ShadowCorrelationStateType.F_RESULTING_OWNER)
                        .add(USER2.ref())
                        .asObjectDelta(shadow2.getOid()),
                null, task, result);

        when("The task for focus objects statistics calculation is triggered");
        String taskOid = statisticsService.regenerateFocusObjectStatistics(
                UserType.COMPLEX_TYPE,
                RESOURCE_DUMMY_FOR_STATS_CALCULATION.oid,
                ACCOUNT_DEFAULT,
                task,
                result);

        waitForTaskFinish(taskOid);

        then("The statistics calculation task should contain stats about two users");
        var statsObject = statisticsService.getLatestFocusObjectStatistics(
                UserType.COMPLEX_TYPE,
                RESOURCE_DUMMY_FOR_STATS_CALCULATION.oid,
                ACCOUNT_DEFAULT,
                task,
                result);
        assertNotNull("Statistics object should exist", statsObject);

        ObjectSetStatisticsType stats = SmartIntegrationArtifactUtil.getStatisticsRequired(statsObject.asPrismObject());
        assertNotNull("Statistics should not be null", stats);
        assertEquals("Should have 2 processed user (linked and correlated)", 2, stats.getSize());
    }

    private void assertCorrAttrSuggestion(
            List<ResourceAttributeDefinitionType> definitions, ItemName attrName, ItemName focusItemName) {
        var def = findAttributeDefinition(definitions, attrName);
        var inbound = assertThat(def.getInbound()).as("inbounds")
                .hasSize(1)
                .element(0)
                .actual();
        assertThat(inbound.getUse())
                .as("inbound mapping use")
                .isEqualTo(InboundMappingUseType.CORRELATION);
        assertThat(inbound.getTarget().getPath().getItemPath())
                .as("target item path")
                .satisfies(p -> focusItemName.equivalent(p));
        assertThat(def.getOutbound()).as("outbound").isNull();

        assertAiProvidedMarkPresentRequired(def, ResourceAttributeDefinitionType.F_REF); // selected by AI
        assertAiProvidedMarkPresent(inbound, InboundMappingType.F_EXPRESSION); // script code created by AI
        assertAiProvidedMarkPresentRequired(inbound,
                ItemPath.create(InboundMappingType.F_TARGET, VariableBindingDefinitionType.F_PATH)); // selected by AI
        assertAiProvidedMarkAbsentRequired(inbound, InboundMappingType.F_USE); // This is a constant value => no AI mark
    }

    private @NotNull ResourceAttributeDefinitionType findAttributeDefinition(
            List<ResourceAttributeDefinitionType> definitions, ItemPath path) {
        return definitions.stream()
                .filter(s -> path.equivalent(s.getRef().getItemPath()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("No definition found for " + path));
    }

}
