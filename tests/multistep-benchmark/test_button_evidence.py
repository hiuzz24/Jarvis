"""Read-only proof for the web receipt. Uses synthetic rows only, never changes a score."""
import json
import unittest

from orb_prepare import HERE, read


def probe_expression():
    source = read(HERE / "orb-web-evidence.sql")
    return source.split("'buttonProbe',", 1)[1].split(",\n 'entryProbe',", 1)[0]


class ButtonProbeContract(unittest.TestCase):
    def test_scope_and_projection(self):
        probe = probe_expression()
        self.assertIn("a.request_id=c.request_id AND a.ordinal<c.ordinal", probe)
        self.assertIn("b.request_id=c.request_id AND b.ordinal<a.ordinal", probe)
        self.assertIn("a.receipt->>'bindingId'=a.arguments->>'binding_id'", probe)
        self.assertIn("c.result#>>'{data,reactionTo,snapshotId}'=a.arguments->>'snapshot_id'", probe)
        self.assertIn("(SELECT count(*) FROM target)=1", probe)
        self.assertNotIn("jsonb_agg", probe)
        self.assertNotIn("jsonb_build_array", probe.split("SELECT jsonb_build_object(", 1)[1])


def check_postgres(query):
    """Pass a read-only executor for a fresh isolated candidate database."""
    def before(row):
        return dict(status="OK", bindingId="b1", snapshotId="s1", refs=[row, dict(k="slider", n="start")])

    def after(*rows):
        return dict(status="OK", bindingId="b2", snapshotId="s2",
                    reactionTo=dict(relation="FOREGROUND", snapshotId="s1"), refs=rows)

    button = dict(r="r1", k="button", n="probe-private-label", p=["invoke"])
    changed = dict(button, r="r2", n="replacement", f=True)
    args = dict(action="click", ref="r1", binding_id="b1", snapshot_id="s1")
    ack = dict(action="click", ref="r1", bindingId="b1", snapshotId="s1",
               status="SENT_UNVERIFIED", targetState="TRACKED")
    slider = dict(k="slider", n="start")
    samples = []

    def add(initial, receipt, current, intervening=False):
        run = len(samples) + 1
        sequence = [
            ("uia_snapshot", {}, initial),
            ("window_input_action", args, receipt),
        ]
        if intervening:
            sequence.append(("window_input_action", dict(action="hotkey"), {}))
        sequence.append(("uia_snapshot", {}, current))
        samples.append([dict(request_id=run, ordinal=i, tool_request_id=i+1, tool_code=code,
                             arguments=params, result=dict(data=value))
                        for i, (code, params, value) in enumerate(sequence)])

    original = before(button)
    updated = after(changed, dict(slider, n="updated"))
    add(original, ack, updated)
    add(original, ack, after(dict(button, f=True), slider))
    add(original, ack, after(slider, changed, changed))
    add(original, ack, dict(updated, reactionTo=dict(relation="FOREGROUND", snapshotId="stale")))
    add(original, dict(ack, bindingId="other"), updated)
    add(dict(original, refs=[button, button]), ack, updated)
    add(original, ack, updated, intervening=True)
    add(original, dict(ack, status="REFUSED"), updated)
    add(original, ack, dict(updated, snapshotId="s1"))
    add(before(dict(button, k="edit")), ack, updated)
    add(original, ack, dict(updated, refs=None))
    add(original, ack, dict(updated, reactionTo=dict(relation="BACKGROUND", snapshotId="s1")))
    add(original, ack, after(slider))
    add(original, ack, after())
    add(original, ack, after(dict(changed, n=" "), slider))
    add(original, ack, after(dict(changed, consequence="removed"), slider))
    encoded = json.dumps([call for steps in samples for call in steps])
    assert "'" not in encoded
    sql = f"""BEGIN READ ONLY;
    WITH loop_calls AS (
        SELECT * FROM jsonb_to_recordset('{encoded}'::jsonb)
          AS x(request_id int, ordinal int, tool_request_id int, tool_code text, arguments jsonb, result jsonb)
    )
    SELECT jsonb_build_object('probe',{probe_expression()})
      FROM loop_calls c WHERE c.tool_code='uia_snapshot' AND c.ordinal>0 ORDER BY c.request_id;
    ROLLBACK;"""
    rows = [r["probe"] for r in query(sql)]
    assert len(rows) == len(samples)
    assert rows[0] == dict(clickStep=1, previousMatches=1, currentMatches=0, focusedButtons=1,
                           slotFocused=True, slotNameChanged=True, slotSamePatterns=True, slotSameConsequence=True,
                           slotNamedPair=True, otherDifferences=1)
    assert rows[1] == dict(rows[0], currentMatches=1, slotNameChanged=False, otherDifferences=0)
    assert rows[2] == dict(rows[0], focusedButtons=2, slotFocused=False, slotNameChanged=None,
                           slotSamePatterns=None, slotSameConsequence=None,
                           slotNamedPair=None, otherDifferences=2)
    assert all(row is None for row in rows[3:12])
    assert rows[12] == rows[13] == dict(rows[0], focusedButtons=0, slotFocused=False,
                                       slotNameChanged=None, slotSamePatterns=None,
                                       slotSameConsequence=None, slotNamedPair=None)
    assert rows[14] == dict(rows[0], otherDifferences=0, slotNamedPair=False)
    assert rows[15] == dict(rows[0], otherDifferences=0, slotSameConsequence=False)
    assert "probe-private-label" not in json.dumps(rows)
    return len(samples)
