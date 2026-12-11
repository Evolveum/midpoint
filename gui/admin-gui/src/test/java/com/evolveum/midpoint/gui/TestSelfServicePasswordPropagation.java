/*
 * Copyright (c) 2010-2026 Evolveum and contributors
 *
 * Licensed under the EUPL-1.2 or later.
 */

package com.evolveum.midpoint.gui;

import static org.testng.Assert.assertTrue;

import java.util.List;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.annotation.DirtiesContext.ClassMode;
import org.springframework.test.context.ActiveProfiles;
import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

import com.evolveum.midpoint.gui.test.TestMidPointSpringApplication;
import com.evolveum.midpoint.xml.ns._public.common.common_3.*;

/**
 * The self-service password change must write the password to an account without a password outbound mapping only
 * when the user asks for it.
 */
@DirtiesContext(classMode = ClassMode.AFTER_CLASS)
@ActiveProfiles("test")
@SpringBootTest(classes = TestMidPointSpringApplication.class)
public class TestSelfServicePasswordPropagation extends AbstractSelfServicePasswordTest {

    @DataProvider
    public Object[][] propagationUserControlsWithoutUserChoice() {
        return new Object[][] {
                { null },
                { CredentialsPropagationUserControlType.MAPPING },
                { CredentialsPropagationUserControlType.ONLY_MAPPING },
        };
    }

    @Test(dataProvider = "propagationUserControlsWithoutUserChoice")
    public void testChangePasswordDoesNotPropagateWithoutMapping(CredentialsPropagationUserControlType propagationUserControl)
            throws Exception {
        setPropagationUserControl(propagationUserControl);

        changePasswordAsUser(NEW_PASSWORD);

        assertTrue(isMidPointPassword(NEW_PASSWORD), "The password in midPoint was not changed");
        List<String> shadowPasswordDeltas = findPasswordDeltasOfProjections();
        assertTrue(shadowPasswordDeltas.isEmpty(),
                "The password of the account was changed without a password outbound mapping: " + shadowPasswordDeltas);
        assertAccountPassword(ACCOUNT_INITIAL_PASSWORD);
    }

    @DataProvider
    public Object[][] propagationUserControlsWithUserChoice() {
        return new Object[][] {
                { CredentialsPropagationUserControlType.USER_CHOICE },
                { CredentialsPropagationUserControlType.IDENTITY_MANAGER_MANDATORY },
        };
    }

    @Test(dataProvider = "propagationUserControlsWithUserChoice")
    public void testChangePasswordPropagatesWhenUserAsksForIt(CredentialsPropagationUserControlType propagationUserControl)
            throws Exception {
        setPropagationUserControl(propagationUserControl);

        changePasswordAsUser(NEW_PASSWORD);

        assertTrue(isMidPointPassword(NEW_PASSWORD), "The password in midPoint was not changed");
        assertTrue(!findPasswordDeltasOfProjections().isEmpty(),
                "The password of the account was not changed, although the user asked for the propagation");
    }
}
