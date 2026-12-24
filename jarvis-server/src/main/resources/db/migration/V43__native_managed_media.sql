-- Fixed bounded seek actions; no arbitrary JavaScript or system-media fallback.
UPDATE tools SET input_schema=jsonb_set(input_schema,'{properties,action,enum}','["play","pause","resume","mute","unmute","seek_forward_30","seek_back_30"]'::jsonb) WHERE code='youtube_media';
-- Isolated draft profile is fixed host behavior, never caller-supplied launch arguments/paths.
UPDATE tools SET input_schema=jsonb_set(jsonb_set(input_schema,'{properties,mode}','{"type":"string","enum":["default","isolated_draft"]}'::jsonb),'{oneOf,0,maxProperties}','2'::jsonb), timeout_seconds=45 WHERE code='open_application';
