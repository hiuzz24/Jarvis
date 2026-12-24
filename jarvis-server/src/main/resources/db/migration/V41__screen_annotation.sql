-- Screen Annotation / Click-Through Overlay bound to verified UIA snapshot (LOW risk, visual guidance only).
INSERT INTO tools (id, code, name, description, input_schema, risk_level, enabled, required_permissions, timeout_seconds, default_always_ask)
VALUES
    ('28e3ee75-f379-4a8d-8cf7-000000000710', 'screen_annotate', 'screen annotation overlay',
     'Draw or clear a click-through, non-activating visual highlight box, directional arrow, or numbered NEXA callout badge over a verified control (u1..u40) or bound window from uia_snapshot. Visual guidance only; never clicks, types, or exposes secrets.',
     '{"type":"object","properties":{"action":{"type":"string","enum":["show","clear"]},"binding_id":{"type":"string","maxLength":24,"pattern":"^win_[0-9a-f]{16}$"},"snapshot_id":{"type":"string","maxLength":24,"pattern":"^uia_[0-9a-f]{16}$"},"ref":{"type":"string","maxLength":6,"pattern":"^(?:window|u[1-9][0-9]?)$"},"style":{"type":"string","enum":["box","arrow","callout"]},"color":{"type":"string","enum":["cyan","amber","emerald","rose"]},"label":{"type":"string","maxLength":120},"step":{"type":"integer","minimum":0,"maximum":9},"duration_seconds":{"type":"integer","minimum":2,"maximum":30}},"required":["action","binding_id","snapshot_id","ref","style","color","label","step","duration_seconds"],"additionalProperties":false}',
     'LOW', TRUE, '["screen_annotate"]', 15, TRUE)
ON CONFLICT (code) DO NOTHING;
