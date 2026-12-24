-- Extend only the fixed actions, retaining device permissions and interactive approval.
UPDATE tools SET input_schema=jsonb_set(input_schema,'{properties,action,enum}',
    (input_schema #> '{properties,action,enum}') || '["scroll_up","scroll_down","tab_previous","tab_next"]'::jsonb)
WHERE code='window_control';
