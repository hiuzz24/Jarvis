-- Phase 11: Verified Windows mouse/keyboard input action bound to UIA target & execution permit (HIGH risk, always requires Owner approval).
INSERT INTO tools (id, code, name, description, input_schema, risk_level, enabled, required_permissions, timeout_seconds, default_always_ask)
VALUES
    ('28e3ee75-f379-4a8d-8cf7-000000000709', 'window_input_action', 'verified desktop input action',
     'Permit-bound click, text typing, or allowlisted hotkey on a verified non-browser desktop window control from uia_snapshot with pre-dispatch target/focus/intervention checks and post-action UIA verification. Always requires explicit Owner approval.',
     '{"type":"object","properties":{"binding_id":{"type":"string","maxLength":24,"pattern":"^win_[0-9a-f]{16}$"},"snapshot_id":{"type":"string","maxLength":24,"pattern":"^uia_[0-9a-f]{16}$"},"ref":{"type":"string","maxLength":4,"pattern":"^u[1-9][0-9]?$"},"action":{"type":"string","enum":["click","type","hotkey"]},"effect_class":{"type":"string","enum":["LOCAL_UI","SUBMIT_OR_WRITE"]},"text":{"type":"string","maxLength":200},"permit_id":{"type":"string","maxLength":36,"pattern":"^inp_[0-9a-f]{32}$"}},"required":["binding_id","snapshot_id","ref","action","effect_class","text"],"additionalProperties":false}',
     'HIGH', TRUE, '["window_input_action"]', 15, TRUE)
ON CONFLICT (code) DO NOTHING;
