-- Extend existing read-only permission; no new root or auto-approval grant.
UPDATE tools SET name='Đọc tệp và bảng dữ liệu',
 description='Read bounded text or CSV/XLSX raw table values inside an authorized root; no formulas, macros or external links.',
 input_schema='{"type":"object","properties":{"root":{"type":"string","pattern":"DOCUMENTS|DOWNLOADS|DESKTOP|CUSTOM_[A-Z0-9_]{1,20}"},"path":{"type":"string","format":"relative-path","maxLength":240},"chunk":{"type":"integer","minimum":0,"maximum":99},"view":{"type":"string","enum":["text","table"]},"sheet":{"type":"integer","minimum":1,"maximum":8}},"required":["root","path"],"additionalProperties":false}' WHERE code='read_text_file';
