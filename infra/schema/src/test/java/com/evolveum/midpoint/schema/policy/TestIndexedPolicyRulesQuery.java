/*
 *
 *  Copyright (C) 2010- 2026 Evolveum and contributors
 *
 *   Licensed under the EUPL-1.2 or later.
 *
 */

package com.evolveum.midpoint.schema.policy;

import com.evolveum.midpoint.prism.Containerable;
import com.evolveum.midpoint.prism.PrismContext;
import com.evolveum.midpoint.prism.PrismObjectDefinition;
import com.evolveum.midpoint.prism.PrismReferenceValue;
import com.evolveum.midpoint.prism.path.ItemPath;
import com.evolveum.midpoint.prism.query.*;
import com.evolveum.midpoint.schema.AbstractSchemaTest;
import com.evolveum.midpoint.util.exception.SchemaException;
import com.evolveum.midpoint.util.logging.Trace;
import com.evolveum.midpoint.util.logging.TraceManager;
import com.evolveum.midpoint.xml.ns._public.common.common_3.IndexedPolicyRulesType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.PolicyRuleLocationType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.RoleType;
import com.evolveum.midpoint.prism.ItemDefinition;

import com.evolveum.midpoint.xml.ns._public.common.common_3.TaskType;

import org.testng.annotations.Test;

import javax.xml.namespace.QName;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

public class TestIndexedPolicyRulesQuery  extends AbstractSchemaTest {

    private static final Trace LOGGER = TraceManager.getTrace(TestIndexedPolicyRulesQuery.class);


    private ObjectFilter parse(String query) throws SchemaException {
        return PrismContext.get().createQueryParser().parseFilter(RoleType.class, query);
    }

    private ObjectFilter parse(Class<? extends Containerable> type, String query) throws SchemaException {
        ObjectFilter filter = PrismContext.get().createQueryParser().parseFilter(type, query);
        LOGGER.info("Query: {}\n{}", query, filter.debugDump());
        return filter;
    }

    private Object singleRealValue(ObjectFilter filter) {
        return ((ValueFilter<?, ?>) filter).getValues().get(0).getRealValue();
    }

    private static final String X_OID = "aaaaaaaa-1111-0000-0000-000000000001";

    @Test
    public void test010WrapperIsInSchema() {
        PrismObjectDefinition<RoleType> roleDef = PrismContext.get().getSchemaRegistry()
                .findObjectDefinitionByCompileTimeClass(RoleType.class);

        assertThat(roleDef.findItemDefinition(ItemPath.create("indexedPolicyRules")).toString()).isNotEmpty();
        assertThat(roleDef.findItemDefinition(ItemPath.create("indexedPolicyRules", "policyRule")).toString()).isNotEmpty();
        assertThat(roleDef.findItemDefinition(ItemPath.create("indexedPolicyRules","policyRule", "constraint")).toString()).isNotEmpty();

            }

    @Test
    public void test100ConstraintLiteralNamespace() throws Exception {
        ObjectFilter filter = parse("indexedPolicyRules/policyRule/constraint = \"exclusion\"");

        assertThat(filter).isInstanceOf(EqualFilter.class);
        EqualFilter<?> eq = (EqualFilter<?>) filter;
        assertThat(eq.getPath().toString()).isEqualTo("indexedPolicyRules/policyRule/constraint");

        Object value = eq.getValues().get(0).getRealValue();
        assertThat(value).isInstanceOf(QName.class);
        QName qName = (QName) value;
        assertThat(qName.getLocalPart()).isEqualTo("exclusion");
        assertThat(qName.getNamespaceURI()).isEmpty();      // unqualified literal stays unqualified
    }

    @Test
    public void test110PolicyRuleExists() throws Exception {
        ObjectFilter filter = parse("indexedPolicyRules/policyRule exists");


        assertThat(filter).isInstanceOf(ExistsFilter.class);
        ExistsFilter exists = (ExistsFilter) filter;
        assertThat(exists.getFullPath().toString()).isEqualTo("indexedPolicyRules/policyRule");
        assertThat(exists.getFilter()).isNull();          // bare "exists", no condition inside
    }

    @Test
    public void test120PolicyRuleMatches() throws Exception {
        ObjectFilter filter = parse("indexedPolicyRules/policyRule matches "
                + "(location = \"inducement\" and constraint = \"exclusion\" and action = \"enforcement\")");

        assertThat(filter).isInstanceOf(ExistsFilter.class);
        ExistsFilter exists = (ExistsFilter) filter;
        assertThat(exists.getFullPath().toString()).isEqualTo("indexedPolicyRules/policyRule");
        assertThat(exists.getFilter()).isInstanceOf(AndFilter.class);
        assertThat(((AndFilter) exists.getFilter()).getConditions().size()).isEqualTo(3);
    }

    @Test
    public void test130ActionEquals() throws Exception {
        ObjectFilter filter = parse("indexedPolicyRules/policyRule/action = \"enforcement\"");

        assertThat(filter).isInstanceOf(EqualFilter.class);
        QName value = (QName) singleRealValue(filter);
        assertThat(value.getLocalPart()).isEqualTo("enforcement");
        assertThat(value.getNamespaceURI()).isEmpty();      // same as constraint, see test100
    }

    @Test
    public void test140RuleWithoutEnforcement() throws Exception {
        ObjectFilter filter = parse(
                "indexedPolicyRules/policyRule matches (not (action = \"enforcement\"))");

        assertThat(filter).isInstanceOf(ExistsFilter.class);
        ObjectFilter inner = ((ExistsFilter) filter).getFilter();
        assertThat(inner).isInstanceOf(NotFilter.class);
        assertThat(((NotFilter) inner).getFilter()).isInstanceOf(EqualFilter.class);
    }

    @Test
    public void test150ExclusionTarget() throws Exception {        // discovery: RefFilter directly, or inside Exists?
        ObjectFilter filter = parse(
                "indexedPolicyRules/policyRule/exclusion/targetRef matches (oid = \"" + X_OID + "\")");

        assertThat(filter).isInstanceOf(RefFilter.class);
        RefFilter ref = (RefFilter) filter;
        assertThat(ref.getPath().toString())
                .isEqualTo("indexedPolicyRules/policyRule/exclusion/targetRef");
        assertThat(ref.getValues()).extracting(v -> v.getOid()).containsExactly(X_OID);
    }

    @Test
    public void test160TaskPolicyRef() throws Exception {
        ObjectFilter filter = parse(TaskType.class,
                "indexedPolicyRules/policyRef matches (oid = \"" + X_OID + "\")");

        assertThat(filter).isInstanceOf(RefFilter.class);
        RefFilter ref = (RefFilter) filter;
        assertThat(ref.getPath().toString()).isEqualTo("indexedPolicyRules/policyRef");
       List<String> list = ref.getValues().stream().map(PrismReferenceValue::getOid).toList();
        assertThat(list).containsExactly(X_OID);

    }
    @Test
    public void test170LocationValue() throws Exception {          // discovery: enum or String?
        ObjectFilter filter = parse("indexedPolicyRules/policyRule/location = \"activity\"");

        assertThat(filter).isInstanceOf(EqualFilter.class);
        assertThat(singleRealValue(filter)).isEqualTo(PolicyRuleLocationType.ACTIVITY);
    }

    @Test
    public void test180TaskActivityRuleWithConstraint() throws Exception {
        ObjectFilter filter = parse(TaskType.class,
                "indexedPolicyRules/policyRule matches (location = \"activity\" and constraint = \"modification\")");

        assertThat(filter).isInstanceOf(ExistsFilter.class);
        ObjectFilter inner = ((ExistsFilter) filter).getFilter();
        assertThat(inner).isInstanceOf(AndFilter.class);
        assertThat(((AndFilter) inner).getConditions().size()).isEqualTo(2);
    }

    @Test
    public void test190UnknownConstraintParses() throws Exception {
        // a QName that is not a constraint name still parses; the repository just finds nothing
        ObjectFilter filter = parse("indexedPolicyRules/policyRule/constraint = \"noSuchConstraint\"");

        assertThat(filter).isInstanceOf(EqualFilter.class);
        assertThat(((QName) singleRealValue(filter)).getLocalPart()).isEqualTo("noSuchConstraint");
    }
}
