package com.businessflow.shared.tenancy;

import java.util.Optional;
import java.util.UUID;

public final class TenantContext {
    private static final ThreadLocal<UUID> COMPANY = new ThreadLocal<>();

    private TenantContext() {}

    public static void set(UUID companyId) {
        COMPANY.set(companyId);
    }

    public static UUID requiredCompanyId() {
        return Optional.ofNullable(COMPANY.get())
                .orElseThrow(() -> new IllegalStateException("company context is required"));
    }

    public static void clear() {
        COMPANY.remove();
    }
}

