-- Owner-controlled personal memory: short facts the Owner (or later, the Owner on NEXA's proposal) asked to remember.
CREATE TABLE owner_memories (
    id UUID PRIMARY KEY,
    owner_id UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    kind VARCHAR(16) NOT NULL CHECK (kind IN ('PROJECT', 'HABIT', 'ADDRESS', 'NOTE')),
    content VARCHAR(200) NOT NULL CHECK (char_length(btrim(content)) BETWEEN 1 AND 200),
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp()
);
CREATE INDEX owner_memories_owner_updated ON owner_memories (owner_id, updated_at DESC);
