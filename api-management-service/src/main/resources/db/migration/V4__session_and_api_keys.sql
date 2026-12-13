CREATE TABLE revoked_sessions (
    token_id VARCHAR(64) PRIMARY KEY,
    expires_at BIGINT NOT NULL
);
CREATE INDEX revoked_sessions_expiry ON revoked_sessions(expires_at);

CREATE TABLE tenant_api_keys (
    key_id VARCHAR(36) PRIMARY KEY,
    organization_id BIGINT NOT NULL REFERENCES organizations(id),
    route_pk BIGINT NOT NULL REFERENCES api_routes(id) ON DELETE CASCADE,
    digest VARCHAR(64) NOT NULL UNIQUE,
    expires_at BIGINT NOT NULL,
    revoked BOOLEAN NOT NULL DEFAULT FALSE
);
CREATE INDEX tenant_api_key_lookup ON tenant_api_keys(organization_id, route_pk);
