package io.github.shubhkumar1.gatekeeper.management.controller;

import io.github.shubhkumar1.gatekeeper.management.service.AuditService;
import io.github.shubhkumar1.gatekeeper.management.service.TenantContext;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
public class ApiKeyController {
    private final JdbcTemplate db;
    private final TenantContext tenants;
    private final AuditService audit;
    private final SecureRandom random = new SecureRandom();

    public ApiKeyController(JdbcTemplate db, TenantContext tenants, AuditService audit) {
        this.db = db;
        this.tenants = tenants;
        this.audit = audit;
    }

    public record Issue(long route) {}
    public record Created(String id, String secret, long expires) {}
    public record Summary(String id, long route, long expires) {}
    public record Check(long tenant, long route, String digest) {}

    @PostMapping("/api/tenant/keys")
    @Transactional
    public ResponseEntity<Created> issue(@RequestBody Issue input) throws java.security.NoSuchAlgorithmException {
        long start = System.nanoTime();
        var org = tenants.getOrganization();
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String secret = "gk_" + HexFormat.of().formatHex(bytes);
        String digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(secret.getBytes(StandardCharsets.US_ASCII)));
        String id = UUID.randomUUID().toString();
        long expires = Instant.now().plusSeconds(30L * 86400).getEpochSecond();
        int rows = db.update("insert into tenant_api_keys(key_id,organization_id,route_pk,digest,expires_at) " +
                "select ?, organization_id, id, ?, ? from api_routes where id=? and organization_id=?",
                id, digest, expires, input.route(), org.getId());
        if (rows == 0) return ResponseEntity.notFound().build();
        audit.record(org, "KEY_ISSUED", "API_KEY", id, start, "Route " + input.route());
        return ResponseEntity.status(201).cacheControl(CacheControl.noStore()).body(new Created(id, secret, expires));
    }

    @GetMapping("/api/tenant/keys")
    public List<Summary> active() {
        return db.query("select key_id,route_pk,expires_at from tenant_api_keys where organization_id=? " +
                "and revoked=false and expires_at>? order by expires_at desc",
                (rs, i) -> new Summary(rs.getString(1), rs.getLong(2), rs.getLong(3)),
                tenants.getOrganization().getId(), Instant.now().getEpochSecond());
    }

    @DeleteMapping("/api/tenant/keys/{id}")
    @Transactional
    public ResponseEntity<Void> revoke(@PathVariable String id) {
        long start = System.nanoTime();
        var org = tenants.getOrganization();
        if (db.update("update tenant_api_keys set revoked=true where key_id=? and organization_id=? and revoked=false",
                id, org.getId()) == 0) return ResponseEntity.notFound().build();
        audit.record(org, "KEY_REVOKED", "API_KEY", id, start, "Revoked");
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/api/gateway/verify-key")
    public boolean verify(@RequestBody Check check) {
        return Boolean.TRUE.equals(db.queryForObject("select exists(select 1 from tenant_api_keys k " +
                "join organizations o on o.id=k.organization_id where o.status='ACTIVE' and k.organization_id=? " +
                "and k.route_pk=? and k.digest=? and k.revoked=false and k.expires_at>?)", Boolean.class,
                check.tenant(), check.route(), check.digest(), Instant.now().getEpochSecond()));
    }
}
