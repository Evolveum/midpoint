/*
 * Copyright (c) 2016 Evolveum and contributors
 *
 * Licensed under the EUPL-1.2 or later.
 */

package com.evolveum.midpoint.model.intest;

import java.io.File;

import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.annotation.DirtiesContext.ClassMode;
import org.springframework.test.context.ContextConfiguration;

import com.evolveum.midpoint.xml.ns._public.common.common_3.ActivationStatusType;

/**
 * Uses dummy resource with Groovy expressions.
 *
 * @author semancik
 */
@ContextConfiguration(locations = {"classpath:ctx-model-intest-test-main.xml"})
@DirtiesContext(classMode = ClassMode.AFTER_CLASS)
public class TestModelServiceContractGroovy extends TestModelServiceContract {

    @Override
    protected File getResourceDummyFile() {
        return RESOURCE_DUMMY_GROOVY_FILE;
    }

    /** The Groovy script of this dummy resource renders the Java enum constant (e.g. `ENABLED`). */
    @Override
    protected String getScriptAdministrativeStatus(ActivationStatusType status) {
        return status.toString();
    }

}
