-- Local, manual UI Automation. No implicit grant or trusted scope.
INSERT INTO tools (id, code, name, description, input_schema, risk_level, enabled, required_permissions, timeout_seconds, default_always_ask)
VALUES ('28e3ee75-f379-4a8d-8cf7-000000000801','window_assist','Window assist',
'Count visible controls or focus the sole document editor in Notepad or Word.',
'{"type":"object","properties":{"action":{"type":"string","enum":["inspect","focus_editor"]},"query":{"type":"string","enum":["Notepad","Word"]}},"required":["action","query"],"additionalProperties":false}','MEDIUM',TRUE,'["window_assist"]',15,FALSE);
