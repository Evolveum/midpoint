/*
 *
 *  Copyright (C) 2010- 2026 Evolveum and contributors
 *
 *   Licensed under the EUPL-1.2 or later.
 *
 */

package com.evolveum.midpoint.repo.sqale.qmodel.policy;

import com.evolveum.midpoint.prism.path.ItemPath;
import com.evolveum.midpoint.repo.sqale.mapping.NestedMappingResolver;
import com.evolveum.midpoint.repo.sqale.mapping.SqaleNestedMapping;
import com.evolveum.midpoint.repo.sqale.update.NestedContainerUpdateContext;
import com.evolveum.midpoint.repo.sqale.update.SqaleUpdateContext;
import com.evolveum.midpoint.repo.sqlbase.RepositoryException;
import com.evolveum.midpoint.repo.sqlbase.querydsl.FlexibleRelationalPathBase;
import com.evolveum.midpoint.util.exception.SystemException;
import com.evolveum.midpoint.xml.ns._public.common.common_3.IndexedPolicyRulesType;

/**
 * Resolves the indexed policy rules wrapper: like a nested mapping for queries,
 * but any modification under it is rejected, because the index is maintained by the repository.
 */
public class IndexedPolicyRulesResolver<Q extends FlexibleRelationalPathBase<R>, R>
        extends NestedMappingResolver<IndexedPolicyRulesType, Q, R> {

    static final String READ_ONLY_MESSAGE =
            "Indexed policy rules are maintained by the repository and cannot be modified";

    public IndexedPolicyRulesResolver(SqaleNestedMapping<IndexedPolicyRulesType, Q, R> mapping) {
        super(mapping);
    }

    @Override
    public NestedContainerUpdateContext<IndexedPolicyRulesType, Q, R> resolve(
            SqaleUpdateContext<?, Q, R> context, ItemPath itemPath) {
        throw new SystemException(new RepositoryException(READ_ONLY_MESSAGE));
    }
}
