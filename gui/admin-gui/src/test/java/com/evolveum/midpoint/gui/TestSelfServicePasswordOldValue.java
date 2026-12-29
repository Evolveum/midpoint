/*
 * Copyright (c) 2010-2026 Evolveum and contributors
 *
 * Licensed under the EUPL-1.2 or later.
 */

package com.evolveum.midpoint.gui;

import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertTrue;

import java.util.List;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.annotation.DirtiesContext.ClassMode;
import org.springframework.test.context.ActiveProfiles;
import org.testng.annotations.Test;

import com.evolveum.midpoint.gui.test.TestMidPointSpringApplication;
import com.evolveum.midpoint.xml.ns._public.common.common_3.*;

/**
 * The password delta of an account carries the old password of the user as the estimated old value. Connectors with
 * the run-as option use it to verify who changes the password.
 */
@DirtiesContext(classMode = ClassMode.AFTER_CLASS)
@ActiveProfiles("test")
@SpringBootTest(classes = TestMidPointSpringApplication.class)
public class TestSelfServicePasswordOldValue extends AbstractSelfServicePasswordTest {

    @Test
    public void testPasswordDeltaOfProjectionCarriesOldPasswordAsEstimatedOldValue() throws Exception {
        setPropagationUserControl(CredentialsPropagationUserControlType.USER_CHOICE);

        changePasswordAsUser(NEW_PASSWORD);

        List<String> estimatedOldPasswords = findEstimatedOldPasswordsOfProjections();
        assertTrue(!estimatedOldPasswords.isEmpty(), "No estimated old value in the password delta of the account");
        assertEquals(estimatedOldPasswords, List.of(USER_PASSWORD),
                "The estimated old password in the password delta of the account is not the old password of the user");
    }
}
