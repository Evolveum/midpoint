/*
 *
 *  Copyright (C) 2010- 2026 Evolveum and contributors
 *
 *   Licensed under the EUPL-1.2 or later.
 *
 */

package com.evolveum.midpoint.model.intest.password;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.util.List;

import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.annotation.DirtiesContext.ClassMode;
import org.springframework.test.context.ContextConfiguration;
import org.testng.annotations.Listeners;
import org.testng.annotations.Test;

import com.evolveum.midpoint.model.api.validator.StringLimitationResult;
import com.evolveum.midpoint.model.intest.AbstractInitializedModelIntegrationTest;
import com.evolveum.midpoint.prism.PrismObject;
import com.evolveum.midpoint.prism.polystring.PolyString;
import com.evolveum.midpoint.schema.result.OperationResult;
import com.evolveum.midpoint.task.api.Task;
import com.evolveum.midpoint.util.exception.PolicyViolationException;
import com.evolveum.midpoint.xml.ns._public.common.common_3.CredentialsType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.PasswordType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.UserType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ValuePolicyType;
import com.evolveum.prism.xml.ns._public.types_3.ProtectedStringType;

/**
 * Prohibited identity values (user name, names, e-mail address) in user passwords, through the model operations
 * and through the validation used by GUI and REST. See MID-12253.
 *
 * The comparison options themselves are tested in `TestPasswordPolicy` (model-impl) and in the unit tests
 * of the matchers; here it is checked that the policy is applied end to end.
 */
@ContextConfiguration(locations = { "classpath:ctx-model-intest-test-main.xml" })
@DirtiesContext(classMode = ClassMode.AFTER_CLASS)
@Listeners({ com.evolveum.midpoint.tools.testng.AlphabeticalMethodInterceptor.class })
public class TestPasswordProhibitedIdentity extends AbstractInitializedModelIntegrationTest {

    private static final File TEST_DIR = new File("src/test/resources/password");

    private static final File PASSWORD_POLICY_PROHIBITED_IDENTITY_FILE =
            new File(TEST_DIR, "password-policy-prohibited-identity.xml");
    private static final String PASSWORD_POLICY_PROHIBITED_IDENTITY_OID = "7a3c5e0e-6b3f-4d1a-9c55-12253a000001";

    private static final File SECURITY_POLICY_PROHIBITED_IDENTITY_FILE =
            new File(TEST_DIR, "security-policy-prohibited-identity.xml");
    private static final String SECURITY_POLICY_PROHIBITED_IDENTITY_OID = "7a3c5e0e-6b3f-4d1a-9c55-12253a000002";

    private static final String USER_JNOVAK_NAME = "jnovak";
    private static final String USER_MKRAL_NAME = "mkral";

    private static final String PASSWORD_ALLOWED_1 = "Qw7Zkmx9Lp";
    private static final String PASSWORD_ALLOWED_2 = "Rt5Hvbq3Ws";
    private static final String PASSWORD_WITH_FAMILY_NAME = "xNovak2024!";
    private static final String PASSWORD_WITH_FAMILY_NAME_KRAL = "Kral2024!x";

    private static final String FAMILY_NAME_LABEL = "family name";

    private String userJnovakOid;

    @Override
    public void initSystem(Task initTask, OperationResult initResult) throws Exception {
        super.initSystem(initTask, initResult);

        importObjectFromFile(PASSWORD_POLICY_PROHIBITED_IDENTITY_FILE, initResult);
        importObjectFromFile(SECURITY_POLICY_PROHIBITED_IDENTITY_FILE, initResult);
        setGlobalSecurityPolicy(SECURITY_POLICY_PROHIBITED_IDENTITY_OID, initResult);
    }

    /** A user with an allowed password can be created. */
    @Test
    public void test100AddUserWithAllowedPassword() throws Exception {
        Task task = getTestTask();
        OperationResult result = task.getResult();

        given("user Ján Novák with an allowed password");
        PrismObject<UserType> user = createUserWithPassword(
                USER_JNOVAK_NAME, "Ján", "Novák", "jan.novak@example.com", PASSWORD_ALLOWED_1);

        when();
        userJnovakOid = addObject(user, task, result);

        then();
        assertSuccess(result);
        assertPassword(getUser(userJnovakOid), PASSWORD_ALLOWED_1);
    }

    /** Changing the password to one that contains the family name fails, the stored password stays. */
    @Test
    public void test110ChangePasswordProhibited() throws Exception {
        Task task = getTestTask();
        OperationResult result = task.getResult();

        when();
        try {
            modifyUserChangePassword(userJnovakOid, PASSWORD_WITH_FAMILY_NAME, task, result);
            assertNotReached();
        } catch (PolicyViolationException e) {
            displayExpectedException(e);
        }

        then();
        assertFailure(result);
        assertPassword(getUser(userJnovakOid), PASSWORD_ALLOWED_1);
    }

    /** Changing the password to an allowed one passes. */
    @Test
    public void test120ChangePasswordAllowed() throws Exception {
        Task task = getTestTask();
        OperationResult result = task.getResult();

        when();
        modifyUserChangePassword(userJnovakOid, PASSWORD_ALLOWED_2, task, result);

        then();
        assertSuccess(result);
        assertPassword(getUser(userJnovakOid), PASSWORD_ALLOWED_2);
    }

    /**
     * The validation used by GUI and REST gets the object, so the prohibited values are checked,
     * and it reports the violated attribute by its display label.
     */
    @Test
    public void test130ValidateValueThroughModelInteraction() throws Exception {
        Task task = getTestTask();
        OperationResult result = task.getResult();

        given();
        PrismObject<UserType> user = getUser(userJnovakOid);
        ValuePolicyType policy = repositoryService
                .getObject(ValuePolicyType.class, PASSWORD_POLICY_PROHIBITED_IDENTITY_OID, null, result)
                .asObjectable();

        when();
        List<StringLimitationResult> results = modelInteractionService.validateValue(
                protectedString(PASSWORD_WITH_FAMILY_NAME), policy, user, task, result);

        then();
        displayValue("Validation results", results);
        StringLimitationResult familyName = results.stream()
                .filter(r -> r.getName() != null && FAMILY_NAME_LABEL.equals(r.getName().getOrig()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("No result for the family name in " + results));
        assertThat(familyName.isSuccess()).as("family name result success").isFalse();
        assertThat(familyName.getMessages()).as("family name messages").hasSize(1);
    }

    /**
     * The password is checked only when it changes. Changing an attribute later does not re-check
     * the stored password, even if the password now contains the attribute value.
     */
    @Test
    public void test140ChangeFamilyNameDoesNotRecheckPassword() throws Exception {
        Task task = getTestTask();
        OperationResult result = task.getResult();

        when("family name is changed to a part of the current password");
        modifyUserReplace(userJnovakOid, UserType.F_FAMILY_NAME, task, result, PolyString.fromOrig("Hvbq"));

        then();
        assertSuccess(result);
        assertPassword(getUser(userJnovakOid), PASSWORD_ALLOWED_2);
    }

    /** A user cannot be created with a password containing the family name given in the same operation. */
    @Test
    public void test150AddUserWithProhibitedPassword() throws Exception {
        Task task = getTestTask();
        OperationResult result = task.getResult();

        given("user Martin Král with a password containing his family name");
        PrismObject<UserType> user = createUserWithPassword(
                USER_MKRAL_NAME, "Martin", "Král", null, PASSWORD_WITH_FAMILY_NAME_KRAL);

        when();
        try {
            addObject(user, task, result);
            assertNotReached();
        } catch (PolicyViolationException e) {
            displayExpectedException(e);
        }

        then();
        assertFailure(result);
        assertNoUserByUsername(USER_MKRAL_NAME);
    }

    private PrismObject<UserType> createUserWithPassword(
            String name, String givenName, String familyName, String emailAddress, String password) throws Exception {
        PrismObject<UserType> user = createUser(name, givenName, familyName, true);
        UserType userBean = user.asObjectable();
        userBean.setEmailAddress(emailAddress);
        userBean.setCredentials(
                new CredentialsType()
                        .password(new PasswordType()
                                .value(protectedString(password))));
        return user;
    }

    private static ProtectedStringType protectedString(String clearValue) {
        ProtectedStringType protectedString = new ProtectedStringType();
        protectedString.setClearValue(clearValue);
        return protectedString;
    }
}
