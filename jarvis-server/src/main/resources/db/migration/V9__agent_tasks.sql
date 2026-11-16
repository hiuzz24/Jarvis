INSERT INTO tools (id, code, name, description, input_schema, risk_level, enabled, required_permissions, timeout_seconds)
VALUES
    ('3dcaa282-8762-4885-a7c7-527611a3dc00', 'browser_open_in', 'Mở URL trong trình duyệt chỉ định', 'Mở URL trong trình duyệt chỉ định trong phiên do JARVIS quản lý.', '{"type":"object","properties":{"url":{"type":"string","format":"public-https","maxLength":600,"pattern":"^https://.+$"},"browser":{"type":"string","enum":["brave","edge","chrome","firefox"]},"applicationId":{"type":"string","pattern":"^[a-f0-9]{64}$"},"fingerprint":{"type":"string","pattern":"^[a-f0-9]{64}$"}},"required":["url","browser","applicationId","fingerprint"],"additionalProperties":false}', 'MEDIUM', TRUE, '["browser_open_in"]', 35),
    ('3dcaa282-8762-4885-a7c7-527611a3dc01', 'youtube_find', 'Tìm video công khai trên YouTube', 'Tìm video công khai trên YouTube trong phiên do JARVIS quản lý.', '{"type":"object","properties":{"tabId":{"type":"string","pattern":"^[0-9a-f-]{36}$"},"query":{"type":"string","maxLength":150}},"required":["tabId"],"additionalProperties":false}', 'MEDIUM', TRUE, '["youtube_find"]', 30),
    ('3dcaa282-8762-4885-a7c7-527611a3dc02', 'youtube_media', 'Điều khiển video YouTube', 'Điều khiển video YouTube trong phiên do JARVIS quản lý.', '{"type":"object","properties":{"tabId":{"type":"string","pattern":"^[0-9a-f-]{36}$"},"action":{"type":"string","enum":["play","pause","resume","mute","unmute"]},"url":{"type":"string","format":"public-https","maxLength":600,"pattern":"^https://.+$"}},"required":["tabId","action"],"additionalProperties":false}', 'MEDIUM', TRUE, '["youtube_media"]', 38);

CREATE TABLE agent_tasks (
    id UUID PRIMARY KEY REFERENCES ai_requests(id) ON DELETE CASCADE,
    plan_version INTEGER NOT NULL DEFAULT 1 CHECK (plan_version = 1),
    deterministic BOOLEAN NOT NULL,
    state VARCHAR(24) NOT NULL CHECK (state IN ('READY','RUNNING','WAITING_APPROVAL','SUCCEEDED',
        'PARTIALLY_SUCCEEDED','FAILED','CANCELLED','TIMED_OUT','REQUIRES_RECONCILIATION')),
    deadline TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp()
);

CREATE TABLE agent_task_steps (
    id UUID PRIMARY KEY,
    task_id UUID NOT NULL REFERENCES agent_tasks(id) ON DELETE CASCADE,
    position INTEGER NOT NULL CHECK (position BETWEEN 0 AND 4),
    tool_code VARCHAR(64) NOT NULL REFERENCES tools(code),
    arguments JSONB NOT NULL CHECK (jsonb_typeof(arguments) = 'object'),
    dependency UUID REFERENCES agent_task_steps(id),
    state VARCHAR(24) NOT NULL DEFAULT 'READY',
    request_id UUID UNIQUE REFERENCES tool_requests(id),
    permission VARCHAR(24),
    verified_result JSONB,
    error_code VARCHAR(64),
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    UNIQUE (task_id, position)
);

CREATE INDEX agent_tasks_deadline ON agent_tasks(deadline)
    WHERE state IN ('READY','RUNNING','WAITING_APPROVAL');
