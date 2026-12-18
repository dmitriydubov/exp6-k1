package com.example.billing.adapter.web;

import org.springframework.web.method.annotation.ExceptionHandlerMethodResolver;

/**
 * Asks Spring's resolver whether {@link ApiExceptionHandler} declares a handler for an exception type.
 */
final class HandlerProbe {

    private HandlerProbe() {
    }

    static boolean handles(Class<? extends Throwable> exceptionType) {
        ExceptionHandlerMethodResolver resolver = new ExceptionHandlerMethodResolver(ApiExceptionHandler.class);
        return resolver.resolveMethodByThrowable(newInstance(exceptionType)) != null;
    }

    private static Throwable newInstance(Class<? extends Throwable> type) {
        try {
            return type.getConstructor(String.class).newInstance("probe");
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
