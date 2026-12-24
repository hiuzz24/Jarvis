-- No change to permissions or automatic approval.
UPDATE tools SET input_schema=jsonb_set(input_schema,'{properties,action,enum}',
    (input_schema #> '{properties,action,enum}') || '["known_site","open_history","open_downloads","open_bookmarks","open_settings","restore_last","result_index","result_title","result_channel","result_random","seek_forward_30","seek_back_30"]'::jsonb)
WHERE code='personal_tab';

-- Manual read-only overview. The existing editor command remains restricted to document apps.
UPDATE tools SET input_schema=jsonb_set(jsonb_set(input_schema,'{properties,action,enum}',
    (input_schema #> '{properties,action,enum}') || '["inspect_surface"]'::jsonb),'{properties,query,enum}',
    (input_schema #> '{properties,query,enum}') || '["Brave","Edge","Chrome","Firefox","Explorer","Calculator"]'::jsonb)
WHERE code='window_assist';
