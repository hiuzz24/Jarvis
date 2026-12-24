-- Browser extension pairing is separate from permission. No existing grants are changed.
INSERT INTO tools (id,code,name,description,input_schema,risk_level,enabled,required_permissions,timeout_seconds,default_always_ask)
VALUES ('28e3ee75-f379-4a8d-8cf7-000000000601','personal_tab','personal tab','Control a paired personal browser tab with interactive approval.',
'{"type":"object","properties":{"browser":{"type":"string","enum":["brave","chrome","edge"]},"action":{"type":"string","enum":["list","audible","new_tab","restore","back","forward","reload","scroll_up","scroll_down","read","summarize","translate_vi","translate_en","pause","resume","seek_forward","seek_back","fullscreen","captions","speed_up","speed_down","pip","next_video","louder","quieter","focus","close","pin","unpin","mute","unmute","find","link","channel","video_title","playlist_item"]},"query":{"type":"string","maxLength":100}},"required":["browser","action"],"additionalProperties":false}','MEDIUM',TRUE,'["personal_tab"]',20,FALSE);

UPDATE tools SET input_schema=jsonb_set(input_schema,'{properties,action,enum}',
    '["play_pause","next","previous","stop","pause","resume"]'::jsonb)
WHERE code='media_control';
