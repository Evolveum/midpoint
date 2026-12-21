/*
 * Copyright (c) 2010-2026 Evolveum and contributors
 *
 * Licensed under the EUPL-1.2 or later.
 */

package com.evolveum.midpoint.gui;

import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertNotNull;
import static org.testng.Assert.assertTrue;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import com.evolveum.icf.dummy.resource.DummyAccount;
import org.apache.wicket.Component;
import org.apache.wicket.markup.html.form.Form;
import org.apache.wicket.markup.html.form.PasswordTextField;
import org.apache.wicket.util.tester.FormTester;
import org.testng.annotations.AfterMethod;

import com.evolveum.midpoint.gui.impl.page.self.credentials.PageSelfCredentials;
import com.evolveum.midpoint.gui.impl.page.self.credentials.PropagatePasswordPanel;
import com.evolveum.midpoint.audit.api.AuditEventRecord;
import com.evolveum.midpoint.audit.api.AuditEventStage;
import com.evolveum.midpoint.prism.PrismObject;
import com.evolveum.midpoint.prism.path.ItemPath;
import com.evolveum.midpoint.prism.query.ObjectQuery;
import com.evolveum.midpoint.schema.result.OperationResult;
import com.evolveum.midpoint.schema.util.ObjectQueryUtil;
import com.evolveum.midpoint.task.api.Task;
import com.evolveum.midpoint.schema.ObjectDeltaOperation;
import com.evolveum.midpoint.test.DummyAuditService;
import com.evolveum.midpoint.test.DummyResourceContoller;
import com.evolveum.midpoint.web.AbstractInitializedGuiIntegrationTest;
import com.evolveum.midpoint.xml.ns._public.common.common_3.*;
import com.evolveum.prism.xml.ns._public.types_3.ProtectedStringType;

/**
 * Common setup for the tests of the password change on the self-service "Credentials" page. The resource has the
 * password capability and inbound mappings only, so no password is propagated by mappings.
 */
public abstract class AbstractSelfServicePasswordTest extends AbstractInitializedGuiIntegrationTest {

    private static final File RESOURCE_INBOUND_ONLY_FILE = new File("src/test/resources/credentials/resource-dummy-inbound-only.xml");
    private static final String RESOURCE_INBOUND_ONLY_OID = "10000000-0000-0000-0000-000000013621";
    private static final String RESOURCE_INBOUND_ONLY_INSTANCE = "inbound-only";

    private static final String ROLE_ENDUSER_OID = "00000000-0000-0000-0000-000000000008";
    private static final String VALUE_POLICY_DEFAULT_OID = "00000000-0000-0000-0000-000000000003";
    private static final String SECURITY_POLICY_OID = "10000000-0000-0000-0000-000000113621";

    private static final String USER_NAME = "user1";
    protected static final String USER_PASSWORD = "Test5ecr3t";
    protected static final String ACCOUNT_INITIAL_PASSWORD = USER_PASSWORD;
    protected static final String NEW_PASSWORD = "NewPassw0rd1";

    private static final ItemPath PATH_PROPAGATION_USER_CONTROL = ItemPath.create(
            SecurityPolicyType.F_CREDENTIALS, CredentialsPolicyType.F_PASSWORD,
            PasswordCredentialsPolicyType.F_PROPAGATION_USER_CONTROL);

    private static final ItemPath PATH_SHADOW_PASSWORD = ItemPath.create(
            ShadowType.F_CREDENTIALS, CredentialsType.F_PASSWORD, PasswordType.F_VALUE);

    private DummyResourceContoller inboundOnlyCtl;
    private String userOid;

    @Override
    public void initSystem(Task initTask, OperationResult initResult) throws Exception {
        super.initSystem(initTask, initResult);

        inboundOnlyCtl = DummyResourceContoller.create(RESOURCE_INBOUND_ONLY_INSTANCE);
        inboundOnlyCtl.populateWithDefaultSchema();
        PrismObject<ResourceType> resource = importAndGetObjectFromFile(
                ResourceType.class, RESOURCE_INBOUND_ONLY_FILE, RESOURCE_INBOUND_ONLY_OID, initTask, initResult);
        inboundOnlyCtl.setResource(resource);

        SecurityPolicyType policy = new SecurityPolicyType()
                .oid(SECURITY_POLICY_OID)
                .name("Security policy for self-service password change")
                .credentials(new CredentialsPolicyType()
                        .password(new PasswordCredentialsPolicyType()
                                .valuePolicyRef(VALUE_POLICY_DEFAULT_OID, ValuePolicyType.COMPLEX_TYPE)));
        repositoryService.addObject(policy.asPrismObject(), null, initResult);
        modifyObjectReplaceReference(SystemConfigurationType.class, SystemObjectsType.SYSTEM_CONFIGURATION.value(),
                SystemConfigurationType.F_GLOBAL_SECURITY_POLICY_REF, initTask, initResult,
                new ObjectReferenceType().oid(SECURITY_POLICY_OID).type(SecurityPolicyType.COMPLEX_TYPE));

        DummyAccount account = inboundOnlyCtl.addAccount(USER_NAME, "User One");
        account.setPassword(ACCOUNT_INITIAL_PASSWORD);

        ObjectQuery query = ObjectQueryUtil.createResourceAndObjectClassQuery(
                RESOURCE_INBOUND_ONLY_OID, inboundOnlyCtl.getAccountObjectClassQName());
        List<PrismObject<ShadowType>> shadows = modelService.searchObjects(ShadowType.class, query, null, initTask, initResult);
        assertEquals(shadows.size(), 1, "Wrong number of shadows on the resource");

        UserType user = new UserType()
                .name(USER_NAME)
                .fullName("User One")
                .assignment(new AssignmentType().targetRef(ROLE_ENDUSER_OID, RoleType.COMPLEX_TYPE))
                .linkRef(shadows.get(0).getOid(), ShadowType.COMPLEX_TYPE);
        userOid = addObject(user.asPrismObject(), initTask, initResult);

        setUserPassword(USER_PASSWORD, initTask, initResult);
        assertAccountPassword(ACCOUNT_INITIAL_PASSWORD);
    }

    @AfterMethod
    public void restoreState() throws Exception {
        login(USER_ADMINISTRATOR_USERNAME);
        Task task = getTestTask();
        inboundOnlyCtl.getDummyResource().getAccountByUsername(USER_NAME).setPassword(ACCOUNT_INITIAL_PASSWORD);
        setUserPassword(USER_PASSWORD, task, task.getResult());
    }

    protected void setPropagationUserControl(CredentialsPropagationUserControlType propagationUserControl) throws Exception {
        Task task = getTestTask();
        modifyObjectReplaceProperty(SecurityPolicyType.class, SECURITY_POLICY_OID, PATH_PROPAGATION_USER_CONTROL,
                task, task.getResult(),
                propagationUserControl == null ? new Object[0] : new Object[] { propagationUserControl });
    }

    protected void changePasswordAsUser(String newPassword) throws Exception {
        login(USER_NAME);
        DummyAuditService.getInstance().clear();
        changePasswordOnCredentialsPage(newPassword);
        login(USER_ADMINISTRATOR_USERNAME);
    }

    private void changePasswordOnCredentialsPage(String newPassword) {
        tester.startPage(PageSelfCredentials.class);
        tester.assertRenderedPage(PageSelfCredentials.class);

        AtomicReference<PropagatePasswordPanel<?>> panelRef = new AtomicReference<>();
        tester.getLastRenderedPage().visitChildren(PropagatePasswordPanel.class, (component, visit) -> {
            panelRef.set((PropagatePasswordPanel<?>) component);
            visit.stop();
        });
        PropagatePasswordPanel<?> panel = panelRef.get();
        assertNotNull(panel, "The panel for the password change was not found on the page");

        Form<?> form = panel.findParent(Form.class);
        assertNotNull(form, "The form of the password change was not found");
        String formPath = form.getPageRelativePath();

        List<PasswordTextField> newPasswordFields = new ArrayList<>();
        AtomicReference<PasswordTextField> currentPasswordField = new AtomicReference<>();
        panel.visitChildren(PasswordTextField.class, (component, visit) -> {
            if ("currentPassword".equals(component.getId())) {
                currentPasswordField.set((PasswordTextField) component);
            } else {
                newPasswordFields.add((PasswordTextField) component);
            }
        });
        assertTrue(!newPasswordFields.isEmpty(), "The fields for the new password were not found");
        assertNotNull(currentPasswordField.get(), "The field for the current password was not found");

        newPasswordFields.get(0).setDefaultModelObject(newPassword);

        FormTester formTester = tester.newFormTester(formPath, false);
        formTester.setValue(relativePath(currentPasswordField.get(), formPath), USER_PASSWORD);
        for (PasswordTextField field : newPasswordFields) {
            formTester.setValue(relativePath(field, formPath), newPassword);
        }
        Component changeButton = panel.get("changePassword");
        formTester.submit(relativePath(changeButton, formPath));
    }

    private String relativePath(Component component, String formPath) {
        String path = component.getPageRelativePath();
        return path.startsWith(formPath + ":") ? path.substring(formPath.length() + 1) : path;
    }

    private void setUserPassword(String password, Task task, OperationResult result) throws Exception {
        ProtectedStringType value = new ProtectedStringType();
        value.setClearValue(password);
        modifyObjectReplaceProperty(UserType.class, userOid,
                ItemPath.create(UserType.F_CREDENTIALS, CredentialsType.F_PASSWORD, PasswordType.F_VALUE),
                task, result, value);
    }

    protected boolean isMidPointPassword(String password) throws Exception {
        Task task = getTestTask();
        ProtectedStringType value = new ProtectedStringType();
        value.setClearValue(password);
        return modelInteractionService.checkPassword(userOid, value, task, task.getResult());
    }

    protected void assertAccountPassword(String expected) throws Exception {
        DummyAccount account = inboundOnlyCtl.getDummyResource().getAccountByUsername(USER_NAME);
        assertNotNull(account, "No account on the resource");
        assertEquals(account.getPassword(), expected, "Wrong password of the account on the resource");
    }

    protected List<String> findPasswordDeltasOfProjections() {
        List<String> shadowPasswordDeltas = new ArrayList<>();
        for (AuditEventRecord record : DummyAuditService.getInstance().getRecords()) {
            for (ObjectDeltaOperation<? extends ObjectType> deltaOperation : record.getDeltas()) {
                var delta = deltaOperation.getObjectDelta();
                if (delta != null && ShadowType.class.equals(delta.getObjectTypeClass())
                        && delta.findItemDelta(PATH_SHADOW_PASSWORD) != null) {
                    shadowPasswordDeltas.add(record.getEventStage() + ": " + delta);
                }
            }
        }
        return shadowPasswordDeltas;
    }

    protected List<String> findEstimatedOldPasswordsOfProjections() throws Exception {
        List<String> result = new ArrayList<>();
        for (AuditEventRecord record : DummyAuditService.getInstance().getRecords()) {
            if (record.getEventStage() != AuditEventStage.REQUEST) {
                continue;
            }
            for (ObjectDeltaOperation<? extends ObjectType> deltaOperation : record.getDeltas()) {
                var delta = deltaOperation.getObjectDelta();
                if (delta == null || !ShadowType.class.equals(delta.getObjectTypeClass())) {
                    continue;
                }
                var itemDelta = delta.findItemDelta(PATH_SHADOW_PASSWORD);
                if (itemDelta == null || itemDelta.getEstimatedOldValues() == null) {
                    continue;
                }
                for (var oldValue : itemDelta.getEstimatedOldValues()) {
                    ProtectedStringType value = (ProtectedStringType) oldValue.getRealValue();
                    result.add(value.getClearValue() != null ? value.getClearValue() : protector.decryptString(value));
                }
            }
        }
        return result;
    }
}
