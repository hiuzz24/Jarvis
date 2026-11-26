CREATE TABLE owner_cloud_consents (
 owner_id uuid NOT NULL REFERENCES users(id), provider varchar(8) NOT NULL CHECK(provider IN ('gemini','qwen')),
 mode varchar(8) NOT NULL CHECK(mode IN ('ASK','ALWAYS','NEVER')), policy_version varchar(32) NOT NULL,
 data_scope varchar(200) NOT NULL, revision bigint NOT NULL DEFAULT 1, updated_at timestamptz NOT NULL DEFAULT now(),
 PRIMARY KEY(owner_id,provider)
);
CREATE TABLE owner_cloud_consent_audit (
 id uuid PRIMARY KEY, owner_id uuid NOT NULL REFERENCES users(id), provider varchar(8) NOT NULL,
 mode varchar(8) NOT NULL, policy_version varchar(32) NOT NULL, data_scope varchar(200) NOT NULL,
 revision bigint NOT NULL, created_at timestamptz NOT NULL DEFAULT now()
);
ALTER TABLE ai_requests ADD COLUMN consent_revision bigint;

CREATE TABLE device_voice_preferences(device_id uuid PRIMARY KEY REFERENCES devices(id), enabled boolean NOT NULL DEFAULT false, background boolean NOT NULL DEFAULT false, updated_at timestamptz NOT NULL DEFAULT now());
CREATE TABLE voice_submissions(owner_id uuid NOT NULL REFERENCES users(id),session_id uuid NOT NULL,conversation_id uuid REFERENCES conversations(id) ON DELETE SET NULL,request_id uuid REFERENCES ai_requests(id) ON DELETE SET NULL,created_at timestamptz NOT NULL DEFAULT now(),PRIMARY KEY(owner_id,session_id));
ALTER TABLE semantic_runs ADD COLUMN safety_goal jsonb;
