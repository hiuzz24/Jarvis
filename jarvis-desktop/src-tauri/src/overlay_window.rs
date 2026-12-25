//! Universal fullscreen transparent click-through overlay window.
//! Only enables cursor hit-testing while the physical cursor hovers an active interactive note rect.
use std::sync::{
    atomic::{AtomicBool, Ordering},
    Mutex, OnceLock,
};
use std::time::Instant;
use tauri::{AppHandle, Manager, WebviewUrl, WebviewWindowBuilder, Wry};

pub const OVERLAY: &str = "overlay";

#[derive(Clone, Copy, Debug, PartialEq)]
pub struct InteractiveRect {
    pub x: f64,
    pub y: f64,
    pub w: f64,
    pub h: f64,
}

static INTERACTIVE_RECTS: OnceLock<Mutex<Vec<InteractiveRect>>> = OnceLock::new();
static HIT_TEST_ACTIVE: AtomicBool = AtomicBool::new(false);
static MONITOR_RUNNING: AtomicBool = AtomicBool::new(false);

fn rects_store() -> &'static Mutex<Vec<InteractiveRect>> {
    INTERACTIVE_RECTS.get_or_init(|| Mutex::new(Vec::new()))
}

pub fn point_in_any_rect(px: f64, py: f64, rects: &[InteractiveRect]) -> bool {
    rects.iter().any(|r| {
        r.w > 0.0
            && r.h > 0.0
            && px >= r.x
            && px <= r.x + r.w
            && py >= r.y
            && py <= r.y + r.h
    })
}

pub fn scale_rect(r: InteractiveRect, scale: f64, origin_x: i32, origin_y: i32) -> InteractiveRect {
    InteractiveRect {
        x: origin_x as f64 + r.x * scale,
        y: origin_y as f64 + r.y * scale,
        w: r.w * scale,
        h: r.h * scale,
    }
}

pub fn parse_interactive_rects(json: &str) -> Vec<InteractiveRect> {
    let mut out = Vec::new();
    let mut rest = json;
    while let Some(start) = rest.find('{') {
        let after_start = &rest[start + 1..];
        let Some(end) = after_start.find('}') else { break };
        let obj = &after_start[..end];
        if let (Some(x), Some(y), Some(w), Some(h)) = (
            extract_num(obj, "x"),
            extract_num(obj, "y"),
            extract_num(obj, "w"),
            extract_num(obj, "h"),
        ) {
            if w > 0.0 && h > 0.0 && x.is_finite() && y.is_finite() && w.is_finite() && h.is_finite() {
                out.push(InteractiveRect { x, y, w, h });
            }
        }
        rest = &after_start[end + 1..];
        if out.len() >= 16 {
            break;
        }
    }
    out
}

fn extract_num(obj: &str, key: &str) -> Option<f64> {
    let needle = format!(r#""{key}""#);
    let idx = obj.find(&needle)?;
    let rest = &obj[idx + needle.len()..];
    let colon = rest.find(':')?;
    let after = rest[colon + 1..].trim_start();
    let end = after
        .find(|c: char| !(c.is_ascii_digit() || c == '-' || c == '+' || c == '.' || c == 'e' || c == 'E'))
        .unwrap_or(after.len());
    if end == 0 {
        return None;
    }
    after[..end].parse::<f64>().ok().filter(|v| v.is_finite())
}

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
    fn GetCursorPos(pt: *mut PointI) -> i32;
    fn ShowWindow(hwnd: *mut std::ffi::c_void, cmd: i32) -> i32;
}

#[repr(C)]
#[derive(Default, Clone, Copy)]
struct PointI {
    x: i32,
    y: i32,
}

const HWND_TOPMOST: isize = -1;
const SWP_NOACTIVATE: u32 = 0x0010;
const SWP_SHOWWINDOW: u32 = 0x0040;

pub fn ensure_created(app: &AppHandle<Wry>) {
    if app.get_webview_window(OVERLAY).is_some() {
        return;
    }
    let url = match format!("{}/overlay", crate::gateway::origin()).parse() {
        Ok(u) => u,
        Err(_) => return,
    };
    let builder = WebviewWindowBuilder::new(app, OVERLAY, WebviewUrl::External(url))
        .title("NEXA Overlay")
        .decorations(false)
        .transparent(true)
        .background_color(tauri::webview::Color(0, 0, 0, 0))
        .always_on_top(true)
        .skip_taskbar(true)
        .content_protected(false)
        .shadow(false)
        .resizable(false)
        .focused(false)
        .visible(false)
        .initialization_script("Object.defineProperty(window,'__nexaOverlayHost',{value:true});")
        .on_new_window(|_, _| tauri::webview::NewWindowResponse::Deny)
        .on_navigation(crate::same_origin_guard);
    let builder = if crate::preview() {
        builder.data_directory(
            std::path::PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("target/orb-preview-overlay-webview"),
        )
    } else {
        builder
    };
    if let Ok(win) = builder.build() {
        let _ = win.set_ignore_cursor_events(true);
        let _ = crate::tray_host::capture_visible(&win);
        fit_orb_monitor(&win, false);
    }
}

/// Notes belong on the monitor the Owner put the Orb on, not always on the primary one.
fn orb_monitor(win: &tauri::WebviewWindow<Wry>) -> Option<tauri::Monitor> {
    win.get_webview_window(crate::MAIN)
        .and_then(|orb| orb.current_monitor().ok().flatten())
        .or_else(|| win.primary_monitor().ok().flatten())
        .or_else(|| win.current_monitor().ok().flatten())
}

/// Physical desktop rect to the overlay's own CSS pixels; the inverse of `scale_rect`.
pub fn unscale_rect(r: InteractiveRect, scale: f64, origin_x: i32, origin_y: i32) -> InteractiveRect {
    InteractiveRect {
        x: (r.x - origin_x as f64) / scale,
        y: (r.y - origin_y as f64) / scale,
        w: r.w / scale,
        h: r.h / scale,
    }
}

fn orb_rect(win: &tauri::WebviewWindow<Wry>) -> Option<InteractiveRect> {
    let orb = win.get_webview_window(crate::MAIN)?;
    let (m, p, s) = (orb_monitor(win)?, orb.outer_position().ok()?, orb.outer_size().ok()?);
    let physical = InteractiveRect { x: p.x as f64, y: p.y as f64, w: s.width as f64, h: s.height as f64 };
    Some(unscale_rect(physical, m.scale_factor(), m.position().x, m.position().y))
}

fn fit_orb_monitor(win: &tauri::WebviewWindow<Wry>, show: bool) {
    let Some(m) = orb_monitor(win) else { return };
    let pos = m.position();
    let size = m.size();
    if let Ok(hwnd) = win.hwnd() {
        let flags = SWP_NOACTIVATE | if show { SWP_SHOWWINDOW } else { 0 };
        // Twice: entering a monitor with another DPI makes Windows resize the window after the first call.
        for _ in 0..2 {
            unsafe {
                SetWindowPos(
                    hwnd.0,
                    HWND_TOPMOST as *mut std::ffi::c_void,
                    pos.x,
                    pos.y,
                    size.width as i32,
                    size.height as i32,
                    flags,
                );
            }
        }
    } else {
        let _ = win.set_position(*pos);
        let _ = win.set_size(*size);
        if show {
            let _ = win.show();
        }
    }
}

fn start_hit_test_monitor(app: AppHandle<Wry>) {
    if MONITOR_RUNNING.swap(true, Ordering::AcqRel) {
        return;
    }
    std::thread::Builder::new()
        .name("nexa-overlay-hit".into())
        .spawn(move || {
            loop {
                std::thread::sleep(std::time::Duration::from_millis(30));
                if crate::tray_host::QUITTING.load(Ordering::Acquire) {
                    break;
                }
                let Some(win) = app.get_webview_window(OVERLAY) else {
                    break;
                };
                if !win.is_visible().unwrap_or(false) {
                    if HIT_TEST_ACTIVE.swap(false, Ordering::AcqRel) {
                        let _ = win.set_ignore_cursor_events(true);
                    }
                    break;
                }
                let rects = rects_store().lock().map(|g| g.clone()).unwrap_or_default();
                if rects.is_empty() {
                    if HIT_TEST_ACTIVE.swap(false, Ordering::AcqRel) {
                        let _ = win.set_ignore_cursor_events(true);
                    }
                    continue;
                }
                let mut pt = PointI::default();
                let ok = unsafe { GetCursorPos(&mut pt) != 0 };
                let inside = ok && point_in_any_rect(pt.x as f64, pt.y as f64, &rects);
                let prev = HIT_TEST_ACTIVE.swap(inside, Ordering::AcqRel);
                if inside != prev {
                    let handle = app.clone();
                    let _ = app.run_on_main_thread(move || {
                        if let Some(w) = handle.get_webview_window(OVERLAY) {
                            let _ = w.set_ignore_cursor_events(!inside);
                        }
                    });
                }
            }
            MONITOR_RUNNING.store(false, Ordering::Release);
        })
        .ok();
}

pub fn set_regions(app: &AppHandle<Wry>, raw_json: &str) {
    let logical_rects = parse_interactive_rects(raw_json);
    let (scale, ox, oy) = app
        .get_webview_window(OVERLAY)
        .and_then(|w| {
            let m = w.current_monitor().ok().flatten()?;
            let p = m.position();
            Some((m.scale_factor(), p.x, p.y))
        })
        .unwrap_or((1.0, 0, 0));
    let physical: Vec<InteractiveRect> = logical_rects
        .into_iter()
        .map(|r| scale_rect(r, scale, ox, oy))
        .collect();
    if let Ok(mut guard) = rects_store().lock() {
        *guard = physical;
    }
    if !raw_json.trim().is_empty() {
        start_hit_test_monitor(app.clone());
    }
}

pub fn push_state(app: &AppHandle<Wry>, payload_json: String) {
    let handle = app.clone();
    let _ = app.run_on_main_thread(move || {
        ensure_created(&handle);
        let Some(win) = handle.get_webview_window(OVERLAY) else {
            return;
        };
        fit_orb_monitor(&win, true);
        let orb = orb_rect(&win).map_or("null".to_owned(), |r| {
            format!("{{x:{},y:{},w:{},h:{}}}", r.x, r.y, r.w, r.h)
        });
        let script = format!(
            "window.__nexaOrb={orb};\
             window.dispatchEvent(new CustomEvent('nexa-overlay-state',{{detail:{payload_json}}}));"
        );
        let _ = win.eval(&script);
        start_hit_test_monitor(handle.clone());
    });
}

/// Immediately clears all interactive rects, restores click-through, notifies the
/// overlay webview to clear SVG/notes/cursor, and hides the overlay HWND.
/// Returns elapsed microseconds for acceptance latency verification.
pub fn clear_now(app: &AppHandle<Wry>) -> u128 {
    let started = Instant::now();
    if let Ok(mut guard) = rects_store().lock() {
        guard.clear();
    }
    HIT_TEST_ACTIVE.store(false, Ordering::Release);
    let (tx, rx) = std::sync::mpsc::sync_channel::<()>(1);
    let handle = app.clone();
    let dispatched = app.run_on_main_thread(move || {
        if let Some(win) = handle.get_webview_window(OVERLAY) {
            let _ = win.set_ignore_cursor_events(true);
            if let Ok(hwnd) = win.hwnd() {
                unsafe {
                    ShowWindow(hwnd.0, 0);
                }
            }
            let _ = win.hide();
            let _ = win.eval("window.dispatchEvent(new Event('nexa-overlay-clear'));");
        }
        let _ = tx.send(());
    });
    if dispatched.is_ok() {
        let _ = rx.recv_timeout(std::time::Duration::from_millis(80));
    }
    started.elapsed().as_micros()
}

pub fn is_visible(app: &AppHandle<Wry>) -> bool {
    app.get_webview_window(OVERLAY)
        .is_some_and(|w| w.is_visible().unwrap_or(false))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn hit_tests_interactive_note_rects_and_ignores_outside() {
        let rects = vec![InteractiveRect { x: 100.0, y: 200.0, w: 260.0, h: 90.0 }];
        assert!(point_in_any_rect(100.0, 200.0, &rects));
        assert!(point_in_any_rect(220.0, 240.0, &rects));
        assert!(point_in_any_rect(360.0, 290.0, &rects));
        assert!(!point_in_any_rect(99.0, 240.0, &rects));
        assert!(!point_in_any_rect(220.0, 291.0, &rects));
        assert!(!point_in_any_rect(500.0, 500.0, &rects));
    }

    #[test]
    fn scales_logical_note_rects_to_physical_dpi_coords() {
        let r = InteractiveRect { x: 120.0, y: 80.0, w: 260.0, h: 64.0 };
        let phys = scale_rect(r, 1.5, -1920, 0);
        assert_eq!(phys.x, -1740.0);
        assert_eq!(phys.y, 120.0);
        assert_eq!(phys.w, 390.0);
        assert_eq!(phys.h, 96.0);
        assert_eq!(unscale_rect(phys, 1.5, -1920, 0), r);
    }

    #[test]
    fn parses_valid_rects_and_skips_invalid_entries() {
        let parsed = parse_interactive_rects(
            r#"[{"x":10,"y":20,"w":100,"h":40},{"x":1,"y":2,"w":0,"h":10},{"x":5,"y":6,"w":50,"h":30}]"#,
        );
        assert_eq!(parsed.len(), 2);
        assert_eq!(parsed[0], InteractiveRect { x: 10.0, y: 20.0, w: 100.0, h: 40.0 });
        assert_eq!(parsed[1], InteractiveRect { x: 5.0, y: 6.0, w: 50.0, h: 30.0 });
    }
}
