/*
 *
 *  Copyright (C) 2010- 2026 Evolveum and contributors
 *
 *   Licensed under the EUPL-1.2 or later.
 *
 */

package com.evolveum.midpoint.model.common.stringpolicy;

import static org.testng.AssertJUnit.*;

import java.util.List;
import java.util.function.Consumer;

import org.testng.annotations.Test;

import com.evolveum.midpoint.prism.impl.polystring.AlphanumericPolyStringNormalizer;
import com.evolveum.midpoint.prism.polystring.PolyString;
import com.evolveum.midpoint.schema.constants.SchemaConstants;
import com.evolveum.midpoint.util.exception.ConfigurationException;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ProhibitedValueItemType;
import com.evolveum.midpoint.xml.ns._public.common.common_3.ProhibitedValueMatchingType;
import com.evolveum.prism.xml.ns._public.types_3.ItemPathType;

/** Tests the matching options of prohibited values (substring, normalization, tokenize, reversed, leetspeak, minLength). */
public class TestConfiguredProhibitedValueMatcher {

    private final FakeProtector fake = new FakeProtector();

    private final ProhibitedValueMatcherFactory factory = new ProhibitedValueMatcherFactory(
            fake.protector, AlphanumericPolyStringNormalizer.instance()::normalize);

    private ProhibitedValueMatcher matcher(Consumer<ProhibitedValueMatchingType> options) throws ConfigurationException {
        ProhibitedValueMatchingType matching = new ProhibitedValueMatchingType();
        options.accept(matching);
        return factory.create(new ProhibitedValueItemType().matching(matching), null);
    }

    private static PolyString poly(String orig) {
        return new PolyString(orig, AlphanumericPolyStringNormalizer.instance().normalize(orig));
    }

    @Test
    public void testDefaultsAreEqualsWithNormalization() throws Exception {
        var matcher = matcher(o -> { });
        var values = List.of(poly("Ján Novák"));

        assertTrue(matcher instanceof ConfiguredProhibitedValueMatcher);
        assertTrue(matcher.matches("JAN NOVAK", values));
        assertFalse("no substring by default", matcher.matches("Ján Novák1", values));
    }

    @Test
    public void testWithoutNormalizationCaseMatters() throws Exception {
        var matcher = matcher(o -> o.normalization(false));

        assertTrue(matcher.matches("jnovak", List.of("jnovak")));
        assertFalse(matcher.matches("JNovak", List.of("jnovak")));
    }

    @Test
    public void testPolyStringNormIsComparedToo() throws Exception {
        var matcher = matcher(o -> o.normalization(false));
        var values = List.of(new PolyString("Ján Novák", "jan novak"));

        assertTrue("orig", matcher.matches("Ján Novák", values));
        assertTrue("norm, unlike the legacy matcher", matcher.matches("jan novak", values));
    }

    @Test
    public void testSubstring() throws Exception {
        var matcher = matcher(o -> o.substring(true));
        var values = List.of(poly("Novák"));

        assertTrue(matcher.matches("xxNOVAK2026", values));
        assertFalse(matcher.matches("Nova2026", values));
    }

    @Test
    public void testSubstringIgnoresWhitespace() throws Exception {
        var matcher = matcher(o -> o.substring(true));

        assertTrue(matcher.matches("Jan Novak1", List.of(poly("Ján Novák"))));
        assertTrue(matcher.matches("jannovak1", List.of(poly("Ján Novák"))));
    }

    @Test
    public void testSubstringIgnoresShortValues() throws Exception {
        assertFalse("Li is shorter than 3", matcher(o -> o.substring(true)).matches("Lizard77", List.of("Li")));
        assertTrue(matcher(o -> o.substring(true).minLength(2)).matches("Lizard77", List.of("Li")));
        assertTrue("minLength is not used for equality",
                matcher(o -> o.substring(false)).matches("li", List.of("Li")));
    }

    @Test
    public void testTokenize() throws Exception {
        var values = List.of(poly("Ján Novák"));

        assertFalse(matcher(o -> o.substring(true)).matches("novak77", values));
        assertTrue(matcher(o -> o.substring(true).tokenize(true)).matches("novak77", values));
        assertTrue(matcher(o -> o.substring(true).tokenize(true)).matches("77JanNovak", values));
    }

    @Test
    public void testTokenizeComesBeforeNormalization() throws Exception {
        // The default normalizer removes "." and "@"; without splitting first there would be a single token.
        var matcher = matcher(o -> o.substring(true).tokenize(true));

        assertTrue(matcher.matches("Example2026", List.of("jan.novak@example.com")));
    }

    @Test
    public void testLeetspeakComesBeforeNormalization() throws Exception {
        // The default normalizer removes "@"; leetspeak must be undone first.
        var values = List.of(poly("Novák"));

        assertTrue(matcher(o -> o.substring(true).leetspeak(true)).matches("N0v@k99", values));
        assertFalse(matcher(o -> o.substring(true)).matches("N0v@k99", values));
    }

    @Test
    public void testLeetspeakOneIsIOrL() throws Exception {
        var matcher = matcher(o -> o.substring(true).leetspeak(true));

        assertTrue(matcher.matches("1lona2026", List.of("Ilona")));
        assertTrue(matcher.matches("1ucia2026", List.of("Lucia")));
    }

    @Test
    public void testReversed() throws Exception {
        var values = List.of(poly("Novák"));

        assertTrue(matcher(o -> o.substring(true).reversed(true)).matches("kavon2026", values));
        assertFalse(matcher(o -> o.substring(true)).matches("kavon2026", values));
    }

    @Test
    public void testNonLatinNameIsIgnoredWithNormalization() throws Exception {
        // Known limitation of the default normalizer: non-Latin letters are removed.
        var values = List.of(poly("Иван"));

        assertFalse(matcher(o -> o.substring(true)).matches("иван2026", values));
        assertTrue(matcher(o -> o.substring(true).normalization(false)).matches("Иван2026", values));
    }

    @Test
    public void testEncryptedValueIsDecrypted() throws Exception {
        var matcher = matcher(o -> o.substring(true));

        assertTrue(matcher.matches("MySecret1", List.of(fake.encrypted("secret"))));
    }

    @Test
    public void testHashedValueOnlyEquality() throws Exception {
        var matcher = matcher(o -> o.substring(true));

        assertTrue(matcher.matches("secret", List.of(fake.hashed("secret"))));
        assertFalse(matcher.matches("MySecret1", List.of(fake.hashed("secret"))));
    }

    @Test
    public void testDefaultMatchingIsMergedOptionByOption() throws Exception {
        var defaults = new ProhibitedValueMatchingType().substring(true).tokenize(true);
        var email = new ProhibitedValueItemType().matching(new ProhibitedValueMatchingType().minLength(5));
        var matcher = factory.create(email, defaults);
        var values = List.of("jan.novak@example.com");

        assertFalse("com is shorter than 5", matcher.matches("Comfort2026", values));
        assertTrue("substring and tokenize come from the default", matcher.matches("xNovak", values));
    }

    @Test
    public void testDefaultMatchingAppliesToItemWithoutMatching() throws Exception {
        var matcher = factory.create(new ProhibitedValueItemType(), new ProhibitedValueMatchingType().substring(true));

        assertTrue(matcher instanceof ConfiguredProhibitedValueMatcher);
        assertTrue(matcher.matches("Novak2026", List.of("novak")));
    }

    @Test
    public void testCredentialItemDoesNotTakeDefaultMatching() throws Exception {
        var item = new ProhibitedValueItemType().path(new ItemPathType(SchemaConstants.PATH_PASSWORD_VALUE));
        var matcher = factory.create(item, new ProhibitedValueMatchingType().substring(true));

        assertTrue(matcher instanceof LegacyProhibitedValueMatcher);
    }

    @Test
    public void testNoMatchingAtAllIsLegacy() throws Exception {
        assertTrue(factory.create(new ProhibitedValueItemType(), null) instanceof LegacyProhibitedValueMatcher);
    }

    @Test
    public void testNegativeMinLengthIsRejected() {
        try {
            matcher(o -> o.substring(true).minLength(-1));
            fail("ConfigurationException expected");
        } catch (ConfigurationException e) {
            // expected
        }
    }
}
