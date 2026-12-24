-- Preview has no apply/execute endpoint and grants no mutation permission.
INSERT INTO tools(id,code,name,description,input_schema,risk_level,enabled,required_permissions,timeout_seconds,default_always_ask)
VALUES ('a0e1d550-0000-4000-8000-000000000046','file_preview','Xem trước thay đổi tệp','Read-only bounded rename/delete manifest; no execution.',
'{"type":"object","properties":{"root":{"type":"string","pattern":"DOCUMENTS|DOWNLOADS|DESKTOP|CUSTOM_[A-Z0-9_]{1,20}"},"changes":{"type":"string","maxLength":800}},"required":["root","changes"],"additionalProperties":false}','LOW',TRUE,'["file_preview"]',15,FALSE);
