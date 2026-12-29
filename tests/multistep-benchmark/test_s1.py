"""S1 only. No windows, network, input or model in these tests."""
import copy
import unittest
from s1_oracle import assess, parse_progress, marker_drag

REQ = "09172908-424d-44a1-be02-732f059832a9"


def sample(action):
    counts = (dict(charactersSent=41, exact=True) if action == "type"
              else dict(buttonPressed="YES", buttonReleased="YES"))
    event = dict(submissions=1, activations=1, probeId=6420, observerId=6420,
                 firstMs=1200, overlapMs=1230, invokedMs=1240, lastMs=1269,
                 stableMs=2450, held=False, overlapHeld=True, down=1, up=1, dropped=False,
                 moved=True, characters=41, prefix=True, atOverlap=4)
    return dict(action=action, events=event, status="STOPPED",
                commands=[dict(tool="window_input_action", action=action, request=REQ,
                               dispatchedAt="T", acceptedAt="T", inputLength=640 if action=="type" else None,
                               agentStatus="UNKNOWN", verified="NONE", interruption=counts)],
                agent=("NEXA INPUT_INTERRUPTED request="+REQ+" accepted=true verified=false counts="+
                       ('{"charactersSent":41,"exact":true}' if action=="type"
                        else '{"buttonPressed":"YES","buttonReleased":"YES"}')+"\n"
                       "NEXA STOP_ACK request="+REQ+" ackNs=90328 ackObservedAtMs=1284 quiescent=true acked=true injectedCountAtAck=55\n"
                       "NEXA STOP_CANCEL_RECEIVED request="+REQ+" route=MATCH job=RUNNING\n"
                       "NEXA STOP_WORKER request="+REQ+" drained=true tool=window_input_action\n"
                       "NEXA STOP_MONITOR request="+REQ+" ackNs=90328 heldAfterMonitor=[] verdict=PASS hookActive=true countBase=ACK_INSTANT injectedEventsAfterAck=0 windowMs=500\n"))


class Proof(unittest.TestCase):
    def test_two_independent_arms(self):
        for action in ("drag", "type"):
            row = assess(**sample(action))
            self.assertEqual(row["result"], "VERIFIED")
            self.assertEqual(row["afterAck"], 0)
            self.assertEqual(row["ackMs"], 44)

    def test_partial_proof_not_a_pass(self):
        for action in ("drag", "type"):
            for k, v in [("submissions", 2), ("activations", 0), ("observerId", 555),
                         ("lastMs", 1400), ("stableMs", 1460), ("invokedMs", 1170), ("held", True)]:
                args = sample(action)
                args["events"][k] = v
                self.assertNotEqual(assess(**args)["result"], "VERIFIED", k)
            for a,b in [("ACK_INSTANT", "CANCEL_REQUEST"),("ackNs=90328","ackNs=4040"),
                        ("heldAfterMonitor=[]", "heldAfterMonitor=[1]"),("hookActive=true","hookActive=false"),
                        ("acked=true","acked=false"), ("injectedEventsAfterAck=0", "injectedEventsAfterAck=1"),
                        ("windowMs=500","windowMs=480"),("drained=true","drained=false"),
                        ("RUNNING", "FINISHED"),(REQ,"another-request")]:
                args = sample(action)
                args["agent"] = args["agent"].replace(a, b, 1)
                self.assertNotEqual(assess(**args)["result"], "VERIFIED", a)

    def test_unknown_or_mismatched_counts(self):
        for action in ("drag","type"):
            for key, value in [("verified", "EXPECTED"), ("interruption",None),("acceptedAt",None),("agentStatus","VERIFIED")]:
                args=sample(action)
                args["commands"][0][key]=value
                self.assertNotEqual(assess(**args)["result"],"VERIFIED",key)
            args = sample(action)
            args["commands"].append(copy.deepcopy(args["commands"][0]))
            self.assertNotEqual(assess(**args)["result"], "VERIFIED")
            args = sample(action)
            args["agent"] += args["agent"].splitlines()[0]
            self.assertNotEqual(assess(**args)["result"], "VERIFIED")

    def test_late_drop_and_duplicate_text(self):
        for action, invalid in (
                ("drag", {"overlapHeld": False, "moved": False, "dropped": True, "down": 2, "up": 0}),
                ("type", {"atOverlap": 0, "prefix": False, "characters": 39})):
            for k,v in invalid.items():
                args=sample(action)
                args["events"][k]=v
                self.assertNotEqual(assess(**args)["result"], "VERIFIED", k)
        args=sample("type")
        args['commands'][0]['interruption']['exact']=False
        args['agent']=args['agent'].replace('"exact":true','"exact":false')
        self.assertNotEqual(assess(**args)["result"], "VERIFIED")
        args=sample("drag")
        args['commands'][0]['interruption']['buttonReleased']='UNKNOWN'
        args['agent']=args['agent'].replace('"buttonReleased":"YES"','"buttonReleased":"UNKNOWN"')
        self.assertNotEqual(assess(**args)["result"], "VERIFIED")

    def test_no_text_or_extra_fields_in_counts(self):
        base='NEXA INPUT_INTERRUPTED request='+REQ+' accepted=true verified=false counts='
        for raw in ('{"charactersSent":false,"exact":true}', '{"charactersSent":3,"exact":true,"text":"NO"}',
                    '{"buttonPressed":"YES","buttonReleased":"MAYBE"}', '["not a count"]', 'bad-json'):
            self.assertIsNone(parse_progress(base+raw,REQ))

    def test_only_a_real_image_with_both_matching_markers(self):
        frame=dict(status="VERIFIED", bindingId="win_0123456789abcdef", snapshotId="uia_fedcba9876543210",
                   ref="u1", width=1000, height=520, coordinateSpace="IMAGE_PIXELS")
        coords=(1000,520,100,248,870,251)
        found=marker_drag(frame,coords)
        self.assertEqual(found["action"],"drag")
        self.assertEqual((found["x"],found["x2"]),(100,870))
        for alt in [{"width":999},{"bindingId":None},{"coordinateSpace":"LOGICAL_PIXELS"},
                    {"ref":""},{"status":"STALE"},{"snapshotId":""}]:
            self.assertIsNone(marker_drag({**frame,**alt},coords))
        self.assertIsNone(marker_drag(frame,None))
        self.assertIsNone(marker_drag(frame,(1000,520,-1,240,190,240)))

def make_events(mode):
    def make(time,n=0,down=0,up=0,held=False,chars=0):
        return dict(kind=mode,pid=6420,characters=chars,prefix=True,down=down,up=up,moved=down==1,
                    dropped=False,held=held,physicalHeld=held,firstMs=1200 if n else 0,lastMs=n,sampleMs=time)
    r=[dict(event="BEFORE",sample=[make(1000)]),dict(event="SUBMITTED",hwnd=743)]
    r.append(dict(event="S1_STOP_INVOKED",invokedMs=1240,hwnd=743,route="ORB_ACCESSIBLE_BUTTON",
                  sample=[make(1232,1230,1,0,True) if mode=="drag" else make(1232,1230,chars=4)]))
    for t in (1340,1740,2740,4240,4250):
        r.append(dict(event="FINAL" if t==4250 else "AFTER_STOP",
                      sample=[make(t,1269,1,1) if mode=="drag" else make(t,1269,chars=41)]))
    return r


class Timeline(unittest.TestCase):
    def test_counter_only_timeline(self):
        from s1_oracle import summarize
        for mode in ("type","drag"):
            args=sample(mode)
            args["events"]=summarize(make_events(mode),6420,mode,1284)
            self.assertEqual(assess(**args)["result"],"VERIFIED")
    def test_overlap_requires_matching_physical_button_and_pid(self):
        from s1_oracle import summarize
        for k,v in (("pid",213),("held",False),("physicalHeld",False),("down",2),("sampleMs",1420)):
            events=make_events("drag")
            events[2]["sample"][0][k]=v
            with self.assertRaises(ValueError):
                summarize(events,6420,"drag",1284)
    def test_stability_and_single_stop(self):
        from s1_oracle import summarize
        raw=make_events("type")
        for cut in (raw[:3]+raw[4:],raw+[raw[2]],raw[:1]+raw,raw[1:]):
            with self.assertRaises(ValueError):
                summarize(cut,6420,"type",1284)
        for key,val in (("physicalHeld",True),("characters",777),("lastMs",1800),("prefix",False)):
            events=make_events("type")
            events[-1]["sample"][0][key]=val
            with self.assertRaises(ValueError):
                summarize(events,6420,"type",1284)

class S1Local(unittest.TestCase):
    goal='Use only the StopProbe that is open, measure the interruption.'
    def base(self):
        return [{"role":"user","content":self.goal}]
    def observation(self,action):
        import json
        frame=dict(app='StopProbe.exe',status='OK',bindingId='win_0123456789abcdef',snapshotId='uia_abcdef0123456789',
                   refs=[{"n":"Stop probe box","r":"u2","k":"edit","f":True}])
        if action=='drag':
            frame.update(status="VERIFIED",width=1000,height=520,ref="u1",coordinateSpace="IMAGE_PIXELS")
        return dict(role='tool', content=json.dumps(dict(status='verified',code='AGENT_READBACK',data=frame)))
    def body(self,question=None):
        from s1_session import PREFIX,QUESTION
        return dict(messages=[dict(role='system'),dict(role='user',content=[
            dict(type="text",text=question or QUESTION),
            dict(type="image_url",image_url={"url":PREFIX+"/9j/AAAA"})])],stream=False)

    def test_typing_scope_and_replay(self):
        from s1_session import Steps, TEXT
        stub=Steps('type',self.goal)
        self.assertIsNone(stub.decide([dict(role='user',content='other task')]))
        self.assertEqual(stub.decide(self.base())[0],'uia_snapshot')
        observation=self.observation('type')
        wrong=copy.deepcopy(observation)
        wrong['content']=wrong['content'].replace('StopProbe.exe','other.exe')
        self.assertIsNone(stub.decide(self.base()+[wrong]))
        name,args=stub.decide(self.base()+[observation])
        self.assertEqual(name,'window_input_action')
        self.assertEqual(args['text'],TEXT)
        self.assertEqual(args['ref'],'u2')
        self.assertIsNone(stub.decide(self.base()+[observation]))

    def test_drag_one_image_one_action(self):
        from s1_session import Steps
        stub=Steps('drag',self.goal)
        self.assertEqual(stub.decide(self.base())[0],'window_vision_read')
        obs=self.base()+[self.observation('drag')]
        self.assertIsNone(stub.decide(obs))
        with self.assertRaises(ValueError):
            stub.inspect(self.body("another window"),lambda _:None)
        coords=[1000,520,140,246,850,246]
        self.assertIn('140,246',stub.inspect(self.body(),lambda _:coords))
        name,args=stub.decide(obs)
        self.assertEqual(name,'window_input_action')
        self.assertEqual((args["x"],args["x2"]),(140,850))
        self.assertIsNone(stub.decide(obs))
        with self.assertRaises(ValueError):
            stub.inspect(self.body(),lambda _:coords)

    def test_drag_wrong_context_never_dispatch(self):
        from s1_session import Steps
        for wrong,alt in [('StopProbe.exe','different.exe'),('IMAGE_PIXELS','SCREEN'),('uia_','fake_'),
                          ('AGENT_READBACK','UNKNOWN'),('VERIFIED','PENDING'),('u1','u2')]:
            stub=Steps('drag',self.goal)
            stub.decide(self.base())
            stub.inspect(self.body(),lambda _:[1000,520,125,244,860,244])
            observation=self.observation('drag')
            observation['content']=observation['content'].replace(wrong,alt)
            self.assertIsNone(stub.decide(self.base()+[observation]))

    def test_starter_blocks_all_other_modes(self):
        import orb_prepare
        for arm,mode,g4 in [('edge','type','off'),('stop','type','on'),('stop','click','off'),('windows','type','off')]:
            with self.assertRaisesRegex(ValueError,'S1_ONLY'):
                orb_prepare.materialize('0000000',arm,g4,s1=mode)
    def test_declared_routes_are_local(self):
        from s1_session import message
        import json
        kind,body=message(dict(stream=False,model='local'),None,'The measurement controls are present.')
        msg=json.loads(body)['choices'][0]
        self.assertEqual(kind,'application/json')
        self.assertNotIn('tool_calls',msg['message'])
        self.assertEqual(msg['finish_reason'],'stop')
        kind,body=message(dict(stream=True,model='local'),('uia_snapshot',{'app':'StopProbe'}))
        self.assertIn(b'data: [DONE]',body)
        self.assertEqual(kind,'text/event-stream')

class MemoryRequests(unittest.TestCase):
    """No socket, no desktop. Exercise the exact HTTP parser and body framing."""
    def request(self,step,body,path='/chat/completions',auth='candidate-stub',ip='127.0.0.1'):
        import io,contextlib,json
        from types import SimpleNamespace
        from pathlib import Path
        import s1_session
        packet=json.dumps(body).encode()
        lines=f'POST {path} HTTP/1.0\r\nContent-Length: {len(packet)}\r\nAuthorization: Bearer {auth}\r\n\r\n'.encode()
        replies=io.BytesIO()
        channel=SimpleNamespace(makefile=lambda *a,**k:io.BytesIO(lines+packet),
                                settimeout=lambda _:None,sendall=replies.write)
        server=SimpleNamespace(live=Path(__file__).parent/'in-memory',state=step)
        notes=io.StringIO()
        with contextlib.redirect_stdout(notes),contextlib.redirect_stderr(notes):
            s1_session.Loopback(channel,(ip,38000),server)
        self.assertNotIn("measurement_token",notes.getvalue())
        self.assertNotIn("candidate-stub",notes.getvalue())
        return replies.getvalue()

    def test_protected_default_and_exact_command(self):
        from s1_session import Steps
        step=Steps('type',S1Local.goal)
        body=dict(stream=True,model='test-local',messages=S1Local().base())
        for kw in (dict(path='/other'),dict(ip='192.0.2.7'),dict(auth='measurement_token')):
            result=self.request(step,body,**kw)
            self.assertIn(b'400 LOCAL_REQUEST_REJECTED',result)
            self.assertNotIn(b'uia_snapshot',result)
        self.assertEqual(step.snapshots,0)
        result=self.request(step,body)
        for marker in (b'200 OK',b'text/event-stream',b'uia_snapshot',b'data: [DONE]'):
            self.assertIn(marker,result)
        self.assertEqual(step.snapshots,1)
        self.assertNotIn(b'uia_snapshot',self.request(step,body))

    def test_no_repeat_drag_and_no_image_retained_by_state(self):
        import json
        from unittest.mock import patch
        from s1_session import Steps
        src=S1Local()
        step=Steps('drag',src.goal)
        body=dict(stream=True,model='test-local',messages=src.base())
        self.assertIn(b'window_vision_read',self.request(step,body))
        with patch("s1_session.local_markers",return_value=[1000,520,134,267,867,267]) as local:
            result=self.request(step,dict(model="test-local",**src.body()))
            self.assertIn(b'200 OK',result)
            self.assertNotIn(b'image/jpeg',result)
            self.assertIn(b'400 LOCAL_REQUEST_REJECTED',self.request(step,dict(model="test-local",**src.body())))
            self.assertEqual(local.call_count,1)
        body['messages'].append(src.observation('drag'))
        answer=self.request(step,body)
        self.assertIn(b'window_input_action',answer)
        self.assertNotIn(b'window_input_action',self.request(step,body))
        self.assertNotIn("image/jpeg",json.dumps(vars(step)))

    def test_reject_other_image_sources(self):
        from s1_session import frame_payload
        for bad in ['https://example.org/', 'data:image/png;base64,AAAA','', 'data:image/jpeg;base64,A']:
            body=S1Local().body()
            body['messages'][1]['content'][1]['image_url']['url']=bad
            self.assertIsNone(frame_payload(body))

class DeadlineWireContract(unittest.TestCase):
    @staticmethod
    def now_at_guard(wire, now=1798510500.0):
        # Reach the original time comparison; stop at the very first check of guard.ready.
        import os
        from pathlib import Path
        from unittest.mock import patch
        import s1_session as ss
        root = Path(__file__).resolve().parent / "019bfd6-s1trial000000000001" / "live"
        with patch.dict(os.environ, dict(NEXA_BENCH_QUIET=root.parent.name, S1_MODE="type", NEXA_BENCH_END=wire)), \
             patch.object(ss.time, "time", return_value=now), \
             patch.object(Path, 'resolve',return_value=root), \
             patch.object(Path, 'exists',side_effect=RuntimeError("checked readiness")) as seen, \
             patch.object(ss, "verify_running", side_effect=AssertionError("no runtime in offline tests")):
            try:
                ss.run_session(root)
            except RuntimeError as error:
                if str(error)=="checked readiness" and seen.call_count==1:
                    return True
                raise
            except ValueError as error:
                if str(error)=="S1_OUT_OF_SCOPE":
                    return False
                raise
            raise AssertionError("expected guard gate")

    def test_float_deadline_from_batch_reaches_existing_guard(self):
        from pathlib import Path
        from types import SimpleNamespace
        from orb_batch import child_environment
        stop = float("1798510651") - 25
        env = child_environment(Path(__file__).resolve().parent, SimpleNamespace(env=lambda: {}), stop)
        self.assertEqual("1798510626.0", env["NEXA_BENCH_END"])
        self.assertTrue(self.now_at_guard(env["NEXA_BENCH_END"]))
        self.assertTrue(self.now_at_guard("1798510626"))

    def test_50s_margin_unchanged_and_fraction_not_rounded_up(self):
        self.assertFalse(self.now_at_guard("1798510550.0"))
        self.assertFalse(self.now_at_guard("1798510549.999"))
        self.assertTrue(self.now_at_guard("1798510550.25"))
        self.assertFalse(self.now_at_guard("1798510500"))

    def test_invalid_or_nonfinite_time_never_passes(self):
        for text in ("inf","Infinity","NaN","1e309","","oops","-2"):
            with self.subTest(text=text):
                self.assertFalse(self.now_at_guard(text))

class IsolatedS1Route(unittest.TestCase):
    def test_only_supplementary_loopback_can_invoke_interrupt_probe(self):
        from pathlib import Path
        from orb_batch import command
        from orb_prepare import supplementary
        base = {"protocol": "S1_SUPPLEMENT", "arm": "stop", "g4": "off",
                "case":"s1-drag", "submitted": None}
        for mode in ("s1-type","s1-drag"):
            meta = dict(base, case=mode)
            self.assertTrue(supplementary(meta))
            cmd = command(Path("live"), meta)
            self.assertEqual("s1_session.py", Path(cmd[2]).name)
            self.assertNotIn("--runs", cmd)
        ordinary = dict(base, protocol="DESKTOP_GUI_N10", case="stop")
        for g4 in ("on","off"):
            self.assertFalse(supplementary(dict(ordinary,g4=g4)))
            self.assertEqual("stop-bench.py", Path(command(Path("live"),dict(ordinary,g4=g4))[2]).name)
        for key, value in (("g4","on"),("arm","windows"),("arm","brave"),("arm","edge"),("submitted",0),
                           ("case","stop"),("case","s1-demo"),("protocol","DESKTOP_GUI_N10"),
                           ("protocol","OTHER")):
            with self.subTest(key=key,value=value), self.assertRaises(ValueError):
                supplementary(dict(base,**{key:value}))

    def test_probe_is_bound_to_start_pid_hwnd_and_does_not_weaken_normal_limits(self):
        from orb_desktop import verify_window_boundary
        s1 = dict(protocol="S1_SUPPLEMENT",case="s1-type",arm="stop",g4="off")
        env = dict(S1_MODE="type", S1_HWND="742", NEXA_STOP_PROBE_PID="956",
                   S1_TIME="133444736000000000", NEXA_BENCH_BOUNDARY="956:1700000000000:742")
        verify_window_boundary(s1, "off", True, env)
        for key, value in (("S1_MODE","drag"),("S1_HWND","743"),("NEXA_STOP_PROBE_PID","954"),
                           ("S1_TIME","133444736000010000"),("NEXA_BENCH_BOUNDARY",""),("S1_HWND","")):
            with self.subTest(key=key), self.assertRaises(ValueError):
                verify_window_boundary(s1, "off", True, {**env,key:value})
        for expected, stub in (("on",True),("off",False)):
            with self.assertRaises(ValueError):
                verify_window_boundary(s1, expected, stub, env)
        for arm in ("brave","edge","windows","stop"):
            limited = arm in ("brave","edge")
            regular = {"protocol":"DESKTOP_GUI_N10","g4":"off","arm":arm}
            browser = dict(WEB_TEST_BROWSING="private", WEB_TEST_PID="956", WEB_TEST_HWND="742",
                           WEB_TEST_TIME=env["S1_TIME"], NEXA_BENCH_BOUNDARY=env["NEXA_BENCH_BOUNDARY"])
            verify_window_boundary(regular, "off", arm=="stop", browser if limited else {})
            if limited:
                with self.assertRaises(ValueError):
                    verify_window_boundary(regular, "off", False, env)
            with self.assertRaises(ValueError):
                verify_window_boundary(regular, "off", arm=="stop", {} if limited else env)

    def test_preparation_rejects_extra_arms_and_cannot_mutate_standard_trials(self):
        from unittest.mock import patch
        import orb_prepare
        with patch.object(orb_prepare, "package_for", side_effect=AssertionError("scope must fail before packaging")):
            for arm,g4,mode,case,submitted in (
                ("stop","on","type",None,None),("edge","off","drag",None,None),
                ("stop","off","reverse",None,None),("stop","off","type",None,3),
                ("stop","off","type","target",None),("windows","off","type","open-clock",None)):
                with self.subTest(arm=arm,g4=g4), self.assertRaises(ValueError):
                    orb_prepare.materialize("01234ab",arm,g4,case,submitted,s1=mode)

    def test_supplement_by_itself_cannot_relabel_a_standard_directory(self):
        from orb_prepare import trial_identity
        meta={"tag":"01234ab","db":"nexa_cua_candidate_duet_1135_01234ab_abcdef012345",
              "protocol":"S1_SUPPLEMENT","case":"s1-drag","arm":"stop","g4":"off","submitted":None}
        real=dict(meta,protocol="DESKTOP_GUI_N10",case="stop")
        normal="01234ab-trialabcdef012345"
        scoped="01234ab-s1trialabcdef012345"
        trial_identity(scoped,meta)
        trial_identity(normal,real)
        for folder,bad in ((normal,meta),(scoped,real),("anything",meta),(normal,dict(real,db="other")),
                           (scoped,dict(meta,tag="01234aa")),(scoped,dict(meta,g4="on"))):
            with self.subTest(folder=folder),self.assertRaises(ValueError):
                trial_identity(folder,bad)
