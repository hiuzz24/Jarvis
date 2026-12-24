-- Phase 9: Evidence-based window selection and structured Windows UI Automation (no mouse/keyboard injection).
INSERT INTO tools (id, code, name, description, input_schema, risk_level, enabled, required_permissions, timeout_seconds, default_always_ask)
VALUES
    ('28e3ee75-f379-4a8d-8cf7-000000000706', 'uia_snapshot', 'inspect desktop window controls',
     'Inspect interactive Windows UI Automation controls on an unambiguous non-browser desktop window, returning bounded refs and a short-lived HWND+PID+startTime binding.',
     '{"type":"object","properties":{"app":{"type":"string","maxLength":60}},"required":["app"],"additionalProperties":false}',
     'LOW', TRUE, '["uia_snapshot"]', 15, TRUE),
    ('28e3ee75-f379-4a8d-8cf7-000000000707', 'uia_invoke', 'invoke desktop window control',
     'Execute a verified Windows UI Automation pattern (invoke, select, or toggle) on a ref bound to a live HWND+PID+startTime snapshot without mouse or keyboard injection.',
     '{"type":"object","properties":{"binding_id":{"type":"string","maxLength":24,"pattern":"^win_[0-9a-f]{16}$"},"snapshot_id":{"type":"string","maxLength":24,"pattern":"^uia_[0-9a-f]{16}$"},"ref":{"type":"string","maxLength":4,"pattern":"^u[1-9][0-9]?$"},"pattern":{"type":"string","enum":["invoke","select","toggle"]}},"required":["binding_id","snapshot_id","ref","pattern"],"additionalProperties":false}',
     'MEDIUM', TRUE, '["uia_invoke"]', 15, TRUE)
ON CONFLICT (code) DO NOTHING;
