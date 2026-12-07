/*
 *
 *  Copyright (C) 2010- 2026 Evolveum and contributors
 *
 *   Licensed under the EUPL-1.2 or later.
 *
 */

package com.evolveum.midpoint.repo.sqale.qmodel.policy;

import com.evolveum.midpoint.prism.delta.ItemDelta;
import com.evolveum.midpoint.repo.sqale.delta.ItemDeltaValueProcessor;
import com.evolveum.midpoint.repo.sqale.update.SqaleUpdateContext;
import com.evolveum.midpoint.repo.sqlbase.RepositoryException;

/** Rejects any modification of the whole indexed policy rules wrapper. */
public class IndexedPolicyRulesDeltaProcessor extends ItemDeltaValueProcessor<Object> {

    public IndexedPolicyRulesDeltaProcessor(SqaleUpdateContext<?, ?, ?> context) {
        super(context);
    }

    @Override
    public void process(ItemDelta<?, ?> modification) throws RepositoryException {
        throw new RepositoryException(IndexedPolicyRulesResolver.READ_ONLY_MESSAGE);
    }

    @Override
    public void delete() {
        // not used, process() is overridden
    }
}
