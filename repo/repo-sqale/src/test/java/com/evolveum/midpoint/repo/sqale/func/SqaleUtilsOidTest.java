/*
 * Copyright (C) 2010-2026 Evolveum and contributors
 *
 * Licensed under the EUPL-1.2 or later.
 */
package com.evolveum.midpoint.repo.sqale.func;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;

import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

import com.evolveum.midpoint.repo.sqale.SqaleUtils;

public class SqaleUtilsOidTest {

    @Test
    public void testFullOidIsConverted() {
        UUID uuid = UUID.randomUUID();
        assertThat(SqaleUtils.oidToUuid(uuid.toString())).isEqualTo(uuid);
        assertThat(SqaleUtils.oidToUuid(uuid.toString().toUpperCase())).isEqualTo(uuid);
    }

    @Test
    public void testNullOidIsConvertedToNull() {
        assertThat(SqaleUtils.oidToUuid(null)).isNull();
    }

    @DataProvider
    public Object[][] invalidOids() {
        return new Object[][] {
                { "0-0-0-0-702" },
                { "1-2-3-4-5" },
                { "00000000-0000-0000-0000-702" },
                { "0000000-0000-0000-0000-000000000702" },
                { "00000000-0000-0000-0000-0000000007022" },
                { "" },
                { "1234" },
                { "not-an-oid" },
        };
    }

    @Test(dataProvider = "invalidOids")
    public void testOidWithShorterGroupsIsRejected(String oid) {
        assertThatThrownBy(() -> SqaleUtils.oidToUuid(oid))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(oid);
        assertThatThrownBy(() -> SqaleUtils.oidToUuidMandatory(oid))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(oid);
    }
}
