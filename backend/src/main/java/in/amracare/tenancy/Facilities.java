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

    /** DEV-032: the hospital's name, a branch's name and the city, for printed documents and messages. */
    public record Header(String hospital, String branch, String city) {}

    @Transactional(readOnly = true)
    public Optional<Header> header(UUID tenantId, UUID facilityId) {
        TenantScope.apply(jdbc, tenantId);
        return jdbc.sql("SELECT t.name, f.name, t.city FROM facility f JOIN tenant t ON t.id = f.tenant_id WHERE f.id = ?").param(facilityId)
            .query((rs, n) -> new Header(rs.getString(1), rs.getString(2), rs.getString(3))).optional();
    }
}
