-- Phase 10: Read-only window vision fallback via Large Payload Channel & DeepSeek Vision (HIGH risk, always requires Owner approval).
INSERT INTO tools (id, code, name, description, input_schema, risk_level, enabled, required_permissions, timeout_seconds, default_always_ask)
VALUES
    ('28e3ee75-f379-4a8d-8cf7-000000000708', 'window_vision_read', 'read desktop window visually',
     'Read-only visual fallback for an unambiguous non-browser desktop window when UIA cannot inspect controls. Uploads JPEG via the Large Payload Channel and always requires explicit Owner approval.',
     '{"type":"object","properties":{"app":{"type":"string","maxLength":60},"question":{"type":"string","maxLength":300},"payload_ref":{"type":"string","maxLength":40,"pattern":"^pl_[0-9a-f]{32}$"}},"required":["app","question"],"additionalProperties":false}',
     'HIGH', TRUE, '["window_vision_read"]', 20, TRUE)
ON CONFLICT (code) DO NOTHING;
