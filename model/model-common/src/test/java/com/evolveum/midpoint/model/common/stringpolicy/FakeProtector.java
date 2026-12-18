/*
 *
 *  Copyright (C) 2010- 2026 Evolveum and contributors
 *
 *   Licensed under the EUPL-1.2 or later.
 *
 */

package com.evolveum.midpoint.model.common.stringpolicy;

import java.lang.reflect.Proxy;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Objects;

import com.evolveum.midpoint.prism.crypto.EncryptionException;
import com.evolveum.midpoint.prism.crypto.Protector;
import com.evolveum.prism.xml.ns._public.types_3.EncryptedDataType;
import com.evolveum.prism.xml.ns._public.types_3.HashedDataType;
import com.evolveum.prism.xml.ns._public.types_3.ProtectedStringType;

/**
 * Minimal {@link Protector} for unit tests of prohibited value matchers, without a keystore.
 *
 * Values "encrypted" or "hashed" by this class remember their cleartext in memory.
 * Only {@link Protector#decryptString} and {@link Protector#compareCleartext} are supported;
 * a hashed value cannot be decrypted, as with the real protector.
 */
final class FakeProtector {

    private final Map<ProtectedStringType, String> cleartexts = new IdentityHashMap<>();

    final Protector protector = (Protector) Proxy.newProxyInstance(
            Protector.class.getClassLoader(),
            new Class<?>[] { Protector.class },
            (proxy, method, args) -> switch (method.getName()) {
                case "decryptString" -> decrypt((ProtectedStringType) args[0]);
                case "compareCleartext" -> Objects.equals(
                        cleartextOf((ProtectedStringType) args[0]), cleartextOf((ProtectedStringType) args[1]));
                case "toString" -> "FakeProtector";
                case "hashCode" -> System.identityHashCode(proxy);
                case "equals" -> proxy == args[0];
                default -> throw new UnsupportedOperationException(method.getName());
            });

    ProtectedStringType encrypted(String cleartext) {
        ProtectedStringType value = new ProtectedStringType();
        value.setEncryptedData(new EncryptedDataType());
        cleartexts.put(value, cleartext);
        return value;
    }

    ProtectedStringType hashed(String cleartext) {
        ProtectedStringType value = new ProtectedStringType();
        value.setHashedData(new HashedDataType());
        cleartexts.put(value, cleartext);
        return value;
    }

    private String decrypt(ProtectedStringType value) throws EncryptionException {
        if (value.isHashed()) {
            throw new EncryptionException("Hashed value cannot be decrypted");
        }
        return cleartextOf(value);
    }

    private String cleartextOf(ProtectedStringType value) {
        return value.getClearValue() != null ? value.getClearValue() : cleartexts.get(value);
    }
}
