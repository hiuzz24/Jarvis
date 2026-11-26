
ALTER TABLE ai_requests DROP CONSTRAINT ai_requests_provider_check;
ALTER TABLE ai_requests ADD CONSTRAINT ai_requests_provider_check CHECK(provider IN ('mock','qwen','gemini'));
ALTER TABLE ai_requests ADD COLUMN actual_model varchar(64);
ALTER TABLE ai_requests ADD COLUMN cloud_scope jsonb;
ALTER TABLE ai_requests ADD CONSTRAINT gemini_consent CHECK(provider <> 'gemini' OR (cloud_consent AND cloud_scope IS NOT NULL));

CREATE TABLE gemini_preferences (
 singleton boolean PRIMARY KEY DEFAULT true CHECK(singleton),
 config jsonb NOT NULL
);
INSERT INTO gemini_preferences(config) VALUES ('{
 "enabled":false,"freeTierConfirmed":false,"chatProvider":"qwen",
 "chatModel":"gemini-4-hydrogen","plannerModel":"gemini-4-hydrogen",
 "autoFallback":true,"temporaryFallback":false,
 "modelOrder":["gemini-4-hydrogen","gemini-3.8-flash","gemini-3.6-flash","gemini-3.5-flash-lite","gemini-3.1-flash-lite"],
 "enabledModels":["gemini-4-hydrogen","gemini-3.8-flash","gemini-3.6-flash","gemini-3.5-flash-lite","gemini-3.1-flash-lite"]
}');
CREATE TABLE gemini_model_state (
 project_ref varchar(80) NOT NULL,
 model varchar(64) NOT NULL,
 reason varchar(48),
 blocked_until timestamptz,
 updated_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 PRIMARY KEY(project_ref,model)
);
CREATE TABLE gemini_attempts (
 id uuid PRIMARY KEY,
 invocation_id uuid NOT NULL,
 request_id uuid REFERENCES ai_requests(id) ON DELETE SET NULL,
 project_ref varchar(80) NOT NULL,
 model varchar(64) NOT NULL,
 state varchar(16) NOT NULL CHECK(state IN ('RUNNING','SUCCEEDED','FAILED','INTERRUPTED')),
 reserved_tokens integer NOT NULL CHECK(reserved_tokens>0),
 input_tokens integer,
 output_tokens integer,
 thought_tokens integer,
 error_code varchar(48),
 retry_at timestamptz,
 started_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 finished_at timestamptz
);
CREATE INDEX gemini_attempt_quota ON gemini_attempts(project_ref,model,started_at);
CREATE INDEX gemini_attempt_request ON gemini_attempts(request_id,started_at);
