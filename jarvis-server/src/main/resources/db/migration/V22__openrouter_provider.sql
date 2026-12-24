-- Source only. Applied by Flyway after Owner approves a later release.
ALTER TABLE ai_requests ALTER COLUMN provider TYPE varchar(16);
ALTER TABLE ai_requests DROP CONSTRAINT ai_requests_provider_check;
ALTER TABLE ai_requests ADD CONSTRAINT ai_requests_provider_check CHECK(provider IN ('mock','qwen','gemini','openrouter'));
ALTER TABLE ai_requests ADD CONSTRAINT openrouter_consent CHECK(provider <> 'openrouter' OR (cloud_consent AND cloud_scope IS NOT NULL));
ALTER TABLE owner_cloud_consents ALTER COLUMN provider TYPE varchar(16);
ALTER TABLE owner_cloud_consents DROP CONSTRAINT owner_cloud_consents_provider_check;
ALTER TABLE owner_cloud_consents ADD CONSTRAINT owner_cloud_consents_provider_check CHECK(provider IN ('gemini','qwen','openrouter'));
ALTER TABLE owner_cloud_consent_audit ALTER COLUMN provider TYPE varchar(16);

CREATE TABLE openrouter_preferences (
 singleton boolean PRIMARY KEY DEFAULT true CHECK(singleton),
 config jsonb NOT NULL
);
INSERT INTO openrouter_preferences(config) VALUES ('{
 "enabled":false,"dataPolicyAccepted":false,"autoFallback":true,
 "models":[
  {"id":"meta/muse-ember-1.1:free","format":"JSON_SCHEMA","enabled":true},
  {"id":"nvidia/nemotron-3.5-super-vl:free","format":"JSON_SCHEMA","enabled":true},
  {"id":"nvidia/nemotron-3-ultra-550b-a55b:free","format":"TEXT","enabled":true},
  {"id":"recursive/flint-v1.1:free","format":"JSON","enabled":true},
  {"id":"google/gemma-4-31b-it:free","format":"JSON","enabled":true}
 ]
}');
