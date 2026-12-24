-- Source only; applied with a later Owner-approved release.
ALTER TABLE ai_requests DROP CONSTRAINT ai_requests_provider_check;
ALTER TABLE ai_requests ADD CONSTRAINT ai_requests_provider_check CHECK(provider IN ('mock','qwen','gemini','openrouter','groq'));
ALTER TABLE ai_requests ADD CONSTRAINT groq_consent CHECK(provider <> 'groq' OR (cloud_consent AND cloud_scope IS NOT NULL));
ALTER TABLE owner_cloud_consents DROP CONSTRAINT owner_cloud_consents_provider_check;
ALTER TABLE owner_cloud_consents ADD CONSTRAINT owner_cloud_consents_provider_check CHECK(provider IN ('gemini','qwen','openrouter','groq'));
CREATE TABLE groq_preferences (
 singleton boolean PRIMARY KEY DEFAULT true CHECK(singleton),
 config jsonb NOT NULL
);
INSERT INTO groq_preferences(config) VALUES ('{"enabled":false,"freePlanConfirmed":false,"autoFallback":true,"modelOrder":["openai/gpt-oss-120b","openai/gpt-oss-20b","qwen/qwen3.8-27b"]}');
ALTER TABLE device_voice_preferences ADD COLUMN groq_asr boolean NOT NULL DEFAULT false;
