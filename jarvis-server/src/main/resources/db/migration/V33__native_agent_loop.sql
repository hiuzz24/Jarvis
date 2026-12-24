-- Native loop state is separate from the legacy three-round SemanticRuns contract.
CREATE TABLE loop_runs (
 request_id uuid PRIMARY KEY REFERENCES ai_requests(id) ON DELETE CASCADE,
 owner_id uuid NOT NULL REFERENCES users(id), device_id uuid REFERENCES devices(id),
 mode varchar(32) NOT NULL DEFAULT 'native-v1', prompt_version varchar(48) NOT NULL,
 schema_version varchar(48) NOT NULL, state varchar(24) NOT NULL DEFAULT 'QUEUED'
 CHECK(state IN ('QUEUED','THINKING','VALIDATING','EXECUTING','WAITING_APPROVAL','COMPLETED','FAILED','CANCELLED','EXPIRED')),
 revision bigint NOT NULL DEFAULT 0, epoch bigint NOT NULL DEFAULT 0,
 model_requests integer NOT NULL DEFAULT 0 CHECK(model_requests BETWEEN 0 AND 5),
 tool_calls integer NOT NULL DEFAULT 0 CHECK(tool_calls BETWEEN 0 AND 8),
 deadline timestamptz NOT NULL DEFAULT clock_timestamp()+interval '3 minutes',
 tools jsonb NOT NULL, repair_fingerprints jsonb NOT NULL DEFAULT '[]',
 stop_execution boolean NOT NULL DEFAULT false,
 updated_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
CREATE TABLE loop_messages (
 request_id uuid NOT NULL REFERENCES loop_runs(request_id) ON DELETE CASCADE,
 ordinal integer NOT NULL, role varchar(12) NOT NULL CHECK(role IN ('user','assistant','tool')),
 content text, tool_calls jsonb, tool_call_id varchar(160), PRIMARY KEY(request_id,ordinal),
 CHECK ((role='tool')=(tool_call_id IS NOT NULL)),
 UNIQUE(request_id,tool_call_id)
);
CREATE TABLE loop_calls (
 request_id uuid NOT NULL REFERENCES loop_runs(request_id) ON DELETE CASCADE,
 tool_call_id varchar(160) NOT NULL, ordinal integer NOT NULL,
 tool_code varchar(64) NOT NULL, arguments jsonb NOT NULL,
 fingerprint varchar(64) NOT NULL, target_ref varchar(160) NOT NULL,
 state varchar(24) NOT NULL DEFAULT 'PENDING' CHECK(state IN ('PENDING','WAITING_APPROVAL','EXECUTING','FINAL')),
 tool_request_id uuid UNIQUE REFERENCES tool_requests(id), approval_id uuid REFERENCES approvals(id),
 result jsonb, PRIMARY KEY(request_id,tool_call_id), UNIQUE(request_id,ordinal),
 CHECK((state='FINAL')=(result IS NOT NULL))
);
CREATE INDEX loop_active_idx ON loop_runs(state,updated_at) WHERE state NOT IN ('COMPLETED','FAILED','CANCELLED','EXPIRED');
CREATE TABLE loop_target_locks (
 target_ref varchar(160) PRIMARY KEY,
 request_id uuid NOT NULL REFERENCES loop_runs(request_id) ON DELETE CASCADE,
 epoch bigint NOT NULL
);
