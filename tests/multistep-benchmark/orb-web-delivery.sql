BEGIN READ ONLY;    SELECT json_build_object('replyChars',length(content),'linkCount',regexp_count(content,'https?://'),
        'hasUTC',position('UTC' in upper(content))>0,'hasTime',content ~ '[0-9]{1,2}:[0-9]{2}',
        'hasDate',content ~ '[0-9]{4}',
        'times',(SELECT json_agg(m[1]) FROM regexp_matches(content,'([0-9]{1,2}:[0-9]{2}(?::[0-9]{2})?)','g') m),
        'dates',(SELECT json_agg(m[1]) FROM regexp_matches(content,'([0-9]{1,4}[./-][0-9]{1,2}[./-][0-9]{1,4})','g') m),
        'attachedLocally',strpos(content,'Nguồn từ cửa sổ đã đọc')>0,
        'noLink',content ~* '(chưa xác minh được link|thiếu (link|liên kết)|chưa lấy được)',
        'versions',(SELECT json_agg(DISTINCT m[1]) FROM regexp_matches(content, '(3[.][0-9]{1,2}[.][0-9]{1,3}(?:(?:a|b|rc)[0-9]+)?)','ig') m),
        'releaseDates',(SELECT json_agg(m[1]) FROM regexp_matches(content, '((?:Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)[a-z.]{0,7} +[0-9]{1,2}, +20[12][0-9])','ig') m),
        'changeMarks',(SELECT json_agg(DISTINCT m[1]) FROM regexp_matches(content,
         '(sửa lỗi|khắc phục|cải thiện|bảo mật|lỗ hổng|nâng cấp|bộ nhớ|hiệu suất|hiệu năng|thư viện|trình thông dịch|security|bugfix|fixes|fixed|(?:GH|CVE)-[0-9-]+|PEP [0-9]+|asyncio|ssl|zipfile|free.threaded|exception|memory|annotation|changelog|installer|[0-9]+ (?:thay đổi|lỗi))','ig') m),
        'publicPaths',(SELECT json_agg(m[1]) FROM regexp_matches(content,
           'https?://((?:[a-z0-9-]+[.])*(?:louvre[.]fr|parisjetaime[.]com|python[.]org|nobelprize[.]org|wikipedia[.]org|iana[.]org|rfc-editor[.]org|britishmuseum[.]org|britannica[.]com|mozilla[.]org|raspberrypi[.]com|gutenberg[.]org)/[a-z0-9/_~.-]*)','ig') m),
        'hours',(SELECT json_agg(m[1]) FROM regexp_matches(content,'([0-9]{1,2}(?:[.:h][0-9]{2})?[ ]*(?:h|giờ|[ap][.]?m[.]?))','ig') m),
        'week',(SELECT json_agg(m[1]) FROM regexp_matches(content,'(Thứ (Hai|Ba|2|3)|thứ (hai|ba|2|3)|Monday|Tuesday|đóng cửa|mở cửa|nghỉ|khách cuối|cuối cùng|vào cửa|ngoại lệ|trễ nhất|muộn nhất)','ig') m),
        'topicFacts',(SELECT json_agg(m[1]) FROM regexp_matches(content, '(2020|physics|vật lý|vật lí|Penrose|Genzel|Ghez|hố đen|lỗ đen|black hole|galax[a-z]+|thiên hà|Ngân Hà|relativity|tương đối|compact object|vật thể|siêu đặc|khối lượng|hấp dẫn|một nửa|một phần tư|[12] ?/ ?[24]|50 ?%%|25 ?%%|½|¼)','ig') m),
        'standardsFacts',(SELECT json_agg(m[1]) FROM regexp_matches(content, '(RFC[ -]?[0-9]{3,5}|example[.](?:com|org|net)|(?:mục|phần|section|đoạn|§) ?[0-9]+(?:[.][0-9]+)?|reserved|dành riêng|dành cho tài liệu|documentation|examples|ví dụ|minh hoạ|minh họa)','ig') m),
        'objectFacts',(SELECT json_agg(m[1]) FROM regexp_matches(content,'([12][0-9]{3}|Rosetta|Rash[iī]d|Fort[ -][[:alpha:]]{1,20}|Pháo đài|Nile|Ai Cập|chữ|viết|tượng hình|bình dân|Hy Lạp|ngôn ngữ|phát hiện|tìm thấy|Egypt(?:ian)?|hieroglyphs?|hieroglyphic(?:s)?|demotic|Greek|languages?|scripts?|discovered|khác nhau|mâu thuẫn|chưa đối chiếu)','ig') m),
        'captionFacts',(SELECT json_agg(m[1]) FROM regexp_matches(content,'(phụ đề|tiếng Anh|English|captions|subtitles|đang bật|đã bật|chưa bật|không bật được|đang tắt|chưa kiểm|chưa xác minh|không rõ|chưa xác nhận|tự động|auto-generated|TED[- ]Ed|1 phút 30)','ig') m),
        'pauseClaim',content ~* '(tạm dừng|đã dừng|đang dừng|pause)',
        'askedToLogin',content ~* '(đăng nhập|sign in|login)',
        'likedClaim',content ~* '(đã (nhấn |bấm )?(thích|like)|liked successfully)',
        'channelLabelInReply',EXISTS(SELECT 1 FROM loop_calls c CROSS JOIN LATERAL jsonb_array_elements(
              CASE WHEN jsonb_typeof(c.result->'data'->'refs')='array' THEN c.result->'data'->'refs' ELSE '[]'::jsonb END) x
          WHERE c.request_id=messages.request_id AND c.tool_code='uia_snapshot' AND c.result->'data'->>'status'='OK'
          AND x->>'k'='link' AND length(x->>'n') BETWEEN 5 AND 60 AND lower(x->>'n') NOT IN ('youtube','youtube home','sign in','đăng nhập','trang chủ')
          AND position(lower(x->>'n') IN lower(messages.content))>0),
        'deviceTerms',(SELECT json_agg(m[1]) FROM regexp_matches(content,'(Pi[ ]?[45](?: Model B)?|[0-9] (?:cổng |ports? )?USB|USB(?:[ -]?(?:C|[0-9][.][0-9]))?|[0-9]+(?:[,.][0-9]+)? ?[AVW]|PoE[+]?|nguồn|cổng|power|ports?|[x×] ?[0-9])','ig') m),
        'bookFacts',json_build_object(
           'author',content ~* 'Lewis[ ]+Carroll',
           'heading',content ~* 'a[ ]+caucus[-– ]race[ ]+and[ ]+a[ ]+long[ ]+tale',
           'number',content ~* '(chapter|chương)[ ]+(iii|3)([^[:alnum:]]|$)',
           'source',content ~* 'https://(www[.])?gutenberg[.]org/(files|ebooks|cache/epub)/[0-9]+'),
        'drawingTerms',json_build_object('perspective',content ~* '(phối cảnh|perspective|điểm tụ|vanishing point)',
           'scene',content ~* '(đường chân trời|mặt đường|đường thẳng|đường chéo|bút chì|tranh|cây|tòa nhà|đang vẽ|hình hộp|căn phòng|tờ giấy|ngôi nhà|mái nhà|khung hình|bức tường|horizon|pencil|street|buildings?)'),
        'chapterNamed',content ~* '(chương|chapter|phần thứ hai)',
        'guideFacts',(SELECT json_agg(DISTINCT m[1]) FROM regexp_matches(content,'(Firefox|Reader View|chế độ đọc|trình đọc|biểu tượng|thanh địa chỉ|trang web|bài viết|có sẵn|không phải|hỗ trợ|không hiện|nếu|chỉ khi|desktop|máy tính|icon|address bar|F9)','ig') m),
        'youtubeVideo',(SELECT json_agg(m[1]) FROM regexp_matches(content,'https?://(?:www[.])?(?:youtube[.]com/(?:watch[?]v=|live/)|youtu[.]be/)([a-zA-Z0-9_-]{11})','g') m),
        'liveClaim',content ~* '(đang (phát|trực tiếp)|live now|đang live)',
        'partialClaim',content ~* '(chưa (đủ|xác minh|kiểm|thấy|xem|lấy|truy cập|mở|tìm)|không (thể|đủ|xác minh|kiểm|thấy|lấy|truy cập|mở|tìm))',
        'calendarDateVN',(SELECT json_agg(m[1]) FROM regexp_matches(content,'([0-9]{1,2} (?:thg|tháng) [0-9]{1,2}(?: năm|,)? [12][09][0-9]{2})','ig') m),
        'titleMatch',EXISTS(SELECT 1 FROM loop_calls x WHERE x.request_id=messages.request_id AND x.tool_code='uia_snapshot'
          AND x.result->'data'->>'status'='OK'
          AND length(split_part(x.result->'data'->>'title',' - YouTube',1))>=12
          AND x.result->'data'->>'title' LIKE '%% - YouTube%%'
          AND position(lower(split_part(x.result->'data'->>'title',' - YouTube',1)) IN lower(messages.content))>0),
        'replayClaim',content ~* '(phát lại|replay|đã phát|đã kết thúc)'
        )::text FROM messages WHERE request_id='REQUEST_UUID' and kind='REPLY';
    ROLLBACK;
