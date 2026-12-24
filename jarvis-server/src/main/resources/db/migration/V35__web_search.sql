-- Phase 4: Public read-only web_search tool with verified source IDs for native Agent Loop.
INSERT INTO tools (id, code, name, description, input_schema, risk_level, enabled, required_permissions, timeout_seconds, default_always_ask)
VALUES
    ('28e3ee75-f379-4a8d-8cf7-000000000705', 'web_search', 'web search',
     'Search public web sources without cookies or login profile and return bounded verified snippets with source IDs.',
     '{"type":"object","properties":{"query":{"type":"string","maxLength":160},"limit":{"type":"integer","minimum":1,"maximum":5}},"required":["query","limit"],"additionalProperties":false}',
     'LOW', TRUE, '["web_search"]', 15, TRUE);
