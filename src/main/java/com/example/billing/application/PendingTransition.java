package com.example.billing.application;

import java.util.Optional;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Moves a pending record with a conditional update and returns the state it ends in; the effects run only when this
 * call made the transition, so a record already closed by another path gets no second set of writes.
 */
public final class PendingTransition<T, C> {

    private final Function<String, Optional<T>> finder;
    private final BiPredicate<String, C> conditionalUpdate;

    public PendingTransition(Function<String, Optional<T>> finder, BiPredicate<String, C> conditionalUpdate) {
        this.finder = finder;
        this.conditionalUpdate = conditionalUpdate;
    }

    SettlementResult<T> apply(String id, Function<T, C> change, Consumer<T> effects) {
        boolean applied = conditionalUpdate.test(id, change.apply(read(id)));
        T result = read(id);
        if (applied) {
            effects.accept(result);
        }
        return new SettlementResult<>(result, applied);
    }

    SettlementResult<T> current(String id) {
        return new SettlementResult<>(read(id), false);
    }

    private T read(String id) {
        return finder.apply(id).orElseThrow();
    }
}
