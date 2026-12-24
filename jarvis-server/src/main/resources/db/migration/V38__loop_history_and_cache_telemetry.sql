-- Phase 6: Bounded multi-turn conversation history epochs and DeepSeek KV-cache telemetry.
CREATE TABLE IF NOT EXISTS loop_conversation_epochs (
    conversation_id uuid PRIMARY KEY REFERENCES conversations(id) ON DELETE CASCADE,
    owner_id uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    epoch integer NOT NULL DEFAULT 1 CHECK (epoch >= 1),
    anchor_created_at timestamptz,
    summary_text text,
    updated_at timestamptz NOT NULL DEFAULT clock_timestamp()
);

ALTER TABLE loop_runs
    ADD COLUMN IF NOT EXISTS history_epoch integer NOT NULL DEFAULT 1
        CHECK (history_epoch >= 1);

ALTER TABLE ai_usage
    ADD COLUMN IF NOT EXISTS cache_hit_tokens integer
        CHECK (cache_hit_tokens IS NULL OR cache_hit_tokens >= 0),
    ADD COLUMN IF NOT EXISTS cache_miss_tokens integer
        CHECK (cache_miss_tokens IS NULL OR cache_miss_tokens >= 0);
