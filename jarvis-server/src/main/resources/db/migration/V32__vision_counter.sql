-- Opt-in fixture. No implicit permission and no persistent approval.
INSERT INTO tools (id, code, name, description, input_schema, risk_level, enabled, required_permissions, timeout_seconds, default_always_ask)
VALUES ('2dc7fe19-9ff8-44ae-a44a-bfce04917d32','vision_counter','NEXA vision counter',
'Open or increment the private NEXA test counter only. Separate manual approvals.',
'{"type":"object","properties":{"action":{"type":"string","enum":["open","increment"]},"session":{"type":"string","pattern":"^[a-f0-9]{32}$"}},"required":["action"],"additionalProperties":false}','HIGH',TRUE,'["vision_counter"]',15,FALSE);
