package com.github.joaquimmnetto.binarypublisher.domain;

import java.util.List;
import java.util.Objects;

/**
 * Carries the value produced by an operation alongside any expected operational errors recorded
 * without aborting the surrounding workflow.
 */
public record Result<T, E>(T value, List<E> errors) {

    public Result {
        Objects.requireNonNull(errors, "errors cannot be null");
        errors = List.copyOf(errors);
    }

    public static <T, E> Result<T, E> ok(T value) {
        return new Result<>(value, List.of());
    }

    public static <T, E> Result<T, E> of(T value, List<E> errors) {
        return new Result<>(value, errors);
    }

    public boolean isSuccess() {
        return errors.isEmpty();
    }

    public boolean hasErrors() {
        return !errors.isEmpty();
    }
}
