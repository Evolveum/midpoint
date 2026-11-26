/*
 * Copyright (C) 2010-2023 Evolveum and contributors
 *
 * Licensed under the EUPL-1.2 or later.
 */

package com.evolveum.midpoint.provisioning.api;

import com.evolveum.midpoint.schema.expression.ExpressionProfile;
import com.evolveum.midpoint.task.api.ExpressionEnvironmentSupplier;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ObjectReferenceType;

/** Client-provided context of a provisioning operation. */
public class ProvisioningOperationContext {

    public static ProvisioningOperationContext empty() {
        return new ProvisioningOperationContext();
    }

    /**
     * Request identifier used through multiple audit records for complex operations. E.g. from DISCOVER_OBJECT,
     * through REQUEST, EXECUTION RESOURCE stage.
     */
    private String requestIdentifier;

    private ExpressionEnvironmentSupplier expressionEnvironmentSupplier;

    /**
     * This reference can be used if shadow is not available when trying to record audit event.
     * Reference is used mainly when modification of shadow object also invokes modification of different object on target system.
     * E.g. modification of user group membership (when real modification doesn't happen on user shadow but on group on target system).
     */
    private ObjectReferenceType shadowRef;

    /** Expected repository version for modifications of objects managed by provisioning. */
    private String modificationExpectedVersion;

    public ObjectReferenceType shadowRef() {
        return shadowRef;
    }

    public ProvisioningOperationContext shadowRef(ObjectReferenceType shadowRef) {
        this.shadowRef = shadowRef;
        return this;
    }

    public String requestIdentifier() {
        return requestIdentifier;
    }

    public ProvisioningOperationContext requestIdentifier(String requestIdentifier) {
        this.requestIdentifier = requestIdentifier;
        return this;
    }

    public ExpressionEnvironmentSupplier expressionEnvironmentSupplier() {
        return expressionEnvironmentSupplier;
    }

    public ProvisioningOperationContext expressionEnvironmentSupplier(ExpressionEnvironmentSupplier expressionEnvironment) {
        this.expressionEnvironmentSupplier = expressionEnvironment;
        return this;
    }

    public String modificationExpectedVersion() {
        return modificationExpectedVersion;
    }

    public ProvisioningOperationContext modificationExpectedVersion(String modificationExpectedVersion) {
        this.modificationExpectedVersion = modificationExpectedVersion;
        return this;
    }

    @Override
    public String toString() {
        return "ProvisioningOperationContext{" +
                "requestIdentifier='" + requestIdentifier + '\'' +
                ", shadowRef=" + shadowRef +
                '}';
    }
}
