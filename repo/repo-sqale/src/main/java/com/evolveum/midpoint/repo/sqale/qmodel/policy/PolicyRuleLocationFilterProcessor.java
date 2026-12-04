/*
 * Copyright (C) 2010-2026 Evolveum and contributors
 *
 * Licensed under the EUPL-1.2 or later.
 */

package com.evolveum.midpoint.repo.sqale.qmodel.policy;

import java.util.List;

import com.querydsl.core.BooleanBuilder;
import com.querydsl.core.types.Predicate;

import com.evolveum.midpoint.prism.PrismPropertyValue;
import com.evolveum.midpoint.prism.query.EqualFilter;
import com.evolveum.midpoint.prism.query.PropertyValueFilter;
import com.evolveum.midpoint.repo.sqale.qmodel.common.MContainerType;
import com.evolveum.midpoint.repo.sqale.qmodel.object.MObjectType;
import com.evolveum.midpoint.repo.sqlbase.QueryException;
import com.evolveum.midpoint.repo.sqlbase.SqlQueryContext;
import com.evolveum.midpoint.repo.sqlbase.filtering.item.ItemValueFilterProcessor;
import com.evolveum.midpoint.xml.ns._public.common.common_3.PolicyRuleLocationType;

/**
 * Filter on the location of an indexed policy rule. The location is not stored;
 * it follows from the container type and the owner type of the rule row.
 */
public class PolicyRuleLocationFilterProcessor
        extends ItemValueFilterProcessor<PropertyValueFilter<PolicyRuleLocationType>> {

    private final QPolicyRule<?> rule;

    public PolicyRuleLocationFilterProcessor(SqlQueryContext<?, ? extends QPolicyRule<?>, ?> context) {
        super(context);
        this.rule = context.path();
    }

    @Override
    public Predicate process(PropertyValueFilter<PolicyRuleLocationType> filter) throws QueryException {
        if (!(filter instanceof EqualFilter) || filter.getMatchingRule() != null) {
            throw new QueryException("Policy rule location supports only equals without matching rule: " + filter);
        }
        List<? extends PrismPropertyValue<PolicyRuleLocationType>> values = filter.getValues();
        if (values == null || values.isEmpty()) {
            throw new QueryException("Policy rule location filter needs a value: " + filter);
        }
        BooleanBuilder result = new BooleanBuilder();
        for (PrismPropertyValue<PolicyRuleLocationType> value : values) {
            result.or(predicateFor(value.getRealValue()));
        }
        return result;
    }

    private Predicate predicateFor(PolicyRuleLocationType location) {
        return switch (location) {
            case ASSIGNMENT -> rule.containerType.eq(MContainerType.ASSIGNMENT);
            case INDUCEMENT -> rule.containerType.eq(MContainerType.INDUCEMENT);
            case MARK -> rule.containerType.eq(MContainerType.POLICY_RULE)
                    .and(rule.ownerType.eq(MObjectType.MARK));
            case ACTIVITY -> rule.containerType.eq(MContainerType.POLICY_RULE)
                    .and(rule.ownerType.eq(MObjectType.TASK));
        };
    }
}
