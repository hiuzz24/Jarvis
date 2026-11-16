CREATE TABLE users (
    id UUID PRIMARY KEY,
    owner_slot BOOLEAN NOT NULL DEFAULT TRUE CHECK (owner_slot),
    username VARCHAR(64) NOT NULL UNIQUE,
    password_hash VARCHAR(100) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (owner_slot)
);

CREATE TABLE devices (
    id UUID PRIMARY KEY,
    owner_id UUID NOT NULL REFERENCES users (id),
    name VARCHAR(100) NOT NULL,
    credential_hash VARCHAR(64) UNIQUE,
    agent_version VARCHAR(32),
    platform VARCHAR(64),
    paired_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    last_heartbeat_at TIMESTAMPTZ,
    revoked_at TIMESTAMPTZ,
    CHECK ((revoked_at IS NULL) = (credential_hash IS NOT NULL))
);
CREATE INDEX devices_owner_paired_idx ON devices (owner_id, paired_at DESC);

CREATE TABLE device_pairing_codes (
    id UUID PRIMARY KEY,
    owner_id UUID NOT NULL REFERENCES users (id),
    code_hash VARCHAR(64) NOT NULL UNIQUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    expires_at TIMESTAMPTZ NOT NULL,
    consumed_at TIMESTAMPTZ,
    cancelled_at TIMESTAMPTZ,
    CHECK (expires_at > created_at),
    CHECK (consumed_at IS NULL OR cancelled_at IS NULL)
);
CREATE INDEX pairing_codes_owner_active_idx ON device_pairing_codes (owner_id)
    WHERE consumed_at IS NULL AND cancelled_at IS NULL;
CREATE INDEX pairing_codes_expiry_idx ON device_pairing_codes (expires_at);

CREATE TABLE audit_events (
    id UUID PRIMARY KEY,
    owner_id UUID REFERENCES users (id),
    device_id UUID REFERENCES devices (id),
    event_type VARCHAR(40) NOT NULL,
    occurred_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX audit_events_time_idx ON audit_events (occurred_at DESC);
CREATE INDEX audit_events_owner_idx ON audit_events (owner_id);
CREATE INDEX audit_events_device_idx ON audit_events (device_id);

-- Spring Session JDBC uses its standard schema and serialized session attributes.
CREATE TABLE spring_session (
    primary_id CHAR(36) PRIMARY KEY,
    session_id CHAR(36) NOT NULL UNIQUE,
    creation_time BIGINT NOT NULL,
    last_access_time BIGINT NOT NULL,
    max_inactive_interval INTEGER NOT NULL,
    expiry_time BIGINT NOT NULL,
    principal_name VARCHAR(100)
);
CREATE INDEX spring_session_expiry_idx ON spring_session (expiry_time);
CREATE INDEX spring_session_principal_idx ON spring_session (principal_name);

CREATE TABLE spring_session_attributes (
    session_primary_id CHAR(36) NOT NULL REFERENCES spring_session (primary_id) ON DELETE CASCADE,
    attribute_name VARCHAR(200) NOT NULL,
    attribute_bytes BYTEA NOT NULL,
    PRIMARY KEY (session_primary_id, attribute_name)
);
