//! Top-edge Skydive Pure Orb dock positioning (Left / Center / Right snap, top: 14px).
//! All placement preserves a crisp DPI-aware work-area margin and never steals focus on passive resize.
use std::sync::{
    atomic::{AtomicU64, Ordering},
    Mutex,
};
use tauri::{AppHandle, Manager, WebviewWindow, Wry};
use crate::{AMBIENT_OPEN, MAIN};

pub const TOP_MARGIN: f64 = 14.0;
pub const SIDE_MARGIN: f64 = 16.0;
pub const ORB_FOOTPRINT_W: f64 = 128.0; // 48px orb + hover micro buttons room + aura breathing room
pub const ORB_FOOTPRINT_H: f64 = 72.0;

#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Area {
    pub x: i32,
    pub y: i32,
    pub w: i32,
    pub h: i32,
    pub scale: f64,
}

#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Frame {
    pub x: i32,
    pub y: i32,
    pub w: i32,
    pub h: i32,
}

#[derive(Clone, Copy, Debug, PartialEq)]
pub struct FreePoint { pub x:f64, pub y:f64 }

pub fn free_point(a:Area, f:Frame)->FreePoint {
    FreePoint{x:((f.x as f64-a.x as f64)/a.w.max(1) as f64).clamp(0.0,1.0),y:((f.y as f64-a.y as f64)/a.h.max(1) as f64).clamp(0.0,1.0)}
}
pub fn fit_free_dock(a:Area,w:f64,h:f64,p:FreePoint)->Frame {
    let mut f=fit_top_dock(a,w,h,"left");
    f.x=(a.x+(p.x*a.w as f64).round() as i32).clamp(a.x,a.x+a.w-f.w);
    f.y=(a.y+(p.y*a.h as f64).round() as i32).clamp(a.y,a.y+a.h-f.h);f
}

#[derive(Clone)]
struct Request {
    w: f64,
    h: f64,
    pos: String,
    frame: Frame,
    free: Option<FreePoint>,
}

#[derive(Default)]
pub struct Placement {
    current: Mutex<Option<Request>>,
    drag: AtomicU64,
}

pub fn normalize_dock_pos(raw: &str) -> &'static str {
    match raw {
        "left" => "left",
        "right" => "right",
        _ => "center",
    }
}

pub fn snap_ratio(center_x: f64, area_x: f64, area_w: f64) -> &'static str {
    if area_w <= 0.0 || !center_x.is_finite() {
        return "center";
    }
    let ratio = (center_x - area_x) / area_w;
    if ratio < 0.33 {
        "left"
    } else if ratio > 0.67 {
        "right"
    } else {
        "center"
    }
}

pub fn fit_top_dock(area: Area, width: f64, height: f64, pos: &str) -> Frame {
    let px = |value: f64| (value * area.scale).round() as i32;
    let w = px(width.clamp(120.0, 460.0)).min(area.w);
    let h = px(height.clamp(68.0, 320.0)).min(area.h);
    let side = px(SIDE_MARGIN);
    let top = px(TOP_MARGIN);
    let right = area.x + area.w;
    let x = match normalize_dock_pos(pos) {
        "left" => area.x + side,
        "right" => right - w - side,
        _ => area.x + (area.w - w) / 2,
    }
    .clamp(area.x, right - w);
    let y = (area.y + top).clamp(area.y, area.y + area.h - h);
    Frame { x, y, w, h }
}

// Set size and position in one compositor operation (SWP_NOACTIVATE | SWP_NOZORDER).
#[link(name = "user32")]
extern "system" {
    fn SetWindowPos(
        hwnd: *mut std::ffi::c_void,
        after: *mut std::ffi::c_void,
        x: i32,
        y: i32,
        cx: i32,
        cy: i32,
        flags: u32,
    ) -> i32;
}

fn place(win: &WebviewWindow<Wry>, x: i32, y: i32, w: i32, h: i32) {
    if let Ok(hwnd) = win.hwnd() {
        let moved = unsafe { SetWindowPos(hwnd.0, std::ptr::null_mut(), x, y, w, h, 0x0014) };
        if moved != 0 {
            return;
        }
    }
    let _ = win.set_size(tauri::PhysicalSize::new(w as u32, h as u32));
    let _ = win.set_position(tauri::PhysicalPosition::new(x, y));
}

pub fn can_drag(open: bool, visible: bool, focused: bool) -> bool {
    open && visible && focused
}

fn monitor_area(monitor: &tauri::Monitor) -> Area {
    let a = monitor.work_area();
    Area {
        x: a.position.x,
        y: a.position.y,
        w: a.size.width as i32,
        h: a.size.height as i32,
        scale: monitor.scale_factor(),
    }
}

fn area(win: &WebviewWindow<Wry>) -> Option<Area> {
    let monitor = win
        .current_monitor()
        .ok()
        .flatten()
        .or_else(|| win.primary_monitor().ok().flatten())?;
    Some(monitor_area(&monitor))
}

type Preferences = std::sync::Arc<Mutex<crate::gateway::UiPreferences>>;

fn configured_pos(win: &WebviewWindow<Wry>) -> &'static str {
    win.try_state::<Preferences>()
        .and_then(|prefs| prefs.lock().ok().map(|p| normalize_dock_pos(&p.dock_position)))
        .unwrap_or("center")
}

fn save_pos(win: &WebviewWindow<Wry>, pos: &'static str, free:Option<FreePoint>) {
    let Some(prefs) = win.try_state::<Preferences>() else { return };
    let prefs = prefs.inner().clone();
    // Publish the anchor synchronously before a toggle/resize can read it.
    if let Ok(mut p) = prefs.lock() { p.dock_position = pos.to_string();p.dock_x=free.map(|p|p.x);p.dock_y=free.map(|p|p.y); }
    if crate::preview() { return; }
    std::thread::spawn(move || {
        if let Ok(p) = prefs.lock() { crate::gateway::save_preferences(&p); }
    });
}

pub fn resize_anchor(previous: Option<(&str, Frame, Option<FreePoint>)>, actual: Option<Frame>, area: Area, fallback: &str, configured:Option<FreePoint>) -> (&'static str,Option<FreePoint>) {
    if let Some((pos,expected,free))=previous {
        if let Some(live)=actual {
            if (i64::from(live.x)-i64::from(expected.x)).abs()>2 || (i64::from(live.y)-i64::from(expected.y)).abs()>2 {
                return ("center",Some(free_point(area,live)));
            }
        }
        return (normalize_dock_pos(pos),free);
    }
    (normalize_dock_pos(fallback),configured)
}

fn runtime_pos(win:&WebviewWindow<Wry>,a:Area,fallback:&str)->(&'static str,Option<FreePoint>) {
    let previous=win.state::<Placement>().current.lock().ok().and_then(|p|p.clone());
    let configured=win.try_state::<Preferences>().and_then(|prefs|prefs.lock().ok().and_then(|p|p.dock_x.zip(p.dock_y).map(|(x,y)|FreePoint{x,y})));
    let actual=match(win.outer_position(),win.outer_size()){
        (Ok(p),Ok(s))=>Some(Frame{x:p.x,y:p.y,w:s.width as i32,h:s.height as i32}),_=>None,
    };
    resize_anchor(previous.as_ref().map(|p|(p.pos.as_str(),p.frame,p.free)),actual,a,fallback,configured)
}

pub fn login(app: &AppHandle<Wry>) {
    let handle = app.clone();
    let _ = app.run_on_main_thread(move || {
        let Some(win) = handle.get_webview_window(MAIN) else {
            return;
        };
        let Some(a) = area(&win) else {
            return;
        };
        let position = handle.state::<Placement>();
        AMBIENT_OPEN.store(false, Ordering::Release);
        position.drag.store(0, Ordering::Release);
        if let Ok(mut state) = position.current.lock() {
            *state = None;
        }
        let w = ((420.0 * a.scale).round() as i32).min(a.w);
        let h = ((540.0 * a.scale).round() as i32).min(a.h);
        place(&win, a.x + (a.w - w) / 2, a.y + (a.h - h) / 2, w, h);
    });
}

fn apply(win: &WebviewWindow<Wry>, w: f64, h: f64, pos: &str, persist: bool) {
    apply_at(win,w,h,pos,None,persist);
}
fn apply_at(win: &WebviewWindow<Wry>, w:f64,h:f64,pos:&str,free:Option<FreePoint>,persist:bool) {
    if !win.is_visible().unwrap_or(false) && !persist {
        return;
    }
    let Some(a) = area(win) else {
        return;
    };
    let norm = normalize_dock_pos(pos);
    let f = match free {Some(p)=>fit_free_dock(a,w,h,p),None=>fit_top_dock(a,w,h,norm)};
    let position = win.state::<Placement>();
    if let Ok(mut state) = position.current.lock() {
        *state = Some(Request {
            w,
            h,
            pos: norm.to_owned(),
            frame: f,
            free,
        });
    }
    AMBIENT_OPEN.store(true, Ordering::Release);
    place(win, f.x, f.y, f.w, f.h);
    if persist {
        save_pos(win, norm, free);
    }
    let _ = win.eval(format!(
        "window.dispatchEvent(new CustomEvent('nexa-dock-snap',{{detail:{{pos:'{norm}',settled:{persist}}}}}));"
    ));
}

pub fn snap(app: &AppHandle<Wry>, pos: &str, persist: bool) {
    let handle = app.clone();
    let norm = normalize_dock_pos(pos);
    let _ = app.run_on_main_thread(move || {
        let Some(win) = handle.get_webview_window(MAIN) else {
            return;
        };
        let (w, h) = handle
            .state::<Placement>()
            .current
            .lock()
            .ok()
            .and_then(|s| s.as_ref().map(|r| (r.w, r.h)))
            .unwrap_or((ORB_FOOTPRINT_W, ORB_FOOTPRINT_H));
        apply(&win, w, h, norm, persist);
    });
}

pub fn resize(app: &AppHandle<Wry>, w: f64, h: f64, mode: &str) {
    let handle = app.clone();
    let requested = if matches!(mode, "left" | "center" | "right") {
        Some(mode.to_owned())
    } else {
        None
    };
    let _ = app.run_on_main_thread(move || {
        let Some(win) = handle.get_webview_window(MAIN) else {
            return;
        };
        if handle.state::<Placement>().drag.load(Ordering::Acquire) != 0 { return; }
        let Some(a) = area(&win) else { return };
        let fallback = requested.as_deref().unwrap_or_else(|| configured_pos(&win));
        let (pos,free) = runtime_pos(&win, a, fallback);
        apply_at(&win, w, h, pos, free, false);
    });
}

pub fn ensure_top_dock(win: &WebviewWindow<Wry>) {
    let Some(a) = area(win) else { return };
    let (pos,free) = runtime_pos(win, a, configured_pos(win));
    let (w, h) = win
        .state::<Placement>()
        .current
        .lock()
        .ok()
        .and_then(|s| s.as_ref().map(|r| (r.w, r.h)))
        .unwrap_or((ORB_FOOTPRINT_W, ORB_FOOTPRINT_H));
    apply_at(win, w, h, pos, free, false);
}

pub fn refresh(app: &AppHandle<Wry>) {
    let current = app
        .state::<Placement>()
        .current
        .lock()
        .ok()
        .and_then(|s| s.clone());
    if let Some(req) = current {
        resize(app, req.w, req.h, &req.pos);
    }
}

pub fn drag(win: &WebviewWindow<Wry>) {
    win.state::<Placement>().drag.store(1, Ordering::Release);
    let _ = win.start_dragging();
    moved(win.app_handle());
}

// Save the final free position after button release; presets remain explicit menu choices.
pub fn moved(app: &AppHandle<Wry>) {
    let Some(state) = app.try_state::<Placement>() else {
        return;
    };
    let mut n = state.drag.load(Ordering::Acquire);
    loop {
        if n == 0 {
            return;
        }
        match state
            .drag
            .compare_exchange_weak(n, n + 1, Ordering::AcqRel, Ordering::Acquire)
        {
            Ok(_) => break,
            Err(actual) => n = actual,
        }
    }
    if n != 1 {
        return;
    }
    let handle = app.clone();
    std::thread::spawn(move || {
        let state = handle.state::<Placement>();
        loop {
            let previous = state.drag.load(Ordering::Acquire);
            if previous == 0 {
                return;
            }
            std::thread::sleep(std::time::Duration::from_millis(160));
            // A pause while holding the button is not the end of a drag.
            if unsafe { windows_sys::Win32::UI::Input::KeyboardAndMouse::GetAsyncKeyState(
                windows_sys::Win32::UI::Input::KeyboardAndMouse::VK_LBUTTON as i32) } < 0 { continue; }
            if state
                .drag
                .compare_exchange(previous, 0, Ordering::AcqRel, Ordering::Acquire)
                .is_ok()
            {
                break;
            }
        }
        let next = handle.clone();
        let _ = handle.run_on_main_thread(move || {
            let Some(win) = next.get_webview_window(MAIN) else {
                return;
            };
            let Some(a) = area(&win) else {
                return;
            };
            let live=match(win.outer_position(),win.outer_size()){
                (Ok(p),Ok(s))=>Frame{x:p.x,y:p.y,w:s.width as i32,h:s.height as i32},_=>return,
            };
            let point=free_point(a,live);
            let (w, h) = next
                .state::<Placement>()
                .current
                .lock()
                .ok()
                .and_then(|s| s.as_ref().map(|r| (r.w, r.h)))
                .unwrap_or((ORB_FOOTPRINT_W, ORB_FOOTPRINT_H));
            apply_at(&win, w, h, "center", Some(point), true);
        });
    });
}

#[cfg(test)]
mod tests {
    use super::*;

    const PRIMARY: Area = Area { x: 0, y: 0, w: 1920, h: 1032, scale: 1.0 };

    #[test]
    fn top_edge_snap_positions_left_center_right_at_top_14px() {
        let left = fit_top_dock(PRIMARY, 128.0, 72.0, "left");
        let center = fit_top_dock(PRIMARY, 128.0, 72.0, "center");
        let right = fit_top_dock(PRIMARY, 128.0, 72.0, "right");
        assert_eq!((left.x, left.y), (16, 14));
        assert_eq!((center.x, center.y), (896, 14));
        assert_eq!((right.x, right.y), (1776, 14));
    }

    #[test]
    fn snap_ratio_splits_work_area_into_thirds() {
        assert_eq!(snap_ratio(200.0, 0.0, 1920.0), "left");
        assert_eq!(snap_ratio(960.0, 0.0, 1920.0), "center");
        assert_eq!(snap_ratio(1700.0, 0.0, 1920.0), "right");
        assert_eq!(snap_ratio(-1700.0, -1920.0, 1920.0), "left");
        assert_eq!(snap_ratio(-200.0, -1920.0, 1920.0), "right");
    }

    #[test]
    fn dpi_aware_top_dock_scales_margins_and_dimensions() {
        for scale in [1.0, 1.25, 1.5, 2.0] {
            let a = Area { x: -2560, y: 0, w: 2560, h: 1400, scale };
            let f = fit_top_dock(a, 420.0, 72.0, "center");
            assert_eq!(f.y, (TOP_MARGIN * scale).round() as i32);
            assert_eq!(f.w, (420.0 * scale).round() as i32);
            assert!(((f.x + f.w / 2) - (a.x + a.w / 2)).abs() <= 1);
        }
    }

    #[test]
    fn resize_keeps_anchor_over_stale_renderer_position() {
        for anchor in ["left","center","right"] {
            let f=fit_top_dock(PRIMARY,128.0,72.0,anchor);
            assert_eq!(resize_anchor(Some((anchor,f,None)),Some(f),PRIMARY,"center",None),(anchor,None));
        }
    }
    #[test]
    fn free_position_survives_expand_collapse_and_restored_preferences() {
        for scale in [1.0,1.25,1.5,2.0] {
            let a=Area{x:-2560,y:0,w:2560,h:1400,scale};let moved=Frame{x:-2200,y:217,w:128,h:72};
            let point=free_point(a,moved);
            for width in [128.0,420.0,128.0] {let f=fit_free_dock(a,width,94.0,point);assert_eq!((f.x,f.y),(-2200,217));}
            assert_eq!(resize_anchor(None,None,a,"center",Some(point)).1,Some(point));
        }
    }
    #[test]
    fn external_move_is_adopted_and_free_frames_stay_in_work_area() {
        let center=fit_top_dock(PRIMARY,128.0,72.0,"center");let live=Frame{x:73,y:211,..center};
        let (_,point)=resize_anchor(Some(("center",center,None)),Some(live),PRIMARY,"center",None);
        let resized=fit_free_dock(PRIMARY,420.0,94.0,point.unwrap());assert_eq!((resized.x,resized.y),(73,211));
        let clamped=fit_free_dock(PRIMARY,420.0,94.0,FreePoint{x:1.0,y:1.0});assert_eq!(clamped.x+clamped.w,1920);assert_eq!(clamped.y+clamped.h,1032);
    }
    #[test]
    fn drag_gate_requires_open_visible_focused() {
        assert!(can_drag(true, true, true));
        assert!(!can_drag(false, true, true));
        assert!(!can_drag(true, false, true));
        assert!(!can_drag(true, true, false));
    }
}
