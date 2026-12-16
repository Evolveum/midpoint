/*
 * Copyright (C) 2010-2023 Evolveum and contributors
 *
 * Licensed under the EUPL-1.2 or later.
 */

package com.evolveum.midpoint.security.enforcer.impl;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;

import com.evolveum.midpoint.prism.Item;
import com.evolveum.midpoint.prism.PrismContainer;
import com.evolveum.midpoint.prism.PrismContainerValue;
import com.evolveum.midpoint.prism.delta.ContainerDelta;
import com.evolveum.midpoint.prism.delta.ItemDelta;
import com.evolveum.midpoint.prism.delta.ObjectDelta;
import com.evolveum.midpoint.prism.path.ItemPath;
import com.evolveum.midpoint.prism.path.PathSet;
import com.evolveum.midpoint.util.exception.SchemaException;
import com.evolveum.midpoint.xml.ns._public.common.common_3.*;

/**
 * Matches item paths in deltas and objects against the item constraints of an authorization.
 *
 * Covers both cases of items specification - including and excluding items. Which one is used, depends on which
 * factory method is used to create instance of this class.
 *
 * This class also collects checked paths into two buckets for tracing purposes - paths which matches
 *
 * NOTE: As the name of this class tells, this code is used only in case of DENY authorizations. For an ALLOW
 * authorization it would not work correctly. Allow authorizations use different code paths.
 */
class DenyAuthorizationItemMatcher {

    /**
     * The predicate which is used to match the item in delta/object against the provided set of items. Semantics
     * differs based on the fact if the set is an include set or exclude set.
     */
    private final Predicate<ItemPath> pathMatcher;
    /**
     * Additional function for searching inside a container delta (if the item is a container delta) if the above
     * predicate does not match anything.
     */
    private final Function<ContainerDelta<?>, Optional<ItemPath>> searchItemInContainerDelta;

    private DenyAuthorizationItemMatcher(Predicate<ItemPath> pathMatcher,
            Function<ContainerDelta<?>, Optional<ItemPath>> searchItemInContainerDelta) {
        this.pathMatcher = pathMatcher;
        this.searchItemInContainerDelta = searchItemInContainerDelta;
    }

    static DenyAuthorizationItemMatcher forIncludedPaths(PathSet includedPaths) {
        return new DenyAuthorizationItemMatcher(
                // Authorization is applicable if the delta/object contains at least one item, which is included.
                includedPaths::containsSubpathOrEquivalent,
                // In case of included items, we have to also check the items of a container delta, because it may
                // include items, which were not matched by matching against the container path itself.
                containerDelta -> searchForMatchInContainerDelta(containerDelta, includedPaths)
        );
    }

    static DenyAuthorizationItemMatcher forExcludedPaths(PathSet excludedPaths) {
        return new DenyAuthorizationItemMatcher(
                // Authorization is applicable if the delta/object contains at least one item, which is not excluded.
                path -> !excludedPaths.containsSubpathOrEquivalent(path),
                // In case of excluded items, we don't need to check items of the container delta, which is
                // according the above definition already excluded.
                containerDelta -> Optional.empty()
        );
    }

    public ItemMatchOutcome matchModifyDelta(ObjectDelta<? extends ObjectType> delta) {
        Optional<ItemPath> matchedPath = Optional.empty();
        final List<ItemPath> unmatchedPaths = new ArrayList<>();
        for (ItemDelta<?, ?> mods : delta.getModifications()) {
            final ItemPath path = mods.getPath().removeIds();
            if (this.pathMatcher.test(path)) {
                matchedPath = Optional.of(path);
                break;
            }
            if (mods instanceof ContainerDelta<?> cd) {
                // When the delta modifies whole container (path points to a container, not to property), then we may
                // need to check also items in that container. But it depends on the way how items were specified
                // (include/exclude) - see the factory methods.
                matchedPath = this.searchItemInContainerDelta.apply(cd);

                if (matchedPath.isPresent()) {
                    break;
                }
            }
            unmatchedPaths.add(path);
        }
        return new ItemMatchOutcome(matchedPath, List.copyOf(unmatchedPaths));
    }

    public ItemMatchOutcome matchObject(PrismContainerValue<?> value) throws SchemaException {
        final List<ItemPath> matchedPaths = new ArrayList<>();
        final List<ItemPath> unmatchedPaths = new ArrayList<>();
        final AtomicBoolean anyMatch = new AtomicBoolean(false);
        // Here we misuse the `walk` method a bit. It's not the most optimal approach, because it does not
        // short circuit immediately, i.e., even if match is found, the siblings are processed (but are not
        // recursed into). But it is quite concise and straight forward.
        walk(value,
                (path, consumed) -> !anyMatch.get(),
                path -> {
                    final boolean match = this.pathMatcher.test(path);
                    if (match && matchedPaths.isEmpty()) {
                        // The isEmpty check is here because in the case of a walk method, we can't short circuit the
                        // iteration over sibling items. In order to be consistent with behavior in case of modify
                        // deltas, we add only the first match to the list.
                        matchedPaths.add(path);
                    } else {
                        unmatchedPaths.add(path);
                    }
                    return match;
                },
                item -> anyMatch.set(true));
        return new ItemMatchOutcome(matchedPaths.stream().findFirst(), unmatchedPaths);
    }

    private static Optional<ItemPath> searchForMatchInContainerDelta(ContainerDelta<?> containerDelta,
            PathSet includedItems) {
        for (ItemPath itemPath : includedItems) {
            final ItemPath containerPath = containerDelta.getPath().removeIds();
            if (itemPath.isSuperPath(containerPath)
                    && containerDelta.getSubDelta(itemPath.remainder(containerPath)) != null) {
                return Optional.of(itemPath);
            }
        }
        return Optional.empty();
    }

    /** The result of a match: the decision and the paths collected for tracing. */
    record ItemMatchOutcome(Optional<ItemPath> matchedPath, List<ItemPath> unmatchedPaths) {
    }


    private static void walk(PrismContainerValue<?> container, BiPredicate<? super ItemPath, Boolean> descendPredicate,
            Predicate<? super ItemPath> consumePredicate, Consumer<? super Item<?, ?>> itemConsumer) {
        for (Item<?, ?> item : container.getItems()) {
            final ItemPath itemPath = item.getPath().removeIds();
            final boolean consume = consumePredicate.test(itemPath);
            if (consume) {
                itemConsumer.accept(item);
            }
            if (descendPredicate.test(itemPath, consume)) {
                if (item instanceof PrismContainer<?> innerContainer) {
                    for (PrismContainerValue<?> v : innerContainer.getValues()) {
                        walk(v, descendPredicate, consumePredicate, itemConsumer);
                    }
                }
            }
        }
    }

}
