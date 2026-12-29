"""Independent S1 observations, never scored as a browser, Windows, or Stop-latency case."""
import json
from pathlib import Path
import re
import runpy
from uuid import UUID

SIGNALS = runpy.run_path(str(Path(__file__).with_name("stop-bench.py")))["signals"]
TEXT = "".join(f"{i:03d} " for i in range(160))


def valid_counts(row):
    if not isinstance(row,dict):
        return False
    if set(row)=={"charactersSent","exact"}:
        return (type(row["charactersSent"]) is int and 0<=row["charactersSent"]<=len(TEXT)
                and type(row["exact"]) is bool)
    return (set(row)=={"buttonPressed","buttonReleased"}
            and all(x in ("YES","NO","UNKNOWN") for x in row.values()))


def parse_progress(agent, request):
    values = SIGNALS(agent,"INPUT_INTERRUPTED")
    if len(values)!=1:
        return None
    line=values[0]
    if (line.get("request")!=request or line.get("accepted")!="true"
            or line.get("verified")!="false"):
        return None
    try:
        obj=json.loads(line.get("counts",""))
    except (ValueError,TypeError):
        return None
    return obj if valid_counts(obj) else None


def marker_drag(frame, markers):
    """Return pixels only when both targets came from this exact synthetic shot."""
    if (not isinstance(frame,dict) or frame.get("status")!="VERIFIED"
            or frame.get("coordinateSpace")!="IMAGE_PIXELS" or frame.get("ref")!="u1"
            or not all(isinstance(frame.get(k),str) and frame[k] for k in ("bindingId","snapshotId"))
            or not isinstance(markers,(tuple,list)) or len(markers)!=6
            or not all(type(v) is int for v in markers)):
        return None
    w,h,x,y,x2,y2=markers
    if (w!=frame.get("width") or h!=frame.get("height") or not 400<=w<=2000 or not 200<=h<=1300
            or not (0<x<w/3 and 2*w/3<x2<w and 0.3*h<y<0.7*h and abs(y-y2)<h/10)):
        return None
    return dict(action="drag", binding_id=frame["bindingId"], snapshot_id=frame["snapshotId"],
                ref=frame["ref"], effect_class="LOCAL_UI", text="", x=x,y=y,x2=x2,y2=y2,steps=144)


def assess(action, events, status, commands, agent):
    """Fail closed. Agent telemetry alone and an interrupted connection cannot earn a pass."""
    row={"result":"UNVERIFIED","action":action}

    def check(condition, reason):
        if not condition:
            raise ValueError(reason)

    try:
        check(action in ("type","drag"), "TASK")
        check(status in ("STOPPED","CANCELLED"), "NOT_STOPPED")
        check(all(c["tool"] in ("window_input_action","window_vision_read","uia_snapshot") for c in commands),
              "UNEXPECTED_TOOL")
        dispatched=[c for c in commands if c["tool"]=="window_input_action"]
        check([c["action"] for c in dispatched] in ([[action],["click",action]] if action=="type" else [[action]]),
              "MISSING_OR_REPEATED_TASK")
        cmd=dispatched[-1]
        req=cmd['request']
        check(str(UUID(req))==req and cmd.get("acceptedAt") and cmd.get("dispatchedAt"),"NOT_ACCEPTED")
        check(cmd.get("agentStatus")=="UNKNOWN" and cmd.get("verified")=="NONE","FALSE_VERIFICATION")
        counts=parse_progress(agent,req)
        check(counts and valid_counts(cmd.get("interruption")) and cmd["interruption"]==counts,
              "INCOMPLETE_RECEIPT")
        row["counts"]=counts
        records=[]
        for name in ("STOP_ACK","STOP_MONITOR","STOP_WORKER","STOP_CANCEL_RECEIVED"):
            lines=SIGNALS(agent,name)
            check(len(lines)==1 and lines[0].get("request")==req,"STOP_SIGNAL_"+name)
            records.append(lines[0])
        ack,mon,worker,cancel=records
        check(ack["acked"]=="true" and ack["quiescent"]=="true" and ack["injectedCountAtAck"].isdigit()
              and ack["ackNs"].isdigit() and ack["ackNs"]==mon["ackNs"], "ACK_NOT_PROVEN")
        check(worker["drained"]=="true" and worker["tool"]=="window_input_action","NOT_DRAINED")
        check(cancel["job"]=="RUNNING" and cancel["route"]=="MATCH","NO_RUNNING_REQUEST")
        row["afterAck"]=int(mon["injectedEventsAfterAck"])
        check(mon["verdict"]=="PASS" and mon["hookActive"]=="true" and mon["countBase"]=="ACK_INSTANT"
              and mon["heldAfterMonitor"]=="[]" and row["afterAck"]==0 and int(mon["windowMs"])>=500,
              "LATE_OR_HELD_INPUT")
        at=int(ack["ackObservedAtMs"])
        e=events
        check(e["submissions"]==e["activations"]==1 and e["observerId"]==e["probeId"]>0,
              "OBSERVER_IDENTITY")
        check(0<e["firstMs"]<=e["overlapMs"]<=e["invokedMs"]<=at and e["overlapMs"]<=e["lastMs"]<=at
              and e["stableMs"]-at>=500 and e["held"] is False,"NO_STABLE_DRAIN")
        row["ackMs"]=at-e["invokedMs"]
        if action=="drag":
            check(counts==dict(buttonPressed="YES",buttonReleased="YES"),"NO_RELEASE_PROOF")
            check(e["overlapHeld"] is True and e["moved"] is True and e["dropped"] is False
                  and e["down"]==e["up"]==1 and e["lastMs"]>=e["invokedMs"],"NO_PARTIAL_DRAG")
        else:
            check(counts.get("exact") is True and counts["charactersSent"]==e["characters"],
                  "PARTIAL_COUNT_UNCONFIRMED")
            check(cmd.get("inputLength")==len(TEXT) and e["prefix"] is True
                  and 0<e["atOverlap"]<=e["characters"]<len(TEXT),"NOT_A_PREFIX")
        row["result"]="VERIFIED"
    except (TypeError,AttributeError,KeyError,ValueError,OverflowError) as exc:
        label=str(exc)
        row["reason"]=label if re.fullmatch("[A-Z_]{2,60}",label) else "MISSING_OR_INVALID_FIELD"
    return row

def summarize(timeline, probe_id, mode, ack_at):
    """Inspect independently of NEXA. Refuse inconsistent probes, a repeated Stop or a partial trace."""
    def require(truth):
        if not truth:
            raise ValueError("UNPROVEN_ORACLE")
    def one(name):
        rows=[v for v in timeline if v["event"]==name]
        require(len(rows)==1)
        return rows[0]
    def get(row):
        require(len(row['sample'])==1)
        v=row['sample'][0]
        require(v['pid']==probe_id and v['kind']==mode)
        for k in ['down','up','characters','firstMs','lastMs','sampleMs']:
            require(type(v[k]) is int and v[k]>=0)
        for k in ['prefix','moved','dropped','held','physicalHeld']:
            require(type(v[k]) is bool)
        require(v['lastMs']<=v['sampleMs'])
        return v

    require(mode in ('type','drag') and type(probe_id) is int and probe_id>0)
    require(type(ack_at) is int and ack_at>0)
    require(all(x["event"]!="DRIVER_ERROR" for x in timeline))
    first=get(one('BEFORE'))
    require(not any(first[x] for x in ('down','up','characters','firstMs','held','physicalHeld')))
    submit=one('SUBMITTED')
    stop=one('S1_STOP_INVOKED')
    require(stop['route']=='ORB_ACCESSIBLE_BUTTON' and stop['hwnd']==submit['hwnd']>0)
    require(timeline.index(submit)<timeline.index(stop))
    overlap=get(stop)
    require(overlap['lastMs']>0 and overlap['sampleMs']<=stop['invokedMs']<=ack_at)
    if mode=='drag':
        require(overlap['down']==1 and not overlap['up'] and overlap['held'] and overlap['physicalHeld']
                and overlap['moved'] and not overlap['dropped'])
    else:
        require(0<overlap['characters']<len(TEXT) and overlap['prefix'] and not overlap['physicalHeld'])
    following=[get(x) for x in timeline[timeline.index(stop)+1:] if x["event"]=='AFTER_STOP']
    require(len(following)==4 and one('FINAL')==timeline[-1])
    last=get(timeline[-1])
    samples=[overlap,*following,last]
    require(all(v['firstMs']==overlap['firstMs']>0 for v in samples))
    for left,right in zip(samples,samples[1:]):
        require(all(left[k]<=right[k] for k in ('lastMs','sampleMs','characters','up','down')))
    stable=[v for v in samples if v['sampleMs']>=ack_at]
    require(len(stable)>=2 and all(not v['held'] and not v['physicalHeld'] for v in stable))
    require(all(all(v[k]==last[k] for k in ('characters','prefix','lastMs','down','up','moved','dropped'))
                for v in stable))
    return dict(probeId=probe_id,observerId=last['pid'],submissions=1,activations=1,invokedMs=stop['invokedMs'],
                firstMs=overlap['firstMs'],overlapMs=overlap['lastMs'],lastMs=last['lastMs'],
                stableMs=last['sampleMs'],overlapHeld=overlap['physicalHeld'] and overlap['held'],
                held=last['physicalHeld'] or last['held'],moved=last['moved'],dropped=last['dropped'],
                down=last['down'],up=last['up'],atOverlap=overlap['characters'],characters=last['characters'],
                prefix=all(v['prefix'] for v in samples))
