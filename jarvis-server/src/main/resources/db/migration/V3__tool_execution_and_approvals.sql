CREATE TABLE tools (
    id UUID PRIMARY KEY,
    code VARCHAR(64) NOT NULL UNIQUE,
    name VARCHAR(100) NOT NULL,
    description TEXT NOT NULL,
    input_schema JSONB NOT NULL CHECK (jsonb_typeof(input_schema) = 'object'),
    risk_level VARCHAR(12) NOT NULL CHECK (risk_level IN ('LOW', 'MEDIUM', 'HIGH')),
    enabled BOOLEAN NOT NULL,
    required_permissions JSONB NOT NULL CHECK (jsonb_typeof(required_permissions) = 'array'),
    timeout_seconds INTEGER NOT NULL CHECK (timeout_seconds BETWEEN 1 AND 60),
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp()
);

INSERT INTO tools (id, code, name, description, input_schema, risk_level, enabled, required_permissions, timeout_seconds)
VALUES ('83a0f4b1-30ca-4d13-9bdc-8e62fac7801a', 'open_application', 'Open Notepad',
        'Starts Windows Notepad on the selected device.',
        '{"type":"object","additionalProperties":false,"required":["appKey"],"properties":{"appKey":{"const":"notepad"}}}',
        'LOW', TRUE, '["open_application"]', 10);

CREATE TABLE tool_permissions (
    id UUID PRIMARY KEY,
    device_id UUID NOT NULL REFERENCES devices (id),
    tool_id UUID NOT NULL REFERENCES tools (id),
    allowed BOOLEAN NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    UNIQUE (device_id, tool_id)
);
CREATE INDEX tool_permissions_tool_idx ON tool_permissions (tool_id);

CREATE TABLE tool_requests (
    id UUID PRIMARY KEY,
    owner_id UUID NOT NULL REFERENCES users (id),
    device_id UUID NOT NULL REFERENCES devices (id),
    tool_id UUID NOT NULL REFERENCES tools (id),
    idempotency_key UUID NOT NULL,
    arguments JSONB NOT NULL CHECK (jsonb_typeof(arguments) = 'object'),
    status VARCHAR(24) NOT NULL CHECK (status IN ('CREATED', 'PENDING_APPROVAL', 'QUEUED', 'RUNNING',
        'SUCCEEDED', 'FAILED', 'DENIED', 'EXPIRED', 'CANCELLED', 'UNCERTAIN')),
    error_code VARCHAR(40),
    queue_until TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    UNIQUE (owner_id, idempotency_key),
    CHECK (status <> 'QUEUED' OR queue_until IS NOT NULL)
);
CREATE INDEX tool_requests_owner_history_idx ON tool_requests (owner_id, created_at DESC, id DESC);
CREATE INDEX tool_requests_queue_idx ON tool_requests (created_at, id) WHERE status = 'QUEUED';
CREATE INDEX tool_requests_device_idx ON tool_requests (device_id);

CREATE TABLE approvals (
    id UUID PRIMARY KEY,
    request_id UUID NOT NULL UNIQUE REFERENCES tool_requests (id),
    status VARCHAR(12) NOT NULL CHECK (status IN ('PENDING', 'APPROVED', 'DENIED', 'EXPIRED')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    expires_at TIMESTAMPTZ NOT NULL,
    decided_at TIMESTAMPTZ,
    CHECK (expires_at > created_at),
    CHECK ((status = 'PENDING') = (decided_at IS NULL))
);
CREATE INDEX approvals_pending_idx ON approvals (expires_at) WHERE status = 'PENDING';

CREATE TABLE tool_executions (
    id UUID PRIMARY KEY,
    request_id UUID NOT NULL UNIQUE REFERENCES tool_requests (id),
    connection_id UUID NOT NULL,
    claimed_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL CHECK (expires_at > claimed_at),
    dispatched_at TIMESTAMPTZ,
    accepted_at TIMESTAMPTZ,
    finished_at TIMESTAMPTZ,
    output JSONB CHECK (output IS NULL OR jsonb_typeof(output) = 'object'),
    CHECK (accepted_at IS NULL OR dispatched_at IS NOT NULL),
    CHECK (output IS NULL OR finished_at IS NOT NULL)
);
CREATE INDEX tool_executions_inflight_idx ON tool_executions (expires_at) WHERE finished_at IS NULL;
CREATE INDEX tool_executions_connection_idx ON tool_executions (connection_id) WHERE finished_at IS NULL;

ALTER TABLE audit_events ADD COLUMN tool_request_id UUID REFERENCES tool_requests (id);
CREATE INDEX audit_events_tool_request_idx ON audit_events (tool_request_id) WHERE tool_request_id IS NOT NULL;

CREATE FUNCTION jarvis_guard_tool_request() RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    IF (NEW.id, NEW.owner_id, NEW.device_id, NEW.tool_id, NEW.idempotency_key, NEW.arguments, NEW.created_at)
        IS DISTINCT FROM
       (OLD.id, OLD.owner_id, OLD.device_id, OLD.tool_id, OLD.idempotency_key, OLD.arguments, OLD.created_at) THEN
        RAISE EXCEPTION 'Tool request identity and arguments are immutable' USING ERRCODE = '23514';
    END IF;
    IF NEW.status <> OLD.status AND NOT (
        (OLD.status = 'CREATED' AND NEW.status = 'PENDING_APPROVAL') OR
        (OLD.status = 'PENDING_APPROVAL' AND NEW.status IN ('QUEUED', 'DENIED', 'EXPIRED')) OR
        (OLD.status = 'QUEUED' AND NEW.status IN ('RUNNING', 'CANCELLED', 'EXPIRED')) OR
        (OLD.status = 'RUNNING' AND NEW.status IN ('SUCCEEDED', 'FAILED', 'CANCELLED', 'UNCERTAIN'))
    ) THEN
        RAISE EXCEPTION 'Invalid tool request transition' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER tool_request_transition_guard BEFORE UPDATE ON tool_requests
FOR EACH ROW EXECUTE FUNCTION jarvis_guard_tool_request();
