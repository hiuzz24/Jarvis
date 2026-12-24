-- Generic, single-window HWND-bound drag. No new permission or automatic approval.
UPDATE tools SET input_schema=jsonb_set(input_schema,'{properties,action,enum}',
 '["click","type","type_and_submit","hotkey","scroll","drag"]'::jsonb,false)
WHERE code='window_input_action';
