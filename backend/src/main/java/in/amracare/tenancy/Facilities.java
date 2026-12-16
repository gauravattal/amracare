package in.amracare.tenancy;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

/** Branch names for the apps (e.g. the branch switch in the staff web app). */
@Service
public class Facilities {
    public record Facility(UUID id, String name) {}

    private final JdbcClient jdbc;
    public Facilities(JdbcClient jdbc) { this.jdbc = jdbc; }

    /** The given branches of one hospital, sorted by name. Ids not found (or of another hospital) are left out. */
    @Transactional(readOnly = true)
    public List<Facility> named(UUID tenantId, Collection<UUID> ids) {
        if (ids.isEmpty()) return List.of();
        TenantScope.apply(jdbc, tenantId);
        return jdbc.sql("SELECT id, name FROM facility WHERE id = ANY(?) ORDER BY name, id")
            .param(ids.toArray(UUID[]::new))
            .query((rs, n) -> new Facility(rs.getObject("id", UUID.class), rs.getString("name"))).list();
    }
}
