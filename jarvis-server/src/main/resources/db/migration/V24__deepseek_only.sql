-- Source-only schema addition; preserves all saved voice preferences and historical records.
ALTER TABLE ai_requests DROP CONSTRAINT ai_requests_provider_check;
ALTER TABLE ai_requests ADD CONSTRAINT ai_requests_provider_check CHECK(provider IN ('mock','qwen','gemini','openrouter','groq','deepseek'));
ALTER TABLE ai_requests ADD CONSTRAINT deepseek_consent CHECK(provider<>'deepseek' OR (cloud_consent AND cloud_scope IS NOT NULL));
ALTER TABLE owner_cloud_consents DROP CONSTRAINT owner_cloud_consents_provider_check;
ALTER TABLE owner_cloud_consents ADD CONSTRAINT owner_cloud_consents_provider_check CHECK(provider IN ('gemini','qwen','openrouter','groq','deepseek'));
