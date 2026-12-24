-- Dedicated reversible YouTube player audio, bound to authenticated DOM snapshot/tab/document.
INSERT INTO tools (id,code,name,description,input_schema,risk_level,enabled,required_permissions,timeout_seconds,default_always_ask)
VALUES ('28e3ee75-f379-4a8d-8cf7-000000000711','browser_media','YouTube player mute/unmute','Mute or unmute only the exact snapshot-bound YouTube video; reads back muted, never Windows/system audio.',
'{"type":"object","properties":{"browser":{"type":"string","enum":["brave","chrome","edge"]},"snapshot_id":{"type":"string","maxLength":64,"pattern":"^[A-Za-z0-9_-]{8,64}$"},"ref":{"type":"string","maxLength":16,"pattern":"^e[1-9][0-9]?$"},"action":{"type":"string","enum":["mute","unmute"]}},"required":["browser","snapshot_id","ref","action"],"additionalProperties":false}','MEDIUM',TRUE,'["browser_media"]',15,TRUE)
ON CONFLICT(code) DO NOTHING;

UPDATE tools SET input_schema=jsonb_set(input_schema,'{properties,input_policy}',
'{"type":"string","enum":["ROUTINE","REVIEW"]}'::jsonb) WHERE code='window_input_action';
