package in.amracare.claims;

import in.amracare.audit.AuditLog;
import in.amracare.claims.ClaimDtos.*;
import in.amracare.identity.Access;
import in.amracare.identity.CurrentUser;
import in.amracare.identity.Permission;
import in.amracare.shared.Ids;
import in.amracare.shared.UserError;
import in.amracare.tenancy.TenantScope;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * DEV-071 the hospital's pre-authorisation checklist (handbook 9aw): papers for every payer or for one. Until a
 * hospital adds any, a stay's checklist is {@link Preauths#STANDARD_PAPERS}; the list shows those as the starting point.
 * CLAIM_MANAGE. A paper is turned off, never deleted; a stay keeps the copy it took when its pre-authorisation started.
 */
@Service
public class Checklists {
    private final JdbcClient jdbc;
    private final AuditLog audit;
    private final Clock clock;

    Checklists(JdbcClient jdbc, AuditLog audit, Clock clock) { this.jdbc = jdbc; this.audit = audit; this.clock = clock; }

    @Transactional(readOnly = true)
    public List<DocumentItem> items(CurrentUser user, UUID branch) {
        Access.require(user, Permission.CLAIM_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return read();
    }

    /** Adds a paper. The first one a hospital adds also saves the standard papers, so its list starts from them. */
    @Transactional
    public List<DocumentItem> add(CurrentUser user, UUID branch, NewDocumentItem in) {
        Access.require(user, Permission.CLAIM_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        if (in.payerId() != null && jdbc.sql("SELECT count(*) FROM payer WHERE id = ?").param(in.payerId()).query(Long.class).single() == 0)
            throw new UserError("payer-not-found", "That payer was not found.");
        if (jdbc.sql("SELECT count(*) FROM preauth_document_item").query(Long.class).single() == 0)
            for (var e : Preauths.STANDARD_PAPERS) insert(user, null, e.getKey(), e.getValue());
        String name = in.name().strip().replaceAll("\\s+", " ");
        UUID id;
        try {
            id = insert(user, in.payerId(), name, in.required());
        } catch (DuplicateKeyException e) {
            throw new UserError("document-exists", "That paper is already on the list.");
        }
        audit.record("claims.checklist_added", "preauth_document_item", id, branch, Map.of("name", name));
        return read();
    }

    @Transactional
    public List<DocumentItem> change(CurrentUser user, UUID branch, UUID id, DocumentItemChange in) {
        Access.require(user, Permission.CLAIM_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        if (jdbc.sql("UPDATE preauth_document_item SET active = ?, required = ? WHERE id = ?").params(in.active(), in.required(), id).update() == 0)
            throw new UserError("document-not-found", "That paper is not on the list.");
        audit.record("claims.checklist_changed", "preauth_document_item", id, branch, Map.of("active", in.active(), "required", in.required()));
        return read();
    }

    private UUID insert(CurrentUser user, UUID payerId, String name, boolean required) {
        UUID id = Ids.newId();
        jdbc.sql("INSERT INTO preauth_document_item (id, tenant_id, payer_id, name, required, created_at, created_by) VALUES (?, ?, ?, ?, ?, ?, ?)")
            .params(id, user.tenantId(), payerId, name, required, Timestamp.from(clock.instant()), user.userId()).update();
        return id;
    }

    private List<DocumentItem> read() {
        var list = jdbc.sql("""
                SELECT i.id, i.payer_id, y.name AS payer_name, i.name, i.required, i.active FROM preauth_document_item i LEFT JOIN payer y ON y.id = i.payer_id
                 ORDER BY i.payer_id IS NOT NULL, y.name, i.created_at, i.id""")
            .query((rs, n) -> new DocumentItem(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3), rs.getString(4),
                rs.getBoolean(5), rs.getBoolean(6))).list();
        if (!list.isEmpty()) return list;
        // nothing set up yet: the standard papers, as they will be used (no ids: they are not saved yet)
        return Preauths.STANDARD_PAPERS.stream().map(e -> new DocumentItem(new UUID(0, 0), null, null, e.getKey(), e.getValue(), true)).toList();
    }
}
