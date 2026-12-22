/*
 *
 *  Copyright (C) 2010- 2026 Evolveum and contributors
 *
 *   Licensed under the EUPL-1.2 or later.
 *
 */

package com.evolveum.midpoint.model.common.stringpolicy;

import static org.testng.AssertJUnit.assertFalse;
import static org.testng.AssertJUnit.assertTrue;

import java.util.List;
import java.util.function.UnaryOperator;

import org.testng.annotations.BeforeClass;
import org.testng.annotations.Test;

import com.evolveum.midpoint.prism.polystring.PolyString;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ProhibitedValueItemType;


public class TestLegacyProhibitedValueMatcher {

    private final FakeProtector fake = new FakeProtector();

    private ProhibitedValueMatcher matcher;

    @BeforeClass
    public void createMatcher() throws Exception {
        matcher = new ProhibitedValueMatcherFactory(fake.protector, UnaryOperator.identity())
                .create(new ProhibitedValueItemType(), null);
    }

    @Test
    public void testItemWithoutMatchingIsLegacy() {
        assertTrue(matcher instanceof LegacyProhibitedValueMatcher);
    }

    @Test
    public void testStringIsComparedExactly() {
        assertTrue(matcher.matches("jnovak", List.of("jnovak")));
        assertFalse("case-sensitive", matcher.matches("JNovak", List.of("jnovak")));
        assertFalse("no substring", matcher.matches("jnovak1", List.of("jnovak")));
    }

    @Test
    public void testPolyStringIsComparedByOrigOnly() {
        List<Object> values = List.of(new PolyString("Ján Novák", "jan novak"));

        assertTrue(matcher.matches("Ján Novák", values));
        assertFalse("norm is ignored", matcher.matches("jan novak", values));
    }

    @Test
    public void testAnyOfMultipleValues() {
        assertTrue(matcher.matches("b", List.of("a", "b")));
        assertFalse(matcher.matches("c", List.of("a", "b")));
    }

    @Test
    public void testEncryptedValue() {
        assertTrue(matcher.matches("secret", List.of(fake.encrypted("secret"))));
        assertFalse(matcher.matches("secret1", List.of(fake.encrypted("secret"))));
    }

    @Test
    public void testHashedValue() {
        assertTrue(matcher.matches("secret", List.of(fake.hashed("secret"))));
        assertFalse(matcher.matches("Secret", List.of(fake.hashed("secret"))));
    }

    @Test
    public void testOtherTypesAreComparedByToString() {
        assertTrue(matcher.matches("42", List.of(42)));
    }
}
