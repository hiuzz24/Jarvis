ALTER TABLE users ADD COLUMN chat_revision BIGINT NOT NULL DEFAULT 0;

CREATE TABLE conversations (
    id UUID PRIMARY KEY,
    owner_id UUID NOT NULL REFERENCES users(id),
    title VARCHAR(100) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp()
);
CREATE INDEX conversations_owner_recent_idx ON conversations(owner_id, updated_at DESC, id);

CREATE TABLE ai_requests (
    id UUID PRIMARY KEY,
    conversation_id UUID NOT NULL REFERENCES conversations(id) ON DELETE CASCADE,
    client_request_id UUID NOT NULL,
    provider VARCHAR(8) NOT NULL CHECK (provider IN ('mock', 'qwen')),
    model VARCHAR(64) NOT NULL,
    device_id UUID REFERENCES devices(id),
    cloud_consent BOOLEAN NOT NULL,
    status VARCHAR(16) NOT NULL CHECK (status IN ('QUEUED','RUNNING','WAITING_TOOL','SUCCEEDED','FAILED','CANCELLED')),
    error_code VARCHAR(48),
    tool_request_id UUID UNIQUE REFERENCES tool_requests(id),
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    UNIQUE(conversation_id, client_request_id),
    UNIQUE(id, conversation_id),
    CHECK (provider <> 'qwen' OR cloud_consent),
    CHECK (status <> 'WAITING_TOOL' OR tool_request_id IS NOT NULL)
);
CREATE INDEX ai_requests_work_idx ON ai_requests(status, created_at, id)
    WHERE status IN ('QUEUED','RUNNING','WAITING_TOOL');
CREATE UNIQUE INDEX ai_requests_one_active_per_conversation ON ai_requests(conversation_id)
    WHERE status IN ('QUEUED','RUNNING','WAITING_TOOL');
CREATE INDEX ai_requests_device_idx ON ai_requests(device_id);

CREATE TABLE messages (
    id UUID PRIMARY KEY,
    conversation_id UUID NOT NULL REFERENCES conversations(id) ON DELETE CASCADE,
    request_id UUID NOT NULL,
    kind VARCHAR(12) NOT NULL CHECK (kind IN ('USER','REPLY','TOOL_RESULT')),
    content TEXT NOT NULL CHECK (char_length(content) BETWEEN 1 AND 4000),
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    FOREIGN KEY (request_id, conversation_id) REFERENCES ai_requests(id, conversation_id) ON DELETE CASCADE,
    UNIQUE(request_id, kind)
);
CREATE INDEX messages_conversation_order_idx ON messages(conversation_id, created_at, id);

-- Keep content-free quota accounting when the Owner deletes a conversation.
CREATE TABLE ai_usage (
    id UUID PRIMARY KEY,
    owner_id UUID NOT NULL REFERENCES users(id),
    request_id UUID UNIQUE REFERENCES ai_requests(id) ON DELETE SET NULL,
    model VARCHAR(64) NOT NULL,
    reserved_tokens INTEGER NOT NULL CHECK (reserved_tokens > 0),
    input_tokens INTEGER CHECK (input_tokens >= 0),
    output_tokens INTEGER CHECK (output_tokens >= 0),
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    CHECK ((input_tokens IS NULL) = (output_tokens IS NULL))
);
CREATE INDEX ai_usage_owner_time_idx ON ai_usage(owner_id, created_at DESC);
