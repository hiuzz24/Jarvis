UPDATE tools SET input_schema=jsonb_set(jsonb_set(input_schema,'{properties,action,enum}',
 '["play","pause","resume","mute","unmute","seek_forward_30","seek_back_30","seek_to"]'::jsonb),
 '{properties,positionSeconds}','{"type":"integer","minimum":0,"maximum":86400}'::jsonb)
 WHERE code='youtube_media';
UPDATE tools SET input_schema=jsonb_set(input_schema,'{properties,style,enum}',
 '["box","arrow","callout","comment","circle","underline"]'::jsonb) WHERE code='screen_annotate';
