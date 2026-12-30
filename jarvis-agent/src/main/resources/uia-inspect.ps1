[Console]::OutputEncoding = [System.Text.UTF8Encoding]::new($false)
$OutputEncoding = [Console]::OutputEncoding
$ErrorActionPreference='Stop'

Add-Type -ReferencedAssemblies 'System.Web.Extensions' -TypeDefinition @'
using System;
using System.Collections.Generic;
using System.Runtime.InteropServices;
using System.Threading;
using System.Web.Script.Serialization;

[ComImport, Guid("ff48dba4-60ef-4201-aa87-54103eef594e")]
public class NexaCUIAutomation {}

[ComImport, Guid("30cbe57d-d9d0-452a-ab13-7ac5ac4825ee"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
public interface INexaUIAutomation {
    void CompareElements(INexaUIAutomationElement a, INexaUIAutomationElement b, [MarshalAs(UnmanagedType.Bool)] out bool same);
    void CompareRuntimeIds(); void GetRootElement();
    void ElementFromHandle(IntPtr hwnd, out INexaUIAutomationElement element);
    void ElementFromPoint(NexaTextPoint point, out INexaUIAutomationElement element);
    void GetFocusedElement(out INexaUIAutomationElement element); void GetRootElementBuildCache();
    void ElementFromHandleBuildCache(); void ElementFromPointBuildCache(); void GetFocusedElementBuildCache();
    void CreateTreeWalker(); void get_ControlViewWalker(); void get_ContentViewWalker(); void get_RawViewWalker(out INexaTreeWalker walker);
    void get_RawViewCondition(); void get_ControlViewCondition(); void get_ContentViewCondition();
    void CreateCacheRequest(out INexaCacheRequest request);
    void CreateTrueCondition(); void CreateFalseCondition();
    void CreatePropertyCondition(int propertyId, [MarshalAs(UnmanagedType.Struct)] object value, out IntPtr condition);
    void CreatePropertyConditionEx();
    void CreateAndCondition(IntPtr first, IntPtr second, out IntPtr condition);
    void CreateAndConditionFromArray(); void CreateAndConditionFromNativeArray();
    void CreateOrCondition(IntPtr first, IntPtr second, out IntPtr condition);
}

[ComImport, Guid("d22108aa-8ac5-49a5-837b-37bbb3d7591e"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
public interface INexaUIAutomationElement {
    void SetFocus();
    void GetRuntimeId([MarshalAs(UnmanagedType.SafeArray, SafeArraySubType = VarEnum.VT_I4)] out int[] runtimeId);
    void FindFirst();
    void FindAll(int scope, IntPtr condition, out INexaUIAutomationElementArray found);
    void FindFirstBuildCache();
    void FindAllBuildCache(int scope, IntPtr condition, INexaCacheRequest request, out INexaUIAutomationElementArray found);
    void BuildUpdatedCache();
    void GetCurrentPropertyValue(int propertyId, out object retVal);
    void GetCurrentPropertyValueEx(int propertyId, [MarshalAs(UnmanagedType.Bool)] bool ignoreDefault, out object retVal);
    void GetCachedPropertyValue(int propertyId, out object retVal);
    void GetCachedPropertyValueEx(int propertyId, [MarshalAs(UnmanagedType.Bool)] bool ignoreDefault, out object retVal);
    void GetCurrentPatternAs(); void GetCachedPatternAs();
    void GetCurrentPattern(int patternId, [MarshalAs(UnmanagedType.IUnknown)] out object patternObject);
}

[ComImport, Guid("b32a92b5-bc25-4078-9c08-d7ee95c48e03"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
public interface INexaCacheRequest { void AddProperty(int propertyId); }

[ComImport, Guid("14314595-b4bc-4055-95f2-58f2e42c9855"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
public interface INexaUIAutomationElementArray {
    void get_Length(out int length);
    void GetElement(int index, out INexaUIAutomationElement element);
}

[ComImport, Guid("fb377fbe-8ea6-46d5-9c73-6499642d3059"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
public interface INexaInvokePattern { void Invoke(); }

[ComImport, Guid("a94cd8b1-0844-4cd6-9d2d-640537ab39e9"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
public interface INexaValuePattern {
    void SetValue([MarshalAs(UnmanagedType.BStr)] string val);
    void get_CurrentValue([MarshalAs(UnmanagedType.BStr)] out string retVal);
    void get_CurrentIsReadOnly(out int retVal);
}

[ComImport, Guid("94cf8058-9b8d-4ab9-8bfd-4cd0a33c8c70"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
public interface INexaTogglePattern {
    void Toggle();
    void get_CurrentToggleState(out int retVal);
}

[ComImport, Guid("a8efa66a-0fda-421a-9194-38021f3578ea"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
public interface INexaSelectionItemPattern {
    void Select(); void AddToSelection(); void RemoveFromSelection();
    void get_CurrentIsSelected(out int retVal);
}

[ComImport, Guid("88f4d42a-e881-459d-a77c-73bbbb7e02dc"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
public interface INexaScrollPattern {
    void Scroll(int horizontalAmount, int verticalAmount);
    void SetScrollPercent(double horizontalPercent, double verticalPercent);
    void get_CurrentHorizontalScrollPercent(out double retVal);
    void get_CurrentVerticalScrollPercent(out double retVal);
    void get_CurrentHorizontalViewSize(out double retVal);
    void get_CurrentVerticalViewSize(out double retVal);
    void get_CurrentHorizontallyScrollable(out int retVal);
    void get_CurrentVerticallyScrollable(out int retVal);
}

[StructLayout(LayoutKind.Sequential)] public struct NexaTextPoint {public int X,Y;}
[ComImport,Guid("32eba289-3583-42c9-9c59-3b6d9a1e9b6a"),InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
public interface INexaTextPattern {void RangeFromPoint(NexaTextPoint point,out INexaTextRange range);void RangeFromChild();void GetSelection(out INexaTextRanges ranges);}
[ComImport,Guid("ce4ae76a-e717-4c98-81ea-47371d028eb6"),InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
public interface INexaTextRanges {void get_Length(out int length);void GetElement(int index,out INexaTextRange range);}
[ComImport,Guid("a543cc6a-f4ae-494b-8239-c814481187a8"),InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
public interface INexaTextRange {
 void Clone(out INexaTextRange range);void Compare();void CompareEndpoints();void ExpandToEnclosingUnit(int unit);void FindAttribute();void FindText();void GetAttributeValue();void GetBoundingRectangles();void GetEnclosingElement();void GetText(int maxLength,[MarshalAs(UnmanagedType.BStr)] out string text);void Move();
 void MoveEndpointByUnit(int endpoint,int unit,int count,out int moved);
}
[ComImport, Guid("4042c624-389c-4afc-a630-9df854a541fc"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
public interface INexaTreeWalker {
    void GetParentElement(INexaUIAutomationElement element, out INexaUIAutomationElement parent);
}

// Physical screen pixels. The rectangle suggests candidates, never proof of what a click would hit.
public static class NexaClickPoint {
    public static string Axis(int orientation,int[] box) {
        if (box==null || box.Length!=4 || box[2]<=0 || box[3]<=0) return null;
        // OrientationType.None is common on web tracks. A square has no inferable axis.
        if (orientation==0) orientation=box[2]>box[3] ? 1 : (box[3]>box[2] ? 2 : 0);
        return orientation==1 && box[2]>1 ? "horizontal" : orientation==2 && box[3]>1 ? "vertical" : null;
    }
    public static bool AdCue(string label) {
        if (String.IsNullOrEmpty(label) || label.Length>180) return false;
        return System.Text.RegularExpressions.Regex.IsMatch(label.Trim(),
            @"^(?:(?:skip (?:this )?ads?|bỏ qua quảng cáo|ad playing|đang phát quảng cáo|ad ends? in|video ad|advertisement)\b|(?:ad|ads|quảng cáo|sponsored|được tài trợ)(?:$|[\s·•:–-]+(?:\(?[0-9]|[a-z]+ ends?\b)))",
            System.Text.RegularExpressions.RegexOptions.IgnoreCase | System.Text.RegularExpressions.RegexOptions.CultureInvariant);
    }
    public static bool Within(int[] box, int x, int y, int inset) {
        return box != null && box.Length == 4 && box[2] > 0 && box[3] > 0
            && x >= (long)box[0] + inset && x < (long)box[0] + box[2] - inset
            && y >= (long)box[1] + inset && y < (long)box[1] + box[3] - inset;
    }

    // Also used by the headless contract tests. Only non-interactive decoration may stand in for its parent.
    public static bool Decoration(int kind, Func<int,bool> property) {
        if (kind != 50020 && kind != 50006) return false; // Text, Image
        foreach (int id in new int[] {30009,30019,30022,30028,30031,30033,30034,30036,30041,30043,30137})
            if (property(id)) return false; // focus, password, offscreen, or independent action
        return true;
    }

    // hit returns null on unreadable evidence. Never convert that to a positive hit, or to proof of occlusion.
    public static string Pick(int[] box, int[] root, int inset, string required,
            Func<int,int,bool?> hit, Func<double[]> suggested, out int x, out int y) {
        x = y = 0;
        if (box[2] <= 0 || box[3] <= 0) return "NO_BOUNDS";
        if (root[2] <= 0 || root[3] <= 0) return "UNVERIFIED";
        if (!String.IsNullOrEmpty(required)) {
            string[] points = required.Split('|');
            if (points.Length > 5) return "UNVERIFIED";
            int firstX = 0, firstY = 0;
            foreach (string p in points) {
                int px,py; string[] pair = p.Split(',');
                if (pair.Length != 2 || !Int32.TryParse(pair[0], out px) || !Int32.TryParse(pair[1], out py))
                    return "UNVERIFIED";
                if (!Within(box,px,py,inset) || !Within(root,px,py,inset)) return "MOVED";
                bool? matched = hit(px,py);
                if (matched != true) return matched.HasValue ? "OCCLUDED" : "UNVERIFIED";
                if (p == points[0]) { firstX = px; firstY = py; }
            }
            x = firstX; y = firstY;
            return "CONFIRMED";
        }
        int left = checked(Math.Max(box[0],root[0]) + inset), top = checked(Math.Max(box[1],root[1]) + inset);
        int right = checked(Math.Min(box[0]+box[2],root[0]+root[2])-1-inset);
        int bottom = checked(Math.Min(box[1]+box[3],root[1]+root[3])-1-inset);
        if (left > right || top > bottom) return "OCCLUDED";
        var tried = new HashSet<long>();
        bool missing = false;
        Func<int,int,bool> test = (px,py) => {
            if (px < left || px > right || py < top || py > bottom || !tried.Add(((long)px << 32) | (uint)py)) return false;
            bool? match = hit(px,py);
            if (!match.HasValue) missing = true;
            return match == true;
        };
        x = box[0]+box[2]/2; y = box[1]+box[3]/2;
        if (test(x,y)) return "CENTER";
        var hint = suggested(); // A provider's ClickablePoint can itself be covered.
        if (hint != null && hint.Length == 2 && hint[0] >= left && hint[0] <= right && hint[1] >= top && hint[1] <= bottom) {
            x = (int)Math.Round(hint[0]); y = (int)Math.Round(hint[1]);
            if (test(x,y)) return "EXPOSED";
        }
        int w = right-left, h = bottom-top;
        // Prefer the interior, also probe narrow exposed strips along any edge. No real pointer motion.
        int[] cols = {left+(w+1)/2, left+w/4, right-w/4, left, right};
        int[] rows = {top+(h+1)/2, bottom-h/4, top+h/4, bottom, top};
        foreach (int col in cols) foreach (int row in rows)
            if (test(col,row)) { x = col; y = row; return "EXPOSED"; }
        x = y = 0;
        return missing ? "UNVERIFIED" : "OCCLUDED";
    }
}

public static class NexaUia3 {

    [DllImport("user32.dll")] private static extern IntPtr WindowFromPoint(NexaTextPoint point);
    [DllImport("user32.dll")] private static extern IntPtr GetAncestor(IntPtr window, uint flags);

    private static int[] PixelBox(INexaUIAutomationElement el) {
        double[] b = RectProp(el);
        if (b == null || b.Length != 4) throw new InvalidOperationException();
        return Array.ConvertAll(b, v => checked((int)Math.Round(v)));
    }

    private static bool Flag(INexaUIAutomationElement el, int id) {
        object value; el.GetCurrentPropertyValue(id,out value);
        if (!(value is bool)) throw new InvalidOperationException();
        return (bool)value;
    }

    private static bool? ElementHit(INexaUIAutomation uia, INexaUIAutomationElement target, HashSet<int> owners,
            long hwnd, int x, int y) {
        var pt = new NexaTextPoint { X=x, Y=y };
        IntPtr live = WindowFromPoint(pt);
        if (live == IntPtr.Zero) return null;
        if (live.ToInt64() != hwnd && GetAncestor(live,2).ToInt64() != hwnd) return false;
        INexaUIAutomationElement hit;
        uia.ElementFromPoint(pt,out hit);
        INexaTreeWalker tree = null;
        for (int depth=0; depth<=5 && hit!=null; depth++) {
            if (!owners.Contains(IntProp(hit,30002))) return false;
            bool same;
            uia.CompareElements(target,hit,out same);
            if (same) return true;
            // A nested action, including one wrapped in text or an icon, never counts as hitting its ancestor.
            if (!NexaClickPoint.Decoration(IntProp(hit,30003), id => Flag(hit,id))) return false;
            if (tree == null) uia.get_RawViewWalker(out tree);
            INexaUIAutomationElement parent;
            tree.GetParentElement(hit,out parent);
            hit = parent;
        }
        return null;
    }

    // Diagnostics only. Prove ancestry of this exact button, never infer it from the label or coordinates.
    private static string ButtonScope(INexaUIAutomation uia, INexaUIAutomationElement root,
            INexaUIAutomationElement target, HashSet<int> owners) {
        try {
            if (IntProp(target,30003)!=50000) return null;
            INexaTreeWalker tree;
            uia.get_RawViewWalker(out tree);
            bool document=false;
            INexaUIAutomationElement node=target;
            for (int depth=0;depth<32;depth++) {
                INexaUIAutomationElement parent;
                tree.GetParentElement(node,out parent);
                if (parent==null || !owners.Contains(IntProp(parent,30002))) return null;
                bool same;
                uia.CompareElements(parent,root,out same);
                if (same) return document ? "DOCUMENT" : "BROWSER";
                int kind=IntProp(parent,30003);
                if (kind<=0) return null;
                if (kind==50030) document=true;
                node=parent;
            }
        } catch (COMException) { }
        return null;
    }

    private static int ClickProbe(INexaUIAutomation uia, INexaUIAutomationElement root,
            INexaUIAutomationElement target, HashSet<int> owners, long hwnd, int ownerId,
            string targetRid, string pattern, string required, JavaScriptSerializer json) {
        if (target == null || !owners.Contains(IntProp(target,30002)) || !Flag(target,30010)) return 3;
        if (Flag(target,30019)) { Console.WriteLine("PRIVATE"); return 0; }
        string buttonScope=pattern=="inset" || !String.IsNullOrEmpty(required)
            ? ButtonScope(uia,root,target,owners) : null;
        int[] box = PixelBox(target), client = PixelBox(root);
        int x=0, y=0;
        string status = Flag(target,30022) ? "OCCLUDED" : NexaClickPoint.Pick(box,client,
            pattern=="inset" ? 2 : 0,required,
            (px,py) => ElementHit(uia,target,owners,hwnd,px,py),
            () => { object v; try { target.GetCurrentPropertyValue(30014,out v); } catch (COMException) { return null; }
                    return v as double[]; },out x,out y);
        if (!ValidRoot(root,hwnd,ownerId) || Rid(target)!=targetRid || !Flag(target,30010)
                || Flag(target,30019) || !owners.Contains(IntProp(target,30002))) return 3;
        if (!System.Collections.StructuralComparisons.StructuralEqualityComparer.Equals(box,PixelBox(target))
                || !System.Collections.StructuralComparisons.StructuralEqualityComparer.Equals(client,PixelBox(root))) status = "MOVED";
        if (status=="CENTER" || status=="EXPOSED" || status=="CONFIRMED") {
            if (Flag(target,30022)) status="OCCLUDED";
            else {
                bool? last = ElementHit(uia,target,owners,hwnd,x,y);
                if (last!=true) status = last.HasValue ? "OCCLUDED" : "UNVERIFIED";
            }
        }
        if (status!="CENTER" && status!="EXPOSED" && status!="CONFIRMED") x = y = 0;
        Console.WriteLine(json.Serialize(new { hit=status, x=x, y=y, box=box, client=client, buttonScope=buttonScope }));
        return 0;
    }

    [DllImport("user32.dll")] private static extern IntPtr GetForegroundWindow();
    [DllImport("user32.dll")] private static extern uint GetWindowThreadProcessId(IntPtr hwnd, out uint pid);
    [DllImport("user32.dll", SetLastError = true)]
    private static extern IntPtr SetThreadDpiAwarenessContext(IntPtr context);
    // One cross-process call fetches these for the whole tree; reading them one element at a time took over 8 s on a
    // long web page. Scans use the cache; the element that is acted on is always checked again with current values.
    private static readonly int[] ScanProps = { 30001, 30002, 30003, 30005, 30008, 30010, 30011, 30019, 30022, 30028, 30070, 30031, 30036, 30034, 30041, 30043, 30079, 30086 };
    // Only a visible, writable slider with an identifiable axis can acquire a range ref.
    private static readonly int[] ScanKinds = { 50000, 50002, 50003, 50004, 50005, 50007, 50011, 50013, 50015, 50016, 50019, 50024, 50030 };
    private static object Seen(INexaUIAutomationElement el, int id) {
        try { object v; el.GetCachedPropertyValue(id, out v); return v; } catch { return null; }
    }
    // GetCachedPropertyValue substitutes defaults. Missing evidence must not become Off or zero.
    private static object ExplicitState(INexaUIAutomationElement el, int id) {
        try { object v; el.GetCachedPropertyValueEx(id, true, out v); return v; } catch (COMException) { return null; }
    }
    // ExpandCollapsePattern exposes partial and leaf states too. Neither is a definite answer.
    private static bool? Expansion(object state) {
        if (state is int && ((int)state == 0 || (int)state == 1)) return (int)state == 1;
        return null;
    }
    private static bool SeenBool(INexaUIAutomationElement el, int id) { object v = Seen(el, id); return v is bool && (bool)v; }
    private static int SeenInt(INexaUIAutomationElement el, int id) { object v = Seen(el, id); return v is int ? (int)v : 0; }
    private static bool BoolProp(INexaUIAutomationElement el, int id) {
        try { object v; el.GetCurrentPropertyValue(id, out v); return v is bool && (bool)v; } catch { return false; }
    }
    private static int IntProp(INexaUIAutomationElement el, int id) {
        try { object v; el.GetCurrentPropertyValue(id, out v); return v == null ? 0 : Convert.ToInt32(v); } catch { return 0; }
    }
    private static long LongProp(INexaUIAutomationElement el, int id) {
        try { object v; el.GetCurrentPropertyValue(id, out v); return v == null ? 0L : Convert.ToInt64(v); } catch { return 0L; }
    }
    private static string StrProp(INexaUIAutomationElement el, int id) {
        try { object v; el.GetCurrentPropertyValue(id, out v); return v as string ?? ""; } catch { return ""; }
    }
    private static void AddScrollPercent(INexaUIAutomationElement el, int id, string axis, Dictionary<string, object> scroll) {
        try {
            object value;
            el.GetCurrentPropertyValueEx(id, true, out value);
            if (value is double && (double)value >= 0 && (double)value <= 100) scroll.Add(axis, value);
        } catch (COMException) { }
    }
    // A RangeValue may outlive a hidden player. Do not even report its value without a fresh, visible hit.
    private static Dictionary<string,object> ReadRange(INexaUIAutomation uia, INexaUIAutomationElement root,
            INexaUIAutomationElement el, HashSet<int> owners, long hwnd, string required, out string gap) {
        gap="UNVERIFIED";
        if (el==null || !owners.Contains(IntProp(el,30002)) || !Flag(el,30010) || Flag(el,30019)
                || !BoolProp(el,30033)) return null;
        if (Flag(el,30022)) { gap="HIDDEN"; return null; }
        int kind=IntProp(el,30003);
        if (kind!=50015 && kind!=50016) return null;
        string rid=Rid(el);
        if (String.IsNullOrEmpty(rid)) return null;
        int[] box=PixelBox(el), client=PixelBox(root);
        int x,y;
        string hit=NexaClickPoint.Pick(box,client,0,required,
            (px,py) => ElementHit(uia,el,owners,hwnd,px,py), () => null, out x, out y);
        if (hit!="CENTER" && hit!="EXPOSED" && hit!="CONFIRMED") {
            // A covered scalar point cannot be substituted with the nearest free point.
            gap=hit;
            return null;
        }
        object lo,hi,v,ro;
        el.GetCurrentPropertyValueEx(30049,true,out lo);
        el.GetCurrentPropertyValueEx(30050,true,out hi);
        el.GetCurrentPropertyValueEx(30047,true,out v);
        el.GetCurrentPropertyValueEx(30048,true,out ro);
        if (!(lo is double && hi is double && v is double)) return null;
        double min=(double)lo, max=(double)hi, value=(double)v;
        if (Double.IsInfinity(max-min) || !(min<max && min<=value && value<=max)) return null;
        string name=StrProp(el,30005);
        var data=new Dictionary<string,object> {
            {"name",name.Length<=120 ? name : ""}, {"min",min}, {"max",max}, {"value",value}
        };
        string axis=NexaClickPoint.Axis(IntProp(el,30023),box);
        if (kind==50015 && Object.Equals(ro,false) && axis!=null) {
            data["runtimeId"]=rid; data["orientation"]=axis; data["box"]=box;
        }
        if (!Object.Equals(Rid(el),rid) || Flag(el,30022) || Flag(el,30019) || !Flag(el,30010)
            || !System.Collections.StructuralComparisons.StructuralEqualityComparer.Equals(box,PixelBox(el))
            || !System.Collections.StructuralComparisons.StructuralEqualityComparer.Equals(client,PixelBox(root))) return null;
        bool? last=ElementHit(uia,el,owners,hwnd,x,y);
        if (last!=true) { gap=last.HasValue ? "OCCLUDED" : "UNVERIFIED"; return null; }
        return data;
    }

    // Only playback cues, never a site, a selector or the content of an edit.
    private static bool PlayingAd(INexaUIAutomation uia, INexaUIAutomationElement root,
            List<INexaUIAutomationElement> all, HashSet<int> owners, INexaCacheRequest scan) {
        foreach (var e in all) {
            int kind=SeenInt(e,30003);
            if ((kind==50000 || kind==50005 || kind==50015) && owners.Contains(SeenInt(e,30002))
                && !SeenBool(e,30019) && !SeenBool(e,30022) && NexaClickPoint.AdCue(Seen(e,30005) as string)) return true;
        }
        IntPtr text,visible;
        uia.CreatePropertyCondition(30003,50020,out text);
        uia.CreatePropertyCondition(30022,false,out visible);
        uia.CreateAndCondition(visible,text,out visible);
        foreach (var e in Find(root,visible,scan))
            if (owners.Contains(SeenInt(e,30002)) && !SeenBool(e,30019)
                && NexaClickPoint.AdCue(Seen(e,30005) as string)) return true;
        return false;
    }
    private static void AddSlider(INexaUIAutomation uia, INexaUIAutomationElement root, INexaUIAutomationElement el,
            HashSet<int> owners,long hwnd, List<Dictionary<string,object>> readings) {
        try {
            string gap;
            var row=ReadRange(uia,root,el,owners,hwnd,"",out gap);
            if (row!=null) readings.Add(row);
        } catch (COMException) { } catch (InvalidOperationException) { } catch (OverflowException) { }
    }
    private static double[] RectProp(INexaUIAutomationElement el) {
        try { object v; el.GetCurrentPropertyValue(30001, out v); return v as double[]; } catch { return null; }
    }
    private static string Rid(INexaUIAutomationElement el) {
        try { int[] r; el.GetRuntimeId(out r); return (r == null || r.Length == 0) ? "" : string.Join(",", r); } catch { return ""; }
    }
    private static string KindOf(int ct) {
        switch (ct) {
            case 50000: return "button"; case 50002: return "checkbox"; case 50003: return "combo";
            case 50004: return "edit"; case 50005: return "link"; case 50007: return "listitem";
            case 50011: return "menuitem"; case 50013: return "radio"; case 50019: return "tab";
            case 50024: return "treeitem"; case 50030: return "document"; default: return null;
        }
    }
    private static bool IsChrome(INexaUIAutomationElement el, string kind, string name) {
        string aid = Seen(el, 30011) as string ?? "";
        if ("button".Equals(kind) && ("Minimize".Equals(aid) || "Maximize".Equals(aid) || "Close".Equals(aid))) return true;
        if ("menuitem".Equals(kind) && "System".Equals(name)) return true;
        return false;
    }
    private static string ValueText(INexaUIAutomationElement el) {
        try { object o; el.GetCurrentPattern(10002, out o); var p = o as INexaValuePattern; if (p != null) { string s; p.get_CurrentValue(out s); return s; } } catch {}
        return null;
    }
    // Compare the selected text, as UIA character offsets need not be UTF-16 indices.
    private static bool EntireValueSelected(INexaUIAutomationElement el, string value, string positions) {
        if (BoolProp(el, 30019) || string.IsNullOrEmpty(value) || value.Length > 262144) return false;
        if (positions == "0:" + value.Length.ToString()) return true; // native edit, EM_GETSEL
        try {
            object raw; el.GetCurrentPattern(10014, out raw);
            var pattern = raw as INexaTextPattern;
            if (pattern == null) return false;
            INexaTextRanges ranges; pattern.GetSelection(out ranges);
            int count; ranges.get_Length(out count);
            if (count != 1) return false;
            INexaTextRange range; ranges.GetElement(0, out range);
            string selected; range.GetText(value.Length + 1, out selected);
            return string.Equals(value, selected, StringComparison.Ordinal);
        } catch { return false; }
    }
    private static string ToggleText(INexaUIAutomationElement el) {
        try { object o; el.GetCurrentPattern(10015, out o); var p = o as INexaTogglePattern; if (p != null) { int s; p.get_CurrentToggleState(out s); return s.ToString(); } } catch {}
        return "";
    }
    private static string SelectedText(INexaUIAutomationElement el) {
        try { object o; el.GetCurrentPattern(10010, out o); var p = o as INexaSelectionItemPattern; if (p != null) { int s; p.get_CurrentIsSelected(out s); return s != 0 ? "1" : "0"; } } catch {}
        return "";
    }
    [DllImport("user32.dll", CharSet=CharSet.Unicode)] private static extern int GetClassName(IntPtr hwnd, System.Text.StringBuilder name, int limit);
    [DllImport("user32.dll")] private static extern bool IsChild(IntPtr parent, IntPtr child);
    private delegate bool NexaChildVisit(IntPtr window, IntPtr data);
    [DllImport("user32.dll")] private static extern bool EnumChildWindows(IntPtr parent, NexaChildVisit visit, IntPtr data);
    [DllImport("user32.dll")] private static extern bool IsWindowVisible(IntPtr window);
    // A packaged app draws inside a frame owned by a host process: its controls belong to the process that owns a
    // visible child window of this same top-level window. Only those processes count; the root stays the frame's.
    private static HashSet<int> Owners(long hwnd, int ownerId) {
        var owners = new HashSet<int> { ownerId };
        int seen = 0;
        EnumChildWindows(new IntPtr(hwnd), (child, data) => {
            if (++seen > 800) return false;
            uint pid; GetWindowThreadProcessId(child, out pid);
            if (pid != 0 && IsWindowVisible(child)) owners.Add((int)pid);
            return owners.Count < 5;
        }, IntPtr.Zero);
        return owners;
    }
    [DllImport("user32.dll", EntryPoint="SendMessageTimeoutW")] private static extern IntPtr ReadEditSelection(IntPtr hwnd, uint msg, IntPtr wp, IntPtr lp, uint flags, uint timeout, out UIntPtr result);
    private static string EditSelection(INexaUIAutomationElement el,long rootHwnd,int ownerId) {
        string legacy=LegacyEditSelection(el,rootHwnd,ownerId);if(legacy.Length>0)return legacy;
        try {
            if(BoolProp(el,30019)||IntProp(el,30002)!=ownerId)return "";
            object raw;el.GetCurrentPattern(10014,out raw);var p=raw as INexaTextPattern;if(p==null)return "";
            INexaTextRanges selections;p.GetSelection(out selections);int count;selections.get_Length(out count);if(count!=1)return "";
            INexaTextRange selected,a,b;selections.GetElement(0,out selected);selected.Clone(out a);selected.Clone(out b);
            int start,end;a.MoveEndpointByUnit(0,0,-65535,out start);b.MoveEndpointByUnit(1,0,-65535,out end);
            if(start>0||end>0||start==-65535||end==-65535)return "";
            return "text:"+(-start).ToString()+":"+(-end).ToString();
        }catch{return "";}
    }
    // The paragraphs of a read-only page that are on screen, whole and with their links. As separate labels a sentence came
    // back in pieces, so the model took a picture to read it (1135 REAL-04 c84f2df6). Points are probed because
    // GetVisibleRanges took 16 s on a long article (1135 Edge a253c560); the time limit holds on any page.
    private static List<string> VisiblePage(INexaUIAutomationElement page, double[] box) {
        var parts = new List<string>(); var seen = new HashSet<string>();
        object raw; page.GetCurrentPattern(10014, out raw); var pattern = raw as INexaTextPattern; if (pattern == null) return parts;
        var clock = System.Diagnostics.Stopwatch.StartNew(); string part = "";
        for (double y = box[1] + 8; y < box[1] + box[3] - 4 && parts.Count < 24 && clock.ElapsedMilliseconds < 700; y += 18) {
            foreach (double column in new[] { 0.15, 0.5, 0.85 }) {
                string text;
                try {
                    INexaTextRange range; pattern.RangeFromPoint(new NexaTextPoint { X = (int)(box[0] + box[2] * column), Y = (int)y }, out range);
                    if (range == null) continue;
                    range.ExpandToEnclosingUnit(4); range.GetText(1000, out text);
                } catch { continue; }
                text = System.Text.RegularExpressions.Regex.Replace(text ?? "", @"[\uFFFC\s]+", " ").Trim();
                if (!System.Text.RegularExpressions.Regex.IsMatch(text, @"[\p{L}\p{N}]") || !seen.Add(text)) continue;
                if (part.Length > 0 && part.Length + 3 + text.Length > 240) { parts.Add(part); part = ""; }
                part = part.Length > 0 ? part + " | " + text : text;
                while (part.Length > 240) { int cut = part.LastIndexOf(' ', 240); if (cut < 1) cut = 240; parts.Add(part.Substring(0, cut)); part = part.Substring(cut).Trim(); }
            }
        }
        if (part.Length > 0) parts.Add(part);
        return parts.Count > 24 ? parts.GetRange(0, 24) : parts;
    }
    // Where the page's main headings are, in wheel notches (100 px, as the scroll below) from the view. Without it the model scrolled two screens at a
    // time past the heading it wanted and then searched backwards (1135 Edge run 687e175f, 37 turns).
    private static List<string> Headings(INexaUIAutomation uia, INexaUIAutomationElement page, double[] box, INexaCacheRequest scan) {
        IntPtr level, one; uia.CreatePropertyCondition(30173, 80051, out level);
        foreach (int next in new[] { 80052, 80053 }) { uia.CreatePropertyCondition(30173, next, out one); uia.CreateOrCondition(level, one, out level); }
        var parts = new List<string>(); string part = "";
        foreach (var el in Find(page, level, scan)) {
            string name = System.Text.RegularExpressions.Regex.Replace(Seen(el, 30005) as string ?? "", @"[\uFFFC\s]+", " ").Trim();
            var r = RectProp(el);
            if (name.Length == 0 || r == null || r.Length < 4 || r[3] <= 0) continue;
            if (name.Length > 60) name = name.Substring(0, 60);
            // Aim a little below the top edge, where a fixed page header would not cover it.
            double from = r[1] - box[1]; int steps = (int)Math.Round((from - box[3] * 0.25) / 100);
            string at = from >= 0 && r[1] + r[3] <= box[1] + box[3] ? " (on screen)" : steps > 0 ? " (down " + steps + ")" : " (up " + Math.Max(1, -steps) + ")";
            if (part.Length + name.Length + at.Length + 3 > 240) { parts.Add(part); part = ""; if (parts.Count == 5) return parts; }
            part += (part.Length > 0 ? " | " : parts.Count == 0 ? "Headings: " : "") + name + at;
        }
        if (part.Length > 0) parts.Add(part);
        return parts;
    }
    private static string LegacyEditSelection(INexaUIAutomationElement el, long rootHwnd, int ownerId) {
        try {
            if (BoolProp(el,30019)) return "";
            var handle=new IntPtr(LongProp(el,30020));
            uint pid; GetWindowThreadProcessId(handle,out pid);
            if (handle==IntPtr.Zero || pid!=(uint)ownerId || !IsChild(new IntPtr(rootHwnd),handle)) return "";
            var name=new System.Text.StringBuilder(128); GetClassName(handle,name,128);
            string type=name.ToString();
            if (!(type.Equals("Edit",StringComparison.OrdinalIgnoreCase)||type.StartsWith("WindowsForms10.EDIT.",StringComparison.OrdinalIgnoreCase)
                    ||type.StartsWith("RichEdit",StringComparison.OrdinalIgnoreCase)||type.Equals("RICHEDIT50W",StringComparison.OrdinalIgnoreCase))) return "";
            UIntPtr result;
            // EM_GETSEL only: read selection/caret positions, never synthesize input or read more text.
            if (ReadEditSelection(handle,0xB0,IntPtr.Zero,IntPtr.Zero,0x22,100,out result)==IntPtr.Zero) return "";
            ulong packed=result.ToUInt64();
            if ((uint)packed==0xFFFFFFFF) return ""; // Provider exceeded the documented 16-bit packed range.
            return ((uint)packed&65535).ToString()+":"+(((uint)packed>>16)&65535).ToString();
        } catch { return ""; }
    }
    private static List<INexaUIAutomationElement> Find(INexaUIAutomationElement root, IntPtr condition, INexaCacheRequest scan) {
        INexaUIAutomationElementArray arr; root.FindAllBuildCache(4, condition, scan, out arr);
        int total = 0; if (arr != null) arr.get_Length(out total);
        var all = new List<INexaUIAutomationElement>(total);
        for (int i = 0; i < total; i++) {
            try { INexaUIAutomationElement e; arr.GetElement(i, out e); if (e != null) all.Add(e); } catch {}
        }
        return all;
    }
    // Match by runtime identity, never geometry, label, process name or document text.
    // This is a location hint only. It cannot identify a safe field or change focus.
    // Local evidence for a permit-bound focus click. A missing provider value is
    // not an assertion that an editor is safe. Never serialize a URL or runtime id here.
    private static object LiveState(INexaUIAutomationElement el, int key) {
        try { object value; el.GetCurrentPropertyValueEx(key,true,out value); return value; }
        catch (COMException) { return null; }
    }
    private static void ProbeEditor(INexaUIAutomation uia, INexaUIAutomationElement target, string rid,
            HashSet<int> owners, List<INexaUIAutomationElement> all, Dictionary<string,object> result) {
        string kind=KindOf(IntProp(target,30003));
        if ((kind!="edit" && kind!="combo" && kind!="document") || String.IsNullOrEmpty(rid)
                || !Object.Equals(LiveState(target,30019),false) || !Object.Equals(LiveState(target,30022),false)
                || !Object.Equals(LiveState(target,30010),true) || Object.Equals(LiveState(target,30046),true)
                || !Object.Equals(LiveState(target,30009),true) || rid!=Rid(target)) return;
        object focused=LiveState(target,30008);
        if (!(focused is bool)) return;
        if (kind=="document" && !Object.Equals(LiveState(target,30046),false)) return;
        result["editorKind"]=kind;
        result["focused"]=(bool)focused;
        if (!(bool)focused) return;
        INexaUIAutomationElement current;
        uia.GetFocusedElement(out current);
        if (current==null || !owners.Contains(IntProp(current,30002)) || Rid(current)!=rid
                || !Object.Equals(LiveState(current,30019),false) || KindOf(IntProp(current,30003))!=kind) return;
        result["exactFocus"]=true;
        if (kind=="document") return;
        foreach (var doc in all) {
            if (SeenInt(doc,30003)!=50030 || SeenBool(doc,30022) || !owners.Contains(SeenInt(doc,30002))) continue;
            string address=StrProp(doc,30045);
            Uri parsed;
            if (!Object.Equals(LiveState(doc,30019),false) || !Uri.TryCreate(address,UriKind.Absolute,out parsed)
                    || parsed.Scheme!="https" || parsed.UserInfo.Length!=0 || !parsed.IsDefaultPort) return;
            var field=new Dictionary<string,object> { { "runtimeId",rid }, { "kind",kind } };
            if (InspectDocumentEditors(uia,doc,address,owners,new List<Dictionary<string,object>> {field})
                    && field.ContainsKey("inDocument") && StrProp(doc,30045)==address) result["inDocument"]=true;
            return;
        }
    }

    private static void MarkDocumentEditors(List<Dictionary<string, object>> refs, Dictionary<string,string> editors) {
        var seen = new HashSet<string>();
        foreach (var item in refs) {
            string rid = (string)item["runtimeId"];
            if (!seen.Add(rid)) editors.Remove(rid);
        }
        foreach (var item in refs) {
            string kind;
            if (editors.TryGetValue((string)item["runtimeId"], out kind)
                && (kind == "edit" || kind == "combo") && kind == (string)item["kind"]) item["inDocument"] = true;
        }
    }

    private static bool InspectDocumentEditors(INexaUIAutomation uia, INexaUIAutomationElement document,
            string address, HashSet<int> owners, List<Dictionary<string, object>> refs) {
        if (document == null || !refs.Exists(e => "edit".Equals(e["kind"]) || "combo".Equals(e["kind"]))) return true;
        string documentId = Rid(document);
        if (documentId.Length == 0) return true;
        try {
            IntPtr edit, combo, visible, fields;
            uia.CreatePropertyCondition(30003,50004,out edit);
            uia.CreatePropertyCondition(30003,50003,out combo);
            uia.CreatePropertyCondition(30022,false,out visible);
            uia.CreateOrCondition(edit,combo,out fields);
            uia.CreateAndCondition(visible,fields,out fields);
            INexaCacheRequest identity; uia.CreateCacheRequest(out identity);
            foreach (int property in new[] { 30002, 30003, 30010, 30019, 30022 }) identity.AddProperty(property);
            var editors = new Dictionary<string,string>();
            foreach (var field in Find(document,fields,identity)) {
                if (!owners.Contains(SeenInt(field,30002)) || !SeenBool(field,30010)
                        || !Object.Equals(ExplicitState(field,30022),false)) continue;
                if (SeenBool(field,30019)) return false;
                if (!Object.Equals(ExplicitState(field,30019),false)) continue;
                string rid = Rid(field);
                if (rid.Length != 0)
                    editors[rid] = editors.ContainsKey(rid) ? null : KindOf(SeenInt(field,30003));
            }
            if (editors.Count > 0 && documentId == Rid(document) && owners.Contains(IntProp(document,30002))
                    && !BoolProp(document,30019) && !BoolProp(document,30022) && BoolProp(document,30046)
                    && StrProp(document,30045) == address) MarkDocumentEditors(refs,editors);
        } catch (COMException) { } // No hint if the provider changed or could not answer.
        return true;
    }

    // Link values are queried only on visible hyperlink children of this read-only document.
    // Never add Value to the whole-tree cache. It would collect input contents, including passwords.
    private static void MarkLocalLinks(INexaUIAutomation uia, INexaUIAutomationElement doc, HashSet<int> owners,
            List<Dictionary<string,object>> refs) {
        if (doc==null || !refs.Exists(e=>"link".Equals(e["kind"]))) return;
        try {
            IntPtr links,visible;
            uia.CreatePropertyCondition(30003,50005,out links);
            uia.CreatePropertyCondition(30022,false,out visible);
            uia.CreateAndCondition(links,visible,out links);
            INexaCacheRequest cache; uia.CreateCacheRequest(out cache);
            foreach (int property in new[] {30002,30003,30010,30019,30022,30045,30093}) cache.AddProperty(property);
            var values=new Dictionary<string,string>();
            foreach (var e in Find(doc,links,cache)) {
                if (!owners.Contains(SeenInt(e,30002)) || !SeenBool(e,30010)
                    || !Object.Equals(ExplicitState(e,30022),false) || !Object.Equals(ExplicitState(e,30019),false)) continue;
                string id=Rid(e), a=Seen(e,30045) as string ?? "", b=Seen(e,30093) as string ?? "";
                if (id.Length==0) continue;
                string href=a.Length>0?a:b;
                if (values.ContainsKey(id) || (a.Length>0 && b.Length>0 && a!=b) || href.Length>600) values[id]=null;
                else values[id]=href;
            }
            int kept=0;
            foreach (var row in refs) {
                string href;
                if ((string)row["kind"]=="link" && values.TryGetValue((string)row["runtimeId"],out href)
                        && !String.IsNullOrEmpty(href)) {
                    row["documentLink"]=href;
                    if (++kept>=64) break;
                }
            }
        } catch(COMException) { /* a missing value grants no launch */ }
    }

    private static string SurfaceText(List<INexaUIAutomationElement> all,HashSet<int> owners) {
        var s=new System.Text.StringBuilder();
        foreach(var e in all) {
            int k=SeenInt(e,30003);
            if((k!=50030 && k!=50000 && k!=50020) || SeenBool(e,30022) || SeenBool(e,30019)
                    || !owners.Contains(SeenInt(e,30002)))continue;
            var name=Seen(e,30005) as string ?? "";
            s.Append(name.Substring(0,Math.Min(name.Length,240))).Append(' ');
            if (s.Length>=8192)break;
        }
        return s.ToString();
    }

    // Keep exit 3 for stale reads. A diagnostic may never carry the address, text or exception.
    private static int Stale(string action, string category) {
        if (action == "probe_document") Console.WriteLine(category);
        return 3;
    }

    private static string DocumentIssue(string value, out Uri address) {
        if (!Uri.TryCreate(value, UriKind.Absolute, out address)) return "PROBE_INVALID_ADDRESS";
        if (address.Scheme != "https" && address.Scheme != "http")
            return value == "about:blank" ? "PROBE_INITIAL_BLANK" : "PROBE_NON_WEB";
        if (address.UserInfo.Length != 0) return "PROBE_CREDENTIAL";
        return null;
    }

    private static bool ValidRoot(INexaUIAutomationElement root, long hwnd, int ownerId) {
        return IntProp(root, 30002) == ownerId && !BoolProp(root, 30022) && BoolProp(root, 30010) && LongProp(root, 30020) == hwnd;
    }

    public static int Run(long hwnd, int ownerId, string action, string targetRid, string pattern, string val, string dir) {
        if (action != "snapshot" && action != "invoke" && action != "probe_control" && action != "probe_box" && action != "restore_window_focus"
                && action != "probe_link" && action != "probe_click" && action != "probe_slider" && action != "probe_document") return 2;
        var json = new JavaScriptSerializer();
        IntPtr previousDpi = IntPtr.Zero;
        bool sent = false; // after this, a failed read-back must not look like "nothing was sent"
        try {
            // UIA provider coordinates must use the same physical pixel space as Win32 input.
            previousDpi = SetThreadDpiAwarenessContext(new IntPtr(-4));
            if (previousDpi == IntPtr.Zero) return Stale(action, "PROBE_DPI");
            var uia = (INexaUIAutomation)new NexaCUIAutomation();
            INexaUIAutomationElement root;
            uia.ElementFromHandle(new IntPtr(hwnd), out root);
            if (root == null || !ValidRoot(root, hwnd, ownerId)) return Stale(action, "PROBE_ROOT");
            var owners = Owners(hwnd, ownerId);

            // Only password fields, ref candidates and range controls matter; a long web page has thousands of others.
            IntPtr wanted; uia.CreatePropertyCondition(30019, true, out wanted);
            foreach (int kind in ScanKinds) {
                IntPtr one; uia.CreatePropertyCondition(30003, kind, out one);
                uia.CreateOrCondition(wanted, one, out wanted);
            }
            IntPtr shown; uia.CreatePropertyCondition(30022, false, out shown);
            uia.CreateAndCondition(shown, wanted, out shown);
            INexaCacheRequest scan; uia.CreateCacheRequest(out scan);
            foreach (int id in ScanProps) scan.AddProperty(id);
            bool truncated = false;
            var all = Find(root, shown, scan);
            // A target that scrolled out of view is still found, only slower.
            if (action != "snapshot" && !string.IsNullOrEmpty(targetRid) && targetRid[0] != '@' && !all.Exists(e => Rid(e) == targetRid)) all = Find(root, wanted, scan);

            foreach (var el in all) {
                if (owners.Contains(SeenInt(el, 30002)) && !SeenBool(el, 30022) && SeenBool(el, 30010) && SeenBool(el, 30019)) {
                    if (action == "probe_control" || action == "probe_box" || action == "probe_link" || action == "probe_click" || action == "probe_slider" || action == "probe_document") Console.WriteLine("PRIVATE");
                    else Console.WriteLine(json.Serialize(new Dictionary<string, object> {
                        { "private", true }, { "truncated", false }, { "refs", new object[0] }
                    }));
                    return 0;
                }
            }

            if (action == "restore_window_focus") {
                if (truncated || BoolProp(root, 30019) || !ValidRoot(root, hwnd, ownerId)) return 3;
                long source; uint sourcePid, expectedPid;
                if (!long.TryParse(dir, out source) || !uint.TryParse(pattern, out expectedPid) ||
                    GetForegroundWindow().ToInt64() != source) return 3;
                GetWindowThreadProcessId(new IntPtr(source), out sourcePid);
                if (sourcePid != expectedPid) return 3;
                root.SetFocus();
                if (!ValidRoot(root, hwnd, ownerId)) return 3;
                Console.WriteLine("FOCUSED");
                return 0;
            }
            // One exact link, not the first link with a matching caption. Never use Name, text, HelpText or a nested document.
            if (action == "probe_link" || action == "probe_document") {
                INexaUIAutomationElement doc = null;
                foreach (var e in all) {
                    if (SeenInt(e, 30003) == 50030 && !SeenBool(e,30022) && owners.Contains(SeenInt(e,30002))) { doc=e; break; }
                }
                // During navigation the outgoing Document can disappear before its replacement has a Value.
                // Report only the gap. Invalid addresses, private fields and loss of binding are terminal.
                if (doc != null && BoolProp(doc,30019)) { Console.WriteLine("PRIVATE"); return 0; }
                string documentValue = doc == null ? "" : StrProp(doc,30045);
                if (action == "probe_document" && String.IsNullOrEmpty(documentValue)
                    && ValidRoot(root,hwnd,ownerId) && !BoolProp(root,30019)) {
                    Console.WriteLine("DOCUMENT_PENDING");
                    return 0;
                }
                Uri address;
                if (doc == null) return Stale(action, "PROBE_MISSING");
                if (!BoolProp(doc,30046)) return Stale(action, "PROBE_NOT_READ_ONLY");
                if (BoolProp(doc,30022)) return Stale(action, "PROBE_OFFSCREEN");
                string issue = DocumentIssue(documentValue, out address);
                if (issue != null) return Stale(action, issue);
                string href="", caption="";
                if (action == "probe_link") {
                    if (string.IsNullOrEmpty(targetRid)) return 3;
                    INexaUIAutomationElement link = null;
                    foreach (var e in all) {
                        if (Rid(e)!=targetRid) continue;
                        if (link!=null) return 3;
                        link=e;
                    }
                    if (link==null || !owners.Contains(IntProp(link,30002)) || IntProp(link,30003)!=50005
                        || BoolProp(link,30022) || !BoolProp(link,30010) || BoolProp(link,30019)) return 3;
                    // UIA_ValueValuePropertyId (30045) and UIA_LegacyIAccessibleValuePropertyId (30093).
                    string value=StrProp(link,30045), legacy=StrProp(link,30093);
                    if (value.Length!=0 && legacy.Length!=0 && value!=legacy) return 3;
                    href=value.Length==0 ? legacy : value;
                    caption=StrProp(link,30005);
                    if (href.Length>2048 || Rid(link)!=targetRid || BoolProp(link,30022) || BoolProp(link,30019)
                        || StrProp(link,30045)!=value || StrProp(link,30093)!=legacy || StrProp(link,30005)!=caption) return 3;
                }
                if (!ValidRoot(root,hwnd,ownerId)) return Stale(action, "PROBE_ROOT_CHANGED");
                if (BoolProp(doc,30019) || BoolProp(doc,30022)) return Stale(action, "PROBE_SURFACE_CHANGED");
                if (StrProp(doc,30045)!=address.OriginalString) return Stale(action, "PROBE_ADDRESS_CHANGED");
                Console.WriteLine(json.Serialize(new Dictionary<string,object>{
                    { "host",address.Host }, { "https", address.Scheme == "https" && address.IsDefaultPort }, { "target",href },
                    { "documentAddress",address.OriginalString }, { "caption",caption },
                    { "surfaceText",SurfaceText(all,owners) }
                }));
                return 0;
            }
            if (action == "snapshot") {
                // Only the outer visible document's read-only Value, never links, text or the title.
                // If the outer document has no usable URL, do not fall through to a nested frame.
                string documentHost = "", citationAddress = "", citationRid = "", documentAddress = "";
                INexaUIAutomationElement outerDocument = null;
                string surfaceAddress = "";
                bool cite = dir == "PUBLIC_CITATION" && GetForegroundWindow().ToInt64() == hwnd;
                foreach (var doc in all) {
                    if (SeenInt(doc, 30003) != 50030 || SeenBool(doc, 30022) || !owners.Contains(SeenInt(doc, 30002))) continue;
                    Uri address;
                    if(!SeenBool(doc,30019) && BoolProp(doc,30046)) {
                        string v=StrProp(doc,30045);
                        if (v.StartsWith("http:",StringComparison.OrdinalIgnoreCase) || v.StartsWith("https:",StringComparison.OrdinalIgnoreCase))
                            surfaceAddress=v;
                    }
                    if (!SeenBool(doc, 30019) && BoolProp(doc, 30046)
                        && Uri.TryCreate(StrProp(doc, 30045), UriKind.Absolute, out address)
                        && (address.Scheme == "http" || address.Scheme == "https") && address.UserInfo.Length == 0)
                    {
                        documentHost = address.Host;
                        outerDocument = doc;
                        documentAddress = address.OriginalString;
                        if (cite && address.Scheme == "https" && address.OriginalString.Length <= 600) {
                            citationRid = Rid(doc);
                            citationAddress = address.OriginalString;
                        }
                    }
                    break;
                }
                var sliders = new List<Dictionary<string, object>>();
                // Regardless of paging collect numeric readings. Runtime IDs and geometry stay on this device.
                foreach (var el in all) {
                    int typeId = SeenInt(el, 30003);
                    if ((typeId != 50015 && typeId != 50016) || !owners.Contains(SeenInt(el, 30002))
                        || !Object.Equals(Seen(el, 30022), false) || !SeenBool(el, 30010)
                        || !Object.Equals(ExplicitState(el, 30019), false)) continue;
                    AddSlider(uia,root,el,owners,hwnd,sliders);
                    if (sliders.Count == 8) break;
                }
                var refs = new List<Dictionary<string, object>>();
                var tracks=new HashSet<string>();
                if (sliders.Count>0) {
                    bool ad=PlayingAd(uia,root,all,owners,scan);
                    foreach (var row in sliders) {
                        if (ad) row["adPlaying"]=true;
                        if (row.ContainsKey("runtimeId")) tracks.Add((string)row["runtimeId"]);
                    }
                }
                // Live keyboard focus. Chromium can report HasKeyboardFocus=false on the omnibox edit or put focus
                // on an inner node without patterns; match by RuntimeId, else by the smallest editable ref containing it.
                string focusRid = ""; double[] focusRect = null; string focusEvidence = "NONE";
                try {
                    INexaUIAutomationElement focusedEl; uia.GetFocusedElement(out focusedEl);
                    if (focusedEl != null) {
                        if (!owners.Contains(IntProp(focusedEl, 30002))) focusEvidence = "OTHER_PROCESS";
                        else if (!BoolProp(focusedEl, 30019)) { focusRid = Rid(focusedEl); focusRect = RectProp(focusedEl); }
                    }
                    // After a new tab opens, focus can stay in the previous tab's editor, which has the same place on screen
                    // but is no longer in this window's tree. Typing there would change the wrong document (1135 33cd062f).
                    string focusKind = focusRect == null ? null : KindOf(IntProp(focusedEl, 30003));
                    if (("edit".Equals(focusKind) || "combo".Equals(focusKind) || "document".Equals(focusKind)) && !all.Exists(e => Rid(e) == focusRid)) {
                        focusRid = ""; focusRect = null; focusEvidence = "NONE";
                    }
                } catch { focusEvidence = "UNAVAILABLE"; }
                Dictionary<string, object> containing = null; double containingArea = double.MaxValue;
                int pageOffset=0,pageLimit=256,eligible=0;var page=(val??"0,256").Split(',');
                if(page.Length!=2||!int.TryParse(page[0],out pageOffset)||!int.TryParse(page[1],out pageLimit)||pageOffset<0||pageLimit<1||pageLimit>4096)return 3;
                // Keep the same ordering for every page. Prioritise tracks while the player is visible.
                var ordered=all;
                if (tracks.Count>0) {
                    ordered=all.FindAll(e => SeenInt(e,30003)==50015);
                    ordered.AddRange(all.FindAll(e => SeenInt(e,30003)!=50015));
                }
                foreach (var el in ordered) {
                    if (!owners.Contains(SeenInt(el, 30002)) || SeenBool(el, 30022) || !SeenBool(el, 30010) || SeenBool(el, 30019)) continue;
                    string kind = KindOf(SeenInt(el, 30003));
                    if (SeenInt(el,30003)==50015 && tracks.Contains(Rid(el))) kind="slider";
                    if (kind == null) continue;
                    string name = Seen(el, 30005) as string ?? "";
                    if (IsChrome(el, kind, name)) continue;
                    var pats = new List<string>();
                    if (SeenBool(el, 30031)) pats.Add("invoke");
                    if (SeenBool(el, 30036)) pats.Add("select");
                    if (SeenBool(el, 30041)) pats.Add("toggle");
                    if (SeenBool(el, 30043)) pats.Add("value");
                    if (SeenBool(el, 30034)) pats.Add("scroll");
                    if (kind=="slider") { pats.Clear(); pats.Add("range"); }
                    if (pats.Count == 0) continue;
                    string rid = Rid(el);
                    if (string.IsNullOrEmpty(rid)) continue;
                    if(eligible++<pageOffset)continue;
                    if(refs.Count>=pageLimit){truncated=true;break;}
                    bool hasFocus = SeenBool(el,30008) || (focusRid.Length > 0 && focusRid == rid);
                    if (hasFocus) focusEvidence = "MATCHED";
                    var entry = new Dictionary<string, object> {
                        { "runtimeId", rid }, { "kind", kind }, { "name", name }, { "patterns", pats }, { "focused", hasFocus }
                    };
                    // Match probe_control rounding. Absence of a rectangle is not permission to click.
                    // Keep focus and keyboard semantics even when this provider reports no area.
                    var box = ExplicitState(el,30001) as double[];
                    if (box != null && box.Length >= 4 && (Math.Round(box[2]) <= 0 || Math.Round(box[3]) <= 0))
                        entry.Add("noBounds",true);
                    // Only report state on already eligible controls. Never add an input pattern.
                    if (Object.Equals(ExplicitState(el, 30028), true)) {
                        bool? expanded = Expansion(ExplicitState(el, 30070));
                        if (expanded.HasValue) entry.Add("expanded", expanded.Value);
                    }
                    if (pats.Contains("toggle")) {
                        object state = ExplicitState(el, 30086);
                        // Missing and indeterminate are neither Off nor On.
                        if (state is int && ((int)state == 0 || (int)state == 1))
                            entry.Add("toggled", (int)state == 1);
                    }
                    if (pats.Contains("select")) {
                        object state = ExplicitState(el, 30079);
                        if (state is bool) entry.Add("selected", (bool)state);
                    }
                    if (pats.Contains("scroll")) {
                        var scroll = new Dictionary<string, object>();
                        AddScrollPercent(el, 30053, "horizontalPercent", scroll);
                        AddScrollPercent(el, 30055, "verticalPercent", scroll);
                        if (scroll.Count > 0) entry.Add("scroll", scroll);
                    }
                    refs.Add(entry);
                    if (focusRect != null && focusRect.Length >= 4 && ("edit".Equals(kind) || "combo".Equals(kind) || "document".Equals(kind))) {
                        var r = RectProp(el);
                        if (r != null && r.Length >= 4 && r[2] > 0 && r[3] > 0 && focusRect[0] >= r[0] && focusRect[1] >= r[1]
                                && focusRect[0] + focusRect[2] <= r[0] + r[2] && focusRect[1] + focusRect[3] <= r[1] + r[3]
                                && r[2] * r[3] < containingArea) { containing = entry; containingArea = r[2] * r[3]; }
                    }
                }
                if (!"MATCHED".Equals(focusEvidence) && containing != null) { containing["focused"] = true; focusEvidence = "CONTAINED"; }
                if (!ValidRoot(root, hwnd, ownerId)) return 3;
                // Visible static text (a result display, a heading) is not a control, so refs never showed it and the model
                // had to look at a picture after every click (1135 f6342870). Reading only; skipped for focus checks.
                var texts = new List<string>();
                if (pageOffset == 0 && pageLimit <= 256) {
                    try {
                        INexaUIAutomationElement webPage = null; double[] pageBox = null; double pageArea = 0;
                        foreach (var el in all) {
                            if (SeenBool(el, 30019)) { webPage = null; break; }
                            if (SeenInt(el, 30003) != 50030 || SeenBool(el, 30022) || !owners.Contains(SeenInt(el, 30002)) || !BoolProp(el, 30046)) continue;
                            var r = RectProp(el);
                            if (r != null && r.Length >= 4 && r[2] * r[3] > pageArea) { webPage = el; pageBox = r; pageArea = r[2] * r[3]; }
                        }
                        if (webPage != null) {
                            texts = VisiblePage(webPage, pageBox);
                            var headings = Headings(uia, webPage, pageBox, scan);
                            if (texts.Count + headings.Count > 24) texts.RemoveRange(24 - headings.Count, texts.Count + headings.Count - 24);
                            texts.AddRange(headings);
                        }
                    } catch { }
                    if (texts.Count == 0) try {
                        IntPtr isText, seenNow; uia.CreatePropertyCondition(30003, 50020, out isText);
                        uia.CreatePropertyCondition(30022, false, out seenNow); uia.CreateAndCondition(seenNow, isText, out isText);
                        foreach (var el in Find(root, isText, scan)) {
                            if (texts.Count >= 24) break;
                            if (!owners.Contains(SeenInt(el, 30002)) || SeenBool(el, 30022) || SeenBool(el, 30019)) continue;
                            string label = (Seen(el, 30005) as string ?? "").Trim();
                            if (!System.Text.RegularExpressions.Regex.IsMatch(label, @"[\p{L}\p{N}]") || texts.Contains(label) || refs.Exists(r => label.Equals(r["name"]))) continue;
                            texts.Add(label);
                        }
                    } catch { }
                    if (!ValidRoot(root, hwnd, ownerId)) return 3;
                }
                MarkLocalLinks(uia,outerDocument,owners,refs);
                if(outerDocument!=null && (BoolProp(outerDocument,30022) || BoolProp(outerDocument,30019)
                        || surfaceAddress!=documentAddress || StrProp(outerDocument,30045)!=documentAddress))return 3;
                if (!InspectDocumentEditors(uia,outerDocument,documentAddress,owners,refs)) {
                    Console.WriteLine("{\"private\":true}"); return 0;
                }
                if (!ValidRoot(root,hwnd,ownerId)) return 3;
                var reply = new Dictionary<string, object> {
                    { "private", false }, { "truncated", truncated }, { "refs", refs }, { "focus", focusEvidence }, { "texts", texts }, { "documentHost", documentHost }
                };
                // Only the local parser receives these fields. It forwards a verdict and the host digest.
                reply["documentAddress"]=surfaceAddress;
                reply["surfaceText"]=SurfaceText(all,owners);
                if (sliders.Count > 0) reply["sliders"] = sliders;
                // Read the outer document again, after the text scan. A changed tab, page or
                // private surface must never inherit the URL captured at the beginning.
                if (citationRid.Length > 0 && GetForegroundWindow().ToInt64() == hwnd && ValidRoot(root, hwnd, ownerId)) {
                    var fresh = Find(root, shown, scan);
                    bool sensitive = fresh.Exists(e => owners.Contains(SeenInt(e, 30002))
                        && !SeenBool(e, 30022) && SeenBool(e, 30010) && SeenBool(e, 30019));
                    if (sensitive) { Console.WriteLine("{\"private\":true}"); return 0; }
                    foreach (var doc in fresh) {
                        if (SeenInt(doc, 30003) != 50030 || SeenBool(doc, 30022) || !owners.Contains(SeenInt(doc, 30002))) continue;
                        if (Rid(doc) == citationRid && !BoolProp(doc, 30019) && BoolProp(doc, 30046)
                            && StrProp(doc, 30045) == citationAddress && GetForegroundWindow().ToInt64() == hwnd
                            && ValidRoot(root, hwnd, ownerId)) reply["localCitation"] = citationAddress;
                        break;
                    }
                }
                Console.WriteLine(json.Serialize(reply));
                return 0;
            }

            if (action == "probe_box") {
                if (string.IsNullOrEmpty(targetRid)) {
                    var rb = RectProp(root);
                    if (rb == null || rb.Length < 4 || rb[2] <= 0 || rb[3] <= 0) return 3;
                    Console.WriteLine(json.Serialize(new Dictionary<string, int> {
                        { "l", (int)Math.Round(rb[0]) }, { "t", (int)Math.Round(rb[1]) },
                        { "w", (int)Math.Round(rb[2]) }, { "h", (int)Math.Round(rb[3]) }
                    }));
                    return 0;
                }
                foreach (var el in all) {
                    if (Rid(el) == targetRid) {
                        if (BoolProp(el, 30019)) { Console.WriteLine("PRIVATE"); return 0; }
                        var b = RectProp(el);
                        if (b == null || b.Length < 4 || b[2] <= 0 || b[3] <= 0) return 3;
                        Console.WriteLine(json.Serialize(new Dictionary<string, int> {
                            { "l", (int)Math.Round(b[0]) }, { "t", (int)Math.Round(b[1]) },
                            { "w", (int)Math.Round(b[2]) }, { "h", (int)Math.Round(b[3]) }
                        }));
                        return 0;
                    }
                }
                return 3;
            }

            if (string.IsNullOrEmpty(targetRid)) return 2;
            INexaUIAutomationElement target = null;
            foreach (var el in all) { if (Rid(el) == targetRid) { if (target != null) return 3; target = el; if (pattern!="editor_guard" && pattern!="chain_navigation" && action!="probe_click" && action!="probe_slider") break; } }
            if (action == "probe_slider") {
                if (target==null || IntProp(target,30003)!=50015) return 3;
                bool ad=PlayingAd(uia,root,all,owners,scan);
                string gap;
                var row=ReadRange(uia,root,target,owners,hwnd,val,out gap);
                if (row==null) {
                    if (!ValidRoot(root,hwnd,ownerId) || !owners.Contains(IntProp(target,30002))
                        || Rid(target)!=targetRid || !Flag(target,30010)) return 3;
                    if (Flag(target,30019)) { Console.WriteLine("PRIVATE"); return 0; }
                    Console.WriteLine(Flag(target,30022) ? "HIDDEN" : gap);
                    return 3;
                }
                if (!row.ContainsKey("runtimeId") || !Object.Equals(row["runtimeId"],targetRid)
                    || !ValidRoot(root,hwnd,ownerId)) return 3;
                if (ad) row["adPlaying"]=true;
                if (pattern=="measure_key") {
                    INexaUIAutomationElement focused;
                    uia.GetFocusedElement(out focused);
                    if (focused==null || GetForegroundWindow().ToInt64()!=hwnd ||
                            !owners.Contains(IntProp(focused,30002)) || Flag(focused,30019)) return 3;
                    string focus=Rid(focused);
                    if (String.IsNullOrEmpty(focus)) return 3;
                    row["focusedId"]=focus; // local only, never packed
                }
                Console.WriteLine(json.Serialize(row));
                return 0;
            }
            if (action == "probe_click") return ClickProbe(uia,root,target,owners,hwnd,ownerId,targetRid,pattern,val,json);
            if (target == null && targetRid[0] != '@') return 3;
            int wheel;
            if (action == "invoke" && pattern == "scroll" && int.TryParse(val, out wheel)) {
                // Like a wheel: the innermost control under the point that can scroll. "@x,y" is a point on the screenshot.
                double px, py;
                if (target == null) {
                    var at = targetRid.Substring(1).Split(','); px = int.Parse(at[0]); py = int.Parse(at[1]);
                } else {
                    var tb = RectProp(target); if (tb == null || tb.Length < 4) return 3;
                    px = tb[0] + tb[2] / 2; py = tb[1] + tb[3] / 2;
                }
                double smallest = double.MaxValue; target = null;
                foreach (var el in all) {
                    if (!SeenBool(el, 30034) || !owners.Contains(SeenInt(el, 30002))) continue;
                    var eb = RectProp(el);
                    if (eb == null || eb.Length < 4 || px < eb[0] || py < eb[1] || px > eb[0] + eb[2] || py > eb[1] + eb[3]) continue;
                    object so; el.GetCurrentPattern(10004, out so); var sc = so as INexaScrollPattern; int can = 0;
                    if (sc != null) sc.get_CurrentVerticallyScrollable(out can);
                    if (can != 0 && eb[2] * eb[3] < smallest) { smallest = eb[2] * eb[3]; target = el; }
                }
                if (target == null) return 6;
            }

            if (action == "probe_control") {
                var b = RectProp(target); var rb = RectProp(root);
                if (b == null || rb == null || b.Length < 4 || rb.Length < 4) return 3;
                if (!owners.Contains(IntProp(target, 30002)) || BoolProp(target, 30022) || !ValidRoot(root, hwnd, ownerId)) return 3;
                if (BoolProp(target, 30019)) { Console.WriteLine("PRIVATE"); return 0; }
                string name = StrProp(target, 30005);
                string v = ValueText(target);
                string tog = ToggleText(target);
                string sel = SelectedText(target);
                string positions = EditSelection(target,hwnd,ownerId);
                bool allSelected = EntireValueSelected(target, v, positions);
                bool foc = BoolProp(target, 30008);
                bool en = BoolProp(target, 30010);
                bool pw = BoolProp(target, 30019);
                if (pw) { Console.WriteLine("PRIVATE"); return 0; }
                if (!ValidRoot(root, hwnd, ownerId)) return 3;
                string fp = name + "|" + v + "|" + tog + "|" + sel + "|" + foc + "|" + en + "|sel=" + positions;
                var inspected = new Dictionary<string, object> {
                    { "l", (int)Math.Round(b[0]) }, { "t", (int)Math.Round(b[1]) }, { "w", (int)Math.Round(b[2]) }, { "h", (int)Math.Round(b[3]) },
                    { "cl", (int)Math.Round(rb[0]) }, { "ct", (int)Math.Round(rb[1]) }, { "cw", (int)Math.Round(rb[2]) }, { "ch", (int)Math.Round(rb[3]) },
                    { "enabled", en }, { "pw", pw }, { "fp", fp }, { "val", v }, { "focused", foc }, { "allSelected", allSelected }, { "selection", positions }
                };
                if (pattern=="chain_navigation") {
                    INexaUIAutomationElement focusedElement;
                    uia.GetFocusedElement(out focusedElement);
                    if (String.IsNullOrEmpty(targetRid) || focusedElement==null || !foc || !en
                            || Rid(focusedElement)!=targetRid || !owners.Contains(IntProp(focusedElement,30002))
                            || !Object.Equals(LiveState(focusedElement,30019),false)
                            || !Object.Equals(LiveState(focusedElement,30022),false)
                            || !Object.Equals(LiveState(focusedElement,30008),true)
                            || !Object.Equals(LiveState(focusedElement,30010),true)) return 3;
                    inspected["exactFocus"]=true;
                }
                if (pattern=="editor_guard") {
                    ProbeEditor(uia,target,targetRid,owners,all,inspected);
                    if (!Object.Equals(LiveState(target,30019),false) || !owners.Contains(IntProp(target,30002))) return 3;
                    if (inspected.ContainsKey("exactFocus")) {
                        INexaUIAutomationElement latest;
                        uia.GetFocusedElement(out latest);
                        if (latest==null || Rid(latest)!=targetRid || !owners.Contains(IntProp(latest,30002))
                                || !Object.Equals(LiveState(latest,30019),false) || !BoolProp(target,30008)) return 3;
                    }
                }
                if (!ValidRoot(root,hwnd,ownerId) || targetRid!=Rid(target)) return 3;
                Console.WriteLine(json.Serialize(inspected));
                return 0;
            }

            if (pattern != "invoke" && pattern != "select" && pattern != "toggle" && pattern != "value" && pattern != "scroll") return 2;
            if (!owners.Contains(IntProp(target, 30002)) || BoolProp(target, 30022) || !BoolProp(target, 30010) || BoolProp(target, 30019)) return 3;
            if (!ValidRoot(root, hwnd, ownerId)) return 3;

            string status = "UNVERIFIED";
            if (pattern == "invoke") {
                object o; target.GetCurrentPattern(10000, out o);
                ((INexaInvokePattern)o).Invoke();
                status = "VERIFIED";
            } else if (pattern == "select") {
                object o; target.GetCurrentPattern(10010, out o);
                var sp = (INexaSelectionItemPattern)o; sp.Select();
                for (int w = 0; w < 8; w++) { int s; sp.get_CurrentIsSelected(out s); if (s != 0) { status = "VERIFIED"; break; } Thread.Sleep(40); }
            } else if (pattern == "toggle") {
                object o; target.GetCurrentPattern(10015, out o);
                if (o == null) return 6;
                var tp = (INexaTogglePattern)o; int before; tp.get_CurrentToggleState(out before); sent = true; tp.Toggle();
                for (int w = 0; w < 8; w++) { int after; tp.get_CurrentToggleState(out after); if (after != before) { status = "VERIFIED"; break; } Thread.Sleep(40); }
            } else if (pattern == "value") {
                if (val == null) return 2;
                object o; target.GetCurrentPattern(10002, out o);
                var vp = (INexaValuePattern)o; int ro; vp.get_CurrentIsReadOnly(out ro);
                if (ro == 0) {
                    vp.SetValue(val);
                    for (int w = 0; w < 8; w++) { string cur; vp.get_CurrentValue(out cur); if (string.Equals(cur, val, StringComparison.Ordinal)) { status = "VERIFIED"; break; } Thread.Sleep(40); }
                }
            } else if (pattern == "scroll") {
                object o; target.GetCurrentPattern(10004, out o);
                if (o == null) return 6;
                var scp = (INexaScrollPattern)o; int vs; scp.get_CurrentVerticallyScrollable(out vs);
                double view; scp.get_CurrentVerticalViewSize(out view); var box = RectProp(target); int notches;
                bool counted = int.TryParse(val, out notches);
                if (counted && (vs == 0 || view <= 0 || view >= 100 || box == null || box.Length < 4 || box[3] <= 0)) return 6;
                if (vs != 0) {
                    double before; scp.get_CurrentVerticalScrollPercent(out before);
                    sent = true;
                    // About 100 px per wheel notch; the percentage is of the part of the content outside the view.
                    if (counted) scp.SetScrollPercent(-1, Math.Max(0, Math.Min(100, before + (dir == "up" ? -1 : 1) * notches * 100.0 * view / (box[3] * (100 - view)) * 100)));
                    else scp.Scroll(2, dir == "up" ? 0 : 3);
                    for (int w = 0; w < 8; w++) {
                        double after; scp.get_CurrentVerticalScrollPercent(out after);
                        if (Math.Abs(after - before) > 0.01) {
                            status = "VERIFIED";
                            // The innermost scroller at the point need not be the requested
                            // control. Never attest a child, a coordinate or a private control.
                            if (counted && targetRid.Length > 0 && targetRid[0] != '@' && Rid(target) == targetRid
                                    && before >= 0 && before <= 100 && after >= 0 && after <= 100
                                    && (dir == "down" ? after > before : dir == "up" && after < before)
                                    && ValidRoot(root,hwnd,ownerId) && owners.Contains(IntProp(target,30002))
                                    && IntProp(target,30003) == 50030 && Object.Equals(LiveState(target,30019),false)
                                    && Object.Equals(LiveState(target,30022),false) && BoolProp(target,30010)) {
                                Console.WriteLine(json.Serialize(new Dictionary<string,object>{
                                    {"status",status},{"verticalFrom",before},{"verticalTo",after}}));
                                return 0;
                            }
                            break;
                        }
                        Thread.Sleep(40);
                    }
                }
            }
            Console.WriteLine("{\"status\":\"" + status + "\"}");
            return 0;
        } catch (UnauthorizedAccessException) {
            if (sent) { Console.WriteLine("{\"status\":\"UNVERIFIED\"}"); return 0; }
            return 5;
        } catch {
            if (sent) { Console.WriteLine("{\"status\":\"UNVERIFIED\"}"); return 0; }
            return Stale(action, "PROBE_EXCEPTION");
        } finally {
            if (previousDpi != IntPtr.Zero) SetThreadDpiAwarenessContext(previousDpi);
        }
    }
}
'@

exit [NexaUia3]::Run([long]$env:NEXA_WINDOW, [int]$env:NEXA_WINDOW_PID, $env:NEXA_UIA_ACTION, $env:NEXA_UIA_RUNTIME_ID, $env:NEXA_UIA_PATTERN, $env:NEXA_UIA_VALUE, $env:NEXA_UIA_DIRECTION)
