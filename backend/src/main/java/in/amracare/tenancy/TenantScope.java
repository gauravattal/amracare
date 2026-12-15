package in.amracare.tenancy;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.UUID;

/**
 * Sets the hospital for the current database transaction (DEV-006).
 * Uses set_config(..., true), which is the SQL form of SET LOCAL: the value ends with the transaction,
 * so a pooled connection can never carry one hospital's id into another request.
 * Must be called inside a transaction; outside one it refuses, because the setting would not stick.
 */
public final class TenantScope {
    private TenantScope() {}

    public static void apply(JdbcClient jdbc, UUID tenantId) {
        if (tenantId == null) throw new IllegalArgumentException("tenantId is required");
        if (!TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("TenantScope.apply needs an open transaction");
        jdbc.sql("SELECT set_config('app.tenant_id', ?, true)").param(tenantId.toString()).query(String.class).single();
    }
}
