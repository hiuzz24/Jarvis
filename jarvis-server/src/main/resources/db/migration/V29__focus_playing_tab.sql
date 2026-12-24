-- Extend the existing interactive-only tool. Keep the permission rows unchanged.
UPDATE tools SET input_schema=jsonb_set(input_schema,'{properties,action,enum}',
    (input_schema #> '{properties,action,enum}') || '["focus_playing","focus_playing_youtube"]'::jsonb)
WHERE code='personal_tab';
