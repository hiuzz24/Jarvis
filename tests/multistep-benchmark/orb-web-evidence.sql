BEGIN READ ONLY;
WITH runs AS (
 SELECT a.id,a.status,a.error_code,a.created_at,a.updated_at,r.state AS loop_state,r.model_requests,
 coalesce(r.repair_fingerprints ? 'BRIEF_SENTENCE_REWRITE',false) AS brief_repair,
 r.prompt_version,r.schema_version,
 (r.tools ? 'open_application') AS app_launch_offered,
 (r.tools ? 'browser_open_in') AS browser_launch_offered,
 (r.tools <@ '["uia_snapshot","window_input_action","window_vision_read","screen_annotate"]'::jsonb) AS window_tools_only,
 (SELECT count(*) FROM ai_usage u WHERE u.request_id=a.id) AS reservations,
 (SELECT count(*) FROM ai_usage u WHERE u.request_id=a.id AND u.input_tokens IS NOT NULL) AS metered,
 (SELECT sum(u.input_tokens) FROM ai_usage u WHERE u.request_id=a.id) AS input_tokens,
 (SELECT sum(u.output_tokens) FROM ai_usage u WHERE u.request_id=a.id) AS output_tokens,
 (SELECT max(u.created_at) FROM ai_usage u WHERE u.request_id=a.id) AS last_reserved,
 (SELECT length(p.brief) FROM reply_presentations p WHERE p.request_id=a.id) AS brief_chars
 FROM ai_requests a LEFT JOIN loop_runs r ON r.request_id=a.id ORDER BY a.created_at DESC LIMIT 6
)
SELECT jsonb_build_object('run',to_jsonb(runs),'steps',(
 SELECT jsonb_agg(jsonb_build_object(
 'n',c.ordinal,'tool',c.tool_code,'action',c.arguments->>'action',
 'observedLink',CASE WHEN c.arguments->>'action'='click' THEN c.arguments->>'link_kind' END,
 'scopeKind',CASE WHEN c.arguments->>'action'='click' THEN t.arguments::jsonb->>'link_policy' END,
 'matchedTransition',c.result::jsonb ? 'matchedLinkHostHash',
 'firstMatchingTextStep',CASE WHEN c.arguments->>'action' IN ('type','type_and_submit') THEN
 (SELECT min(z.ordinal) FROM loop_calls z WHERE z.request_id=c.request_id AND z.ordinal<=c.ordinal AND z.tool_code=c.tool_code
  AND trim(z.arguments->>'text')=trim(c.arguments->>'text')) END,
 'shortcut',CASE WHEN c.arguments->>'action'='hotkey' AND lower(coalesce(c.arguments->>'text',c.arguments->>'hotkey',c.arguments->>'chord',c.arguments->>'keys',''))
 IN ('ctrl+l','alt+d','ctrl+f','esc','escape','enter','ctrl+a','ctrl+c','ctrl+v','ctrl+t','ctrl+w','tab','f6','backspace','left','right','arrowleft','arrowright','space','k','j','l','home','end')
 THEN lower(coalesce(c.arguments->>'text',c.arguments->>'hotkey',c.arguments->>'chord',c.arguments->>'keys')) END,
 'inputLength',CASE WHEN c.arguments->>'action'IN ('type','type_and_submit') THEN length(c.arguments->>'text') END,
 'textRows',CASE WHEN jsonb_typeof(c.result->'data'->'texts')='array' THEN jsonb_array_length(c.result->'data'->'texts') END,
 'sameViewAs',CASE WHEN c.tool_code='uia_snapshot' AND length(c.result->'data'->>'title')>0 THEN
 (SELECT min(k.ordinal) FROM loop_calls k WHERE k.request_id=c.request_id AND k.ordinal<=c.ordinal
   AND k.tool_code=c.tool_code AND k.result->'data'->>'app'=c.result->'data'->>'app'
   AND k.result->'data'->>'title'=c.result->'data'->>'title'
   AND coalesce(k.result->'data'->>'pageHostHash','')=coalesce(c.result->'data'->>'pageHostHash','')) END,
 'uiStatus',c.result->'data'->>'status',
 'citationRequested',COALESCE(c.arguments->>'citation_for','')<>'',
 'sourceRefPresent',c.result ? 'sourceRef',
 'sourceUnavailable',c.result->'sourceUnavailable',
 'rawCitationInReceipt',COALESCE(e.output ? 'localCitation' OR c.result->'data' ? 'localCitation',false),
 'topicMarker',CASE WHEN c.tool_code='uia_snapshot' THEN (c.result->'data'->>'title') ~* '(Blender|paper (airplane|plane)|máy bay giấy|origami|louvre)' END,
 'lessonMarker',CASE WHEN c.tool_code='uia_snapshot' THEN (c.result->'data'->>'title') ~* '(tutorial|beginner|bài học|hướng dẫn|mới bắt đầu)' END,
 'exactClockRows',CASE WHEN c.tool_code='uia_snapshot' THEN
      (SELECT jsonb_agg(trim(s)) FROM jsonb_array_elements_text(
         CASE WHEN jsonb_typeof(c.result#>'{data,texts}')='array' THEN c.result#>'{data,texts}'
          ELSE '[]'::jsonb END) q(s)
       WHERE trim(s) ~ '^(?:[0-9]{1,3}:)?[0-5]?[0-9]:[0-5][0-9][[:space:]]*/[[:space:]]*(?:[0-9]{1,3}:)?[0-5]?[0-9]:[0-5][0-9]$') END,
 'visibleTimeTokens',CASE WHEN c.tool_code IN ('uia_snapshot','window_vision_read') THEN
      (SELECT json_agg(DISTINCT m[1]) FROM regexp_matches((c.result->'data')::text,
       '(?<![0-9:])((?:[0-9]{1,3}:)?[0-5]?[0-9]:[0-5][0-9])(?![0-9:])','g') m) END,
 'timeRead',CASE WHEN c.tool_code IN ('uia_snapshot','window_vision_read') THEN
     (SELECT json_agg(DISTINCT j[1]) FROM regexp_matches((c.result->'data')::text,
     '(([01]?[0-9]|2[0-3]):[0-5][0-9](?::[0-5][0-9])?)','g') j) END,
 'loginRequired',CASE WHEN c.tool_code IN ('uia_snapshot','window_vision_read') THEN (c.result->'data')::text ~* '(sign in to like|đăng nhập để thích|đăng nhập để đánh giá|like this video[?]|bạn thích video này)' END,
 'serverHostBound',CASE WHEN c.tool_code='window_input_action'
       THEN coalesce((t.arguments::jsonb->>'expected_host_hash') ~ '^[a-f0-9]{64}$',false) END,
 'matchesPriorHost',CASE WHEN c.tool_code='window_input_action' AND t.arguments::jsonb ? 'expected_host_hash' THEN
   (SELECT z.result->'data'->>'pageHostHash'=t.arguments::jsonb->>'expected_host_hash'
       FROM loop_calls z WHERE z.request_id=c.request_id AND z.ordinal<c.ordinal
       AND z.tool_code='uia_snapshot' AND z.result->>'status'='verified'
       AND z.result->'data'->>'bindingId'=c.arguments->>'binding_id'
       AND z.result->'data'->>'snapshotId'=c.arguments->>'snapshot_id' ORDER BY z.ordinal DESC LIMIT 1) END,
 'sourceHint',c.result ? 'sourceHint',
 'sliders',(SELECT jsonb_agg(jsonb_build_array(j->'min',j->'max',j->'value')) FROM jsonb_array_elements(
    CASE WHEN jsonb_typeof(c.result->'data'->'sliders')='array' THEN c.result->'data'->'sliders' ELSE '[]'::jsonb END) j),
 'likeTarget',CASE WHEN c.arguments->>'action' IN ('click','double_click') THEN
  (SELECT x->>'n' ~* '^(I like this|Like this|Like( |$)|Thích( |$)|Tôi thích|thích video)' FROM loop_calls z CROSS JOIN LATERAL jsonb_array_elements(
      CASE WHEN jsonb_typeof(z.result->'data'->'refs')='array' THEN z.result->'data'->'refs' ELSE '[]'::jsonb END) x
      WHERE z.request_id=c.request_id AND z.ordinal<c.ordinal AND z.tool_code='uia_snapshot'
      AND z.result->'data'->>'bindingId'=c.arguments->>'binding_id' AND z.result->'data'->>'snapshotId'=c.arguments->>'snapshot_id'
      AND x->>'r'=c.arguments->>'ref' ORDER BY z.ordinal DESC LIMIT 1) END,
 'versions',(SELECT json_agg(DISTINCT m[1]) FROM regexp_matches((c.result->'data'->'texts')::text, '(3[.][0-9]{1,2}[.][0-9]{1,3}(?:(?:a|b|rc)[0-9]+)?)','ig') m),
 'requestedScope',CASE WHEN c.tool_code='window_vision_read' THEN CASE
     WHEN upper(c.arguments->>'app') IN ('DESKTOP','DESKTOP_SHELL') THEN 'DESKTOP'
     WHEN EXISTS (SELECT 1 FROM loop_calls a WHERE a.request_id=c.request_id AND a.ordinal<c.ordinal AND a.tool_code='uia_snapshot'
              AND (lower(a.arguments->>'app')=lower(c.arguments->>'app') OR lower(a.result->'data'->>'app')=lower(c.arguments->>'app'))) THEN 'PREVIOUS_APP'
     ELSE 'OTHER' END END,
 'matchesLastApp',CASE WHEN c.tool_code='window_vision_read' THEN
    (SELECT lower(e.output->>'app')=lower(a.result->'data'->>'app') AND a.result->'data'->>'title'=e.output->>'title'
    FROM loop_calls a WHERE a.request_id=c.request_id AND a.ordinal<c.ordinal AND a.tool_code='uia_snapshot'
    AND a.result->'data'->>'status'='OK' ORDER BY a.ordinal DESC LIMIT 1) END,
 'imageSize',CASE WHEN c.tool_code='window_vision_read' AND e.output->>'status'='CAPTURED' THEN
    jsonb_build_array(e.output->'width',e.output->'height') END,
 'askedAddress',CASE WHEN c.tool_code='window_vision_read' THEN c.arguments->>'question' ~* '(url|địa chỉ|address|đường dẫn|link)' END,
 'visibleVideoRefs',CASE WHEN c.tool_code IN ('uia_snapshot','window_vision_read') THEN
     (SELECT json_agg(DISTINCT j[1]) FROM regexp_matches((c.result->'data')::text,
      '(?:youtube[.]com/(?:watch[?]v=|live/)|youtu[.]be/)([a-zA-Z0-9_-]{11})','ig') j) END,
 'copyShortcut',CASE WHEN c.arguments->>'action'='hotkey' THEN lower(c.arguments->>'text')='ctrl+c' END,
 'sourceDateVisible',CASE WHEN c.tool_code IN ('uia_snapshot','window_vision_read') THEN
      (c.result->'data')::text ~* '([0-9]{1,2}[./-][0-9]{1,2}[./-][12][09][0-9]{2}|[12][09][0-9]{2}[./-][0-9]{1,2}[./-][0-9]{1,2}|[0-9]{1,2} (thg|tháng) [0-9]{1,2}( năm|,)? [12][09][0-9]{2})' END,
 'typedStatus',e.output->>'typedStatus','submitStatus',e.output->>'submitStatus',
 'schemeCount',CASE WHEN c.arguments->>'action'='type_and_submit' THEN regexp_count(lower(c.arguments->>'text'),'https?://') END,
 'result',c.result->>'code','status',c.result->>'status',
 'observationUnchanged',c.result->>'observationUnchanged','validationPath',c.result->>'path','nextObservation',c.result->>'nextObservation',
 'error',t.error_code,'request',t.id,'dispatchedAt',e.dispatched_at,'acceptedAt',e.accepted_at,'finishedAt',e.finished_at) || jsonb_build_object(
 'createdAt',t.created_at,
 'exactOwnerUrlToken',CASE WHEN c.arguments->>'action' IN ('type','type_and_submit')
    AND c.arguments->>'text' ~* '^https?://[^[:space:]]+$' THEN EXISTS (
    SELECT 1 FROM messages m, LATERAL regexp_split_to_table(m.content, '[[:space:]]+') AS part(token)
    WHERE m.request_id=c.request_id AND m.kind='USER'
    AND part.token COLLATE "C" = (c.arguments->>'text') COLLATE "C") END,
 'selectorProbe',CASE WHEN c.tool_code='uia_snapshot' THEN (
   SELECT jsonb_build_object(
     'length',length(sel),
     'spaced',sel ~ '[[:space:]]',
     'dash',sel ~ '[-–—]',
     'exeSuffix',right(sel,4)='.exe',
     'choice',sel ~ ' #[0-9]+$',
     'sameAsFirst',sel=lower(trim((SELECT z.arguments->>'app' FROM loop_calls z
       WHERE z.request_id=c.request_id AND z.tool_code='uia_snapshot' ORDER BY z.ordinal LIMIT 1))),
     'sameAtAgent',sel=lower(trim(t.arguments::jsonb->>'app')),
     'hadHint',e.output::jsonb ? 'foreground',
     'checkedAt',n.ordinal,
     'stemEq',nullif(trim(regexp_replace(sel,'[.]exe$','')),'')=nullif(trim(regexp_replace(n.app,'[.]exe$','')),''),
     'substring',position(nullif(sel,'') IN nullif(n.title,''))>0,
     'spaceSubstring',position(nullif(regexp_replace(sel,' +',' ','g'),'')
        IN nullif(regexp_replace(n.title,' +',' ','g'),''))>0,
     'allTokens',CASE WHEN coalesce(sel,'')<>'' AND coalesce(n.title,'')<>'' THEN NOT EXISTS (
       SELECT 1 FROM regexp_split_to_table(sel,'[[:space:]]+') a(token)
        WHERE position(a.token in n.title)=0) END,
     'hasTitle',length(n.title)>0)
   FROM (SELECT lower(trim(c.arguments->>'app')) AS sel) f
   LEFT JOIN LATERAL (SELECT z.ordinal,lower(z.result#>>'{data,app}') app,
       lower(z.result#>>'{data,title}') title
       FROM loop_calls z WHERE z.request_id=c.request_id AND z.tool_code='uia_snapshot'
       AND z.result#>>'{data,status}'='OK' AND z.ordinal>=c.ordinal ORDER BY z.ordinal LIMIT 1) n ON true
 ) END,
 'frameQuestion',CASE WHEN c.tool_code='window_vision_read'
  THEN coalesce(c.arguments->>'question','') ~* '(khung hình|fr[a]me|mô tả|miêu tả|hiển thị|trên màn hình|what is|can you see|describe|what.*shown)' END,
 'frameObservation',CASE WHEN c.tool_code='window_vision_read' AND e.output->>'status'='CAPTURED'
   THEN json_build_object('accepted',c.result->>'status','finish',e.finished_at,'hasRead',c.result::jsonb ? 'data') END,
 'publicFactMarkers',CASE WHEN c.tool_code IN ('uia_snapshot','window_vision_read')
   THEN jsonb_build_object('connector',(c.result->'data')::text ~* 'USB([ -]?C)?',
    'power',(c.result->'data')::text ~* '(power supply|nguồn|[0-9]+[ ]?[VAW](?: |[,.\)"]|$))',
    'ports',(c.result->'data')::text ~* '(ports?|cổng)',
    'oldModel',(c.result->'data')::text ~* 'Pi[ ]?4[ ]+Model B',
    'newModel',(c.result->'data')::text ~* 'Pi[ ]?5') END,
 'observationMs',CASE WHEN c.tool_code='window_vision_read' THEN c.arguments->'observe_ms' END,
 'treeMeta',CASE WHEN c.tool_code='uia_snapshot' AND c.result#>>'{data,status}'='OK' THEN
    (SELECT jsonb_build_object('refs',count(*),
       'editable',count(*) FILTER (WHERE j->>'k' IN ('edit','combo')),
       'pageEditors',count(*) FILTER (WHERE j->'inDocument'='true'::jsonb),
       'focusOnPageEditor',bool_or(j->'f'='true'::jsonb AND j->'inDocument'='true'::jsonb),
       'scrollCandidates',jsonb_agg(jsonb_build_object('kind',j->'k','ref',j->'r','focused',j->'f','scroll',j->'scroll',
          'named',trim(coalesce(j->>'n',''))<>'')) FILTER (WHERE j ? 'scroll'),
       'focused',jsonb_agg(j->>'k') FILTER (WHERE j->'f'='true'::jsonb),
       'truncated',c.result#>'{data,truncated}','offset',c.result#>'{data,offset}')
       FROM jsonb_array_elements(CASE WHEN jsonb_typeof(c.result#>'{data,refs}')='array'
         THEN c.result#>'{data,refs}' ELSE '[]'::jsonb END) j) END,
 'noBoundsCount',CASE WHEN c.tool_code='uia_snapshot' THEN
      (SELECT count(*) FROM jsonb_array_elements(CASE WHEN jsonb_typeof(c.result#>'{data,refs}')='array'
        THEN c.result#>'{data,refs}' ELSE '[]'::jsonb END) j WHERE j->'noBounds'='true'::jsonb) END,
 'pointerObservation',CASE WHEN c.tool_code='window_input_action' THEN
      (SELECT jsonb_build_object('kind',j->'k','noBounds',j->'noBounds','focused',j->'f','expanded',j->'expanded','inDocument',j->'inDocument')
       FROM loop_calls a CROSS JOIN LATERAL jsonb_array_elements(CASE WHEN jsonb_typeof(a.result#>'{data,refs}')='array'
        THEN a.result#>'{data,refs}' ELSE '[]'::jsonb END) j
       WHERE a.request_id=c.request_id AND a.ordinal<c.ordinal AND a.tool_code='uia_snapshot'
         AND a.result#>>'{data,status}'='OK' AND a.result#>>'{data,bindingId}'=c.arguments->>'binding_id'
         AND a.result#>>'{data,snapshotId}'=c.arguments->>'snapshot_id' AND j->>'r'=c.arguments->>'ref'
       ORDER BY a.ordinal DESC LIMIT 1) END,
 -- The device arguments intentionally omit goal_check. Mirror LoopStore.firstGoal for the
 -- initial proposal only. A declaration is not validation or proof of task completion.
 'goalDeclared',CASE WHEN c.tool_code IN ('uia_snapshot','window_vision_read','open_application','browser_open_in')
    AND NOT EXISTS (SELECT 1 FROM loop_calls p WHERE p.request_id=c.request_id AND p.ordinal<c.ordinal)
    THEN coalesce((SELECT jsonb_typeof(m.tool_calls->0->'arguments'->'goal_check')='string'
        AND trim(m.tool_calls->0->'arguments'->>'goal_check')<>''
      FROM loop_messages m WHERE m.request_id=c.request_id AND m.role='assistant'
        AND m.tool_calls->0->>'id'=c.tool_call_id
      ORDER BY m.ordinal DESC LIMIT 1),false)
    ELSE false END,
 'imagePoint',CASE WHEN c.tool_code='window_input_action' THEN coalesce(jsonb_typeof(c.arguments->'x')='number' AND jsonb_typeof(c.arguments->'y')='number',false) END,
 'blockedAttempts',c.result->'blockedAttempts',
 'requestedOffset',c.arguments->'offset','requestedLimit',c.arguments->'limit',
 'sameTreeAsPrevious',CASE WHEN c.tool_code='uia_snapshot' AND c.result#>>'{data,status}'='OK' THEN
 (SELECT ((a.result->'data')-'snapshotId'-'bindingId')=((c.result->'data')-'snapshotId'-'bindingId')
    FROM loop_calls a WHERE a.request_id=c.request_id AND a.ordinal<c.ordinal
    AND a.tool_code='uia_snapshot' AND a.result#>>'{data,status}'='OK' ORDER BY a.ordinal DESC LIMIT 1) END,
 'sameSelectorAsPrevious',CASE WHEN c.tool_code IN ('uia_snapshot','window_vision_read') THEN
 (SELECT a.arguments->>'app'=c.arguments->>'app'
    FROM loop_calls a WHERE a.request_id=c.request_id AND a.ordinal<c.ordinal
    AND a.tool_code='uia_snapshot' AND a.result#>>'{data,status}'='OK' ORDER BY a.ordinal DESC LIMIT 1) END,
 'transition',c.result->>'transition','requiresObservation',c.result->'requiresObservation',
 'targetState',e.output->>'targetState','relation',c.result#>>'{data,reactionTo,relation}',
 'attempt',c.result#>'{adjustment,attempt}','intent',c.result#>'{adjustment,intent}',
 'measurement',c.result->'measurement','unavailable',c.result->'measurementUnavailable',
 'stableSamples',c.result->'unchangedSamplesMs',
 'explicitStates',(SELECT jsonb_agg(jsonb_build_object('ref',j->>'r','toggled',j->'toggled','selected',j->'selected','expanded',j->'expanded')) FROM jsonb_array_elements(
      CASE WHEN jsonb_typeof(c.result#>'{data,refs}')='array' THEN c.result#>'{data,refs}' ELSE '[]'::jsonb END) j WHERE (j ? 'toggled' OR j ? 'selected' OR j ? 'expanded')),
 'agentStatus',e.output->>'status','reason',e.output->>'reason','role',e.output->>'surfaceRole','focus',e.output->>'focus',
 'scroll',(SELECT jsonb_agg(x->'scroll') FROM jsonb_array_elements(CASE jsonb_typeof(e.output->'refs') WHEN 'array' THEN e.output->'refs' ELSE '[]'::jsonb END) x WHERE x ? 'scroll')
 ) || jsonb_build_object(
 'editorEvidence',CASE WHEN c.tool_code='uia_snapshot' AND c.result#>>'{data,reactionTo,editorChange}'
      IN ('SELECTION_REQUIRED','EMPTY_TO_EXACT','FOCUS_ENTERED') THEN c.result#>>'{data,reactionTo,editorChange}' END,
 'reportedEffect',CASE WHEN c.tool_code='window_input_action' AND e.output->>'effectOccurred' IN ('true','false')
      THEN (e.output->>'effectOccurred')='true' END,
 -- Compare the clicked button with subsequent UIA reads. Only counts and flags leave SQL.
 -- A matching name or slot is not evidence of runtime identity and never determines the score.
 'buttonProbe',CASE WHEN c.tool_code='uia_snapshot' AND c.result#>>'{data,status}'='OK'
    AND jsonb_typeof(c.result#>'{data,refs}')='array' THEN (
   WITH attempt AS (
     SELECT a.ordinal,a.arguments,a.result->'data' AS receipt
       FROM loop_calls a WHERE a.request_id=c.request_id AND a.ordinal<c.ordinal
       AND a.tool_code IN ('window_input_action','open_application','browser_open_in')
       AND a.tool_request_id IS NOT NULL ORDER BY a.ordinal DESC LIMIT 1
   ), target AS (
     SELECT a.ordinal,b.result#>'{data,refs}' AS original,j.rowdata AS item,j.slot
       FROM attempt a JOIN loop_calls b ON b.request_id=c.request_id AND b.ordinal<a.ordinal
       CROSS JOIN LATERAL jsonb_array_elements(CASE WHEN jsonb_typeof(b.result#>'{data,refs}')='array'
         THEN b.result#>'{data,refs}' ELSE '[]'::jsonb END) WITH ORDINALITY j(rowdata,slot)
       WHERE b.tool_code='uia_snapshot' AND b.result#>>'{data,status}'='OK'
         AND a.arguments->>'action'='click' AND a.receipt->>'action'='click'
         AND a.receipt->>'status' IN ('SENT_UNVERIFIED','VERIFIED') AND a.receipt->>'targetState'='TRACKED'
         AND a.receipt->>'bindingId'=a.arguments->>'binding_id'
         AND a.receipt->>'snapshotId'=a.arguments->>'snapshot_id'
         AND a.receipt->>'ref'=a.arguments->>'ref'
         AND b.result#>>'{data,bindingId}'=a.arguments->>'binding_id'
         AND b.result#>>'{data,snapshotId}'=a.arguments->>'snapshot_id'
         AND j.rowdata->>'r'=a.arguments->>'ref'
         AND c.result#>>'{data,reactionTo,snapshotId}'=a.arguments->>'snapshot_id'
         AND c.result#>>'{data,reactionTo,relation}'='FOREGROUND'
         AND c.result#>>'{data,snapshotId}'<>a.arguments->>'snapshot_id'
   ), positions AS (
     SELECT t.ordinal,t.slot,t.item,o.lhs,o.rhs,o.pos FROM target t
       CROSS JOIN LATERAL ROWS FROM (jsonb_array_elements(t.original),
         jsonb_array_elements(c.result#>'{data,refs}')) WITH ORDINALITY o(lhs,rhs,pos)
       WHERE t.item->>'k'='button' AND (SELECT count(*) FROM target)=1
   )
   SELECT jsonb_build_object(
     'clickStep',ordinal,
     'previousMatches',count(*) FILTER (WHERE lhs->'k'=item->'k' AND lhs->'n'=item->'n'),
     'currentMatches',count(*) FILTER (WHERE rhs->'k'=item->'k' AND rhs->'n'=item->'n'),
     'focusedButtons',count(*) FILTER (WHERE rhs->>'k'='button' AND rhs->'f'='true'::jsonb),
     'slotFocused',bool_or(coalesce(rhs->>'k'='button' AND rhs->'f'='true'::jsonb,false)) FILTER (WHERE pos=slot),
     'slotNameChanged',bool_or(rhs->'n' IS DISTINCT FROM item->'n') FILTER (WHERE pos=slot AND rhs->>'k'='button'),
     'slotSamePatterns',bool_or(rhs->'p' IS NOT DISTINCT FROM item->'p') FILTER (WHERE pos=slot AND rhs->>'k'='button'),
     'slotSameConsequence',bool_or(rhs->'consequence' IS NOT DISTINCT FROM item->'consequence')
       FILTER (WHERE pos=slot AND rhs->>'k'='button'),
     'slotNamedPair',bool_or(coalesce(btrim(rhs->>'n')<>'',false) AND coalesce(btrim(item->>'n')<>'',false))
       FILTER (WHERE pos=slot AND rhs->>'k'='button'),
     'otherDifferences',count(*) FILTER (WHERE pos<>slot AND (lhs IS NULL OR rhs IS NULL OR
       (lhs->'k',lhs->'n',lhs->'p') IS DISTINCT FROM (rhs->'k',rhs->'n',rhs->'p'))))
   FROM positions GROUP BY ordinal
 ) END,
 'entryProbe',CASE WHEN c.tool_code='window_input_action' AND c.arguments->>'action' IN ('type','type_and_submit') THEN
   jsonb_build_object(
     'explicitNullX',coalesce(c.arguments->'x'='null'::jsonb,false),
     'explicitNullY',coalesce(c.arguments->'y'='null'::jsonb,false),
     'focusGuard',t.arguments::jsonb->>'editor_guard' IN ('FOCUS','FOCUS_DOCUMENT'),
     'documentGuard',t.arguments::jsonb->>'editor_guard' IN ('DOCUMENT','FOCUS_DOCUMENT'),
     'controlMatches',(SELECT count(*) FROM loop_calls prior
        CROSS JOIN LATERAL jsonb_array_elements(CASE WHEN jsonb_typeof(prior.result#>'{data,refs}')='array'
            THEN prior.result#>'{data,refs}' ELSE '[]'::jsonb END) ref
        WHERE prior.request_id=c.request_id AND prior.ordinal<c.ordinal AND prior.tool_code='uia_snapshot'
          AND prior.result#>>'{data,snapshotId}'=c.arguments->>'snapshot_id'
          AND prior.result#>>'{data,bindingId}'=c.arguments->>'binding_id'
          AND ref->>'r'=c.arguments->>'ref')) END,
 'pageProbe',CASE WHEN c.tool_code='uia_snapshot' AND e.output IS NOT NULL THEN
   jsonb_build_object(
     'agentHostBound',coalesce(e.output->>'pageHostHash' ~ '^[a-f0-9]{64}$',false),
     'agentHasHost',coalesce(length(e.output->>'pageHost')>0,false),
     'agentPublicWeb',coalesce(e.output->>'webSafety' IN ('HTTP','HTTPS'),false),
     'hostRetained',coalesce(c.result#>>'{data,pageHostHash}' ~ '^[a-f0-9]{64}$',false),
     'sameAppAsPriorRead',(SELECT lower(e.output->>'app')=lower(prior.result#>>'{data,app}')
        FROM loop_calls prior WHERE prior.request_id=c.request_id AND prior.ordinal<c.ordinal
         AND prior.tool_code='uia_snapshot' AND prior.result#>>'{data,status}'='OK'
        ORDER BY prior.ordinal DESC LIMIT 1)) END
 ) ORDER BY c.ordinal)
 FROM loop_calls c LEFT JOIN tool_requests t ON c.tool_request_id=t.id LEFT JOIN tool_executions e ON e.request_id=t.id
 WHERE c.request_id=runs.id)) FROM runs;
ROLLBACK;
