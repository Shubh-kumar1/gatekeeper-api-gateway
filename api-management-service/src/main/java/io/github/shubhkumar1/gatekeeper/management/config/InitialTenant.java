package io.github.shubhkumar1.gatekeeper.management.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnProperty(name = "gk.initial.tenant.password")
public class InitialTenant implements ApplicationRunner {
    private final JdbcTemplate db;
    private final PasswordEncoder encoder;
    private final String password;

    public InitialTenant(JdbcTemplate db, PasswordEncoder encoder,
                         @Value("${gk.initial.tenant.password}") String password) {
        this.db = db;
        this.encoder = encoder;
        this.password = password;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (password.length() < 24) throw new IllegalArgumentException("Use a generated tenant secret");
        db.execute("LOCK TABLE organizations IN SHARE ROW EXCLUSIVE MODE");
        if (Boolean.TRUE.equals(db.queryForObject("SELECT EXISTS(SELECT 1 FROM organizations)", Boolean.class))) return;
        Long tenant = db.queryForObject("""
            INSERT INTO organizations(name,slug,status,created_at,updated_at)
            VALUES ('GateKeeper Live','gatekeeper-live','ACTIVE',now(),now()) RETURNING id
            """, Long.class);
        if (!Long.valueOf(1).equals(tenant)) throw new IllegalStateException("Verify upstream tenant mapping");
        db.update("""
            INSERT INTO management_users(organization_id,role_id,username,password_hash,enabled,created_at,updated_at)
            VALUES (?,(SELECT id FROM roles WHERE name='TENANT_ADMIN'),'live-tenant',?,true,now(),now())
            """, tenant, encoder.encode(password));
        Long route = db.queryForObject("""
            INSERT INTO api_routes(organization_id,route_id,name,path_pattern,target_base_url,
            target_path_prefix,requests_per_minute,response_timeout_ms,active,configuration_version,created_at,updated_at)
            VALUES (?,'clock','UTC clock','/time','https://gatekeeper-api-gateway.vercel.app',
            '/api/time',3,5000,true,1,now(),now()) RETURNING id
            """, Long.class, tenant);
        db.update("INSERT INTO route_allowed_methods(route_pk,http_method) VALUES (?,'GET')", route);
    }
}
