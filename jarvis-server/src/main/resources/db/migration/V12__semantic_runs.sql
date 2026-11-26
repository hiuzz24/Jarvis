CREATE TABLE semantic_runs (
    request_id uuid PRIMARY KEY REFERENCES ai_requests(id) ON DELETE CASCADE,
    rounds integer NOT NULL DEFAULT 0 CHECK (rounds BETWEEN 0 AND 3),
    stage varchar(20) NOT NULL DEFAULT 'PLANNING' CHECK(stage IN ('PLANNING','EXECUTING','RESOLVING','REVIEW','DONE')),
    updated_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
ALTER TABLE ai_usage DROP CONSTRAINT ai_usage_request_id_key;

ALTER TABLE semantic_runs ADD COLUMN pending_plan jsonb;
CREATE INDEX ai_usage_request_idx ON ai_usage(request_id);