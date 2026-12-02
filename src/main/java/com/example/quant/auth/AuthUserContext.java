package com.example.quant.auth;

import java.util.Optional;
import java.util.function.Supplier;

public final class AuthUserContext {
    private static final ThreadLocal<String> CURRENT_USERNAME = new ThreadLocal<>();

    private static final ThreadLocal<String> REQUIRED_OKX_OWNER = new ThreadLocal<>();

    private AuthUserContext() {
    }

    public static Optional<String> currentUsername() {
        String username = CURRENT_USERNAME.get();
        return username == null || username.isBlank() ? Optional.empty() : Optional.of(username);
    }

    public static void setCurrentUsername(String username) {
        if (username == null || username.isBlank()) {
            CURRENT_USERNAME.remove();
            return;
        }
        CURRENT_USERNAME.set(username.trim());
    }

    public static void clear() {
        CURRENT_USERNAME.remove();
    }

    public static void runAs(String username, Runnable runnable) {
        callAs(username, () -> {
            runnable.run();
            return null;
        });
    }

    /** Fixed-symbol private REST calls must resolve a fresh binding for this owner on every request. */
    public static <T> T withBoundOkxAccount(String username, Supplier<T> supplier) {
        if (username == null || username.isBlank()) throw new IllegalArgumentException("OKX account owner is required");
        String owner = username.trim();
        String previous = REQUIRED_OKX_OWNER.get();
        if (previous != null && !previous.equals(owner)) throw new IllegalStateException("OKX account owner changed");
        REQUIRED_OKX_OWNER.set(owner);
        try {
            return callAs(owner, supplier);
        } finally {
            if (previous == null) REQUIRED_OKX_OWNER.remove();
            else REQUIRED_OKX_OWNER.set(previous);
        }
    }

    public static boolean requiresBoundOkxAccount() {
        String owner = REQUIRED_OKX_OWNER.get();
        if (owner == null) return false;
        if (!owner.equals(CURRENT_USERNAME.get())) throw new IllegalStateException("OKX account owner changed");
        return true;
    }

    public static <T> T callAs(String username, Supplier<T> supplier) {
        String previous = CURRENT_USERNAME.get();
        setCurrentUsername(username);
        try {
            return supplier.get();
        } finally {
            if (previous == null || previous.isBlank()) {
                CURRENT_USERNAME.remove();
            } else {
                CURRENT_USERNAME.set(previous);
            }
        }
    }
}
