-- Provider projections only. loop_messages/loop_calls remain the authoritative execution ledger.
CREATE TABLE loop_context_windows (
 request_id uuid PRIMARY KEY REFERENCES loop_runs(request_id) ON DELETE CASCADE,
 source_count integer NOT NULL CHECK(source_count>=0),
 messages jsonb NOT NULL CHECK(jsonb_typeof(messages)='array'),
 updated_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
