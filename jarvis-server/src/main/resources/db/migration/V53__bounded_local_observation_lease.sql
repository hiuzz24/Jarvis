-- Optional read-only lease; omission/zero preserves one-shot. No permission or automatic approval changes.
UPDATE tools SET input_schema=jsonb_set(input_schema,'{properties,observe_ms}',
 '{"type":"integer","minimum":0,"maximum":5000}'::jsonb,true)
WHERE code='window_vision_read';
