ALTER TABLE users ADD COLUMN speech_revision BIGINT NOT NULL DEFAULT 0;
ALTER TABLE ai_requests DROP CONSTRAINT ai_requests_check;
ALTER TABLE tool_permissions ADD COLUMN trusted_scope JSONB;
ALTER TABLE tool_permissions DROP CONSTRAINT tool_permissions_trusted_scope;
ALTER TABLE tool_permissions ADD CONSTRAINT tool_permissions_trusted_scope CHECK (
    (trusted_grant_id IS NULL AND trusted_url IS NULL AND trusted_applications IS NULL AND trusted_scope IS NULL)
    OR (allowed AND trusted_grant_id IS NOT NULL AND
        num_nonnulls(trusted_url, trusted_applications, trusted_scope) = 1 AND
        (trusted_applications IS NULL OR jsonb_typeof(trusted_applications) = 'object') AND
        (trusted_scope IS NULL OR jsonb_typeof(trusted_scope) = 'object'))
);

CREATE TABLE voice_settings (
    device_id UUID PRIMARY KEY REFERENCES devices(id) ON DELETE CASCADE,
    enabled BOOLEAN NOT NULL DEFAULT FALSE,
    automatic BOOLEAN NOT NULL DEFAULT TRUE,
    include_chat BOOLEAN NOT NULL DEFAULT FALSE,
    voice VARCHAR(64) NOT NULL DEFAULT 'longanhuan_v3.1',
    speed NUMERIC NOT NULL DEFAULT 1 CHECK (speed BETWEEN 0.5 AND 2),
    volume INTEGER NOT NULL DEFAULT 70 CHECK (volume BETWEEN 0 AND 100),
    enabled_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp()
);

CREATE TABLE speech_jobs (
    id UUID PRIMARY KEY,
    device_id UUID NOT NULL REFERENCES devices(id) ON DELETE CASCADE,
    turn_id UUID REFERENCES ai_requests(id) ON DELETE CASCADE,
    phase VARCHAR(16) NOT NULL,
    status VARCHAR(24) NOT NULL DEFAULT 'QUEUED',
    error_code VARCHAR(64),
    api_calls INTEGER NOT NULL DEFAULT 0,
    characters INTEGER NOT NULL DEFAULT 0,
    usage JSONB,
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    UNIQUE (turn_id, phase)
);
CREATE INDEX speech_jobs_pending ON speech_jobs(status, created_at);
