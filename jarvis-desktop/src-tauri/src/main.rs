#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

mod gateway;

use std::{
    net::TcpListener,
    os::windows::process::CommandExt,
    path::PathBuf,
    process::Command,
    sync::{
        atomic::{AtomicBool, AtomicU64, AtomicU8, Ordering},
        Arc, Mutex,
    },
};
use tauri::{
    menu::{CheckMenuItem, Menu, MenuItem},
    tray::TrayIconBuilder,
    AppHandle, Manager, WebviewUrl, WebviewWindowBuilder, WindowEvent, Wry,
};

pub const MAIN: &str = "main";
pub const AMBIENT: &str = "ambient";
const NO_WINDOW: u32 = 0x08000000;
const EDGE_MARGIN_PX: f64 = 8.0;
const ANCHOR_MARGIN_PX: f64 = 20.0;
const BOTTOM_SNAP_THRESHOLD_PX: f64 = 48.0;

pub static AMBIENT_OPEN: AtomicBool = AtomicBool::new(false);
pub static AMBIENT_POSITIONED: AtomicBool = AtomicBool::new(false);
pub static AMBIENT_PROGRAMMATIC_MOVE: AtomicBool = AtomicBool::new(false);
pub static PROGRAMMATIC_MOVE_GEN: AtomicU64 = AtomicU64::new(0);
pub static AMBIENT_MOVE_GEN: AtomicU64 = AtomicU64::new(0);
static LAST_AMBIENT_SIZE: Mutex<(f64, f64)> = Mutex::new((384.0, 154.0));

#[derive(Clone, Copy, Debug, PartialEq)]
pub struct LogicalRect {
    pub x: f64,
    pub y: f64,
    pub width: f64,
    pub height: f64,
}

#[derive(Clone, Copy, Debug, PartialEq)]
pub struct LogicalPoint {
    pub x: f64,
    pub y: f64,
}

pub fn clamp_ambient_size(width: f64, height: f64) -> (f64, f64) {
    let safe_w = if width.is_finite() { width } else { 384.0 };
    let safe_h = if height.is_finite() { height } else { 154.0 };
    (safe_w.clamp(180.0, 760.0), safe_h.clamp(48.0, 460.0))
}

pub fn work_area_to_logical(
    pos_x: i32,
    pos_y: i32,
    width: u32,
    height: u32,
    scale_factor: f64,
) -> LogicalRect {
    let scale = if scale_factor.is_finite() && scale_factor > 0.0 {
        scale_factor
    } else {
        1.0
    };
    LogicalRect {
        x: pos_x as f64 / scale,
        y: pos_y as f64 / scale,
        width: width as f64 / scale,
        height: height as f64 / scale,
    }
}

pub fn clamp_point_to_work_area(
    point: LogicalPoint,
    win_w: f64,
    win_h: f64,
    area: LogicalRect,
) -> LogicalPoint {
    let min_x = area.x + EDGE_MARGIN_PX;
    let max_x = (area.x + area.width - win_w - EDGE_MARGIN_PX).max(min_x);
    let min_y = area.y + EDGE_MARGIN_PX;
    let max_y = (area.y + area.height - win_h - EDGE_MARGIN_PX).max(min_y);
    LogicalPoint {
        x: point.x.clamp(min_x, max_x),
        y: point.y.clamp(min_y, max_y),
    }
}

pub fn compute_start_position(
    pos_mode: &str,
    win_w: f64,
    win_h: f64,
    area: LogicalRect,
) -> LogicalPoint {
    let x = if pos_mode == "bottom-right" {
        area.x + area.width - win_w - ANCHOR_MARGIN_PX
    } else {
        area.x + (area.width - win_w) / 2.0
    };
    let y = area.y + area.height - win_h - ANCHOR_MARGIN_PX;
    clamp_point_to_work_area(LogicalPoint { x, y }, win_w, win_h, area)
}

fn rect_contains_point(area: LogicalRect, x: f64, y: f64) -> bool {
    x >= area.x && x < area.x + area.width && y >= area.y && y < area.y + area.height
}

pub fn find_containing_work_area(
    point: LogicalPoint,
    win_w: f64,
    win_h: f64,
    areas: &[LogicalRect],
) -> Option<LogicalRect> {
    areas
        .iter()
        .copied()
        .find(|area| rect_contains_point(*area, point.x, point.y))
        .or_else(|| {
            let cx = point.x + win_w * 0.5;
            let cy = point.y + win_h * 0.5;
            areas
                .iter()
                .copied()
                .find(|area| rect_contains_point(*area, cx, cy))
        })
}

pub fn resolve_ambient_open_position(
    saved: Option<LogicalPoint>,
    pos_mode: &str,
    win_w: f64,
    win_h: f64,
    areas: &[LogicalRect],
    fallback_area: LogicalRect,
) -> LogicalPoint {
    if let Some(pt) = saved {
        if let Some(area) = find_containing_work_area(pt, win_w, win_h, areas) {
            return clamp_point_to_work_area(pt, win_w, win_h, area);
        }
    }
    compute_start_position(pos_mode, win_w, win_h, fallback_area)
}

/// Computes next Ambient position during resize without snapping back to defaults.
/// When anchored near the bottom edge, expands upward so the bottom edge stays fixed.
pub fn compute_resize_position(
    current: LogicalPoint,
    prev_w: f64,
    prev_h: f64,
    next_w: f64,
    next_h: f64,
    area: LogicalRect,
) -> LogicalPoint {
    let _ = prev_w;
    let cur_bottom = current.y + prev_h;
    let dist_to_bottom = (area.y + area.height) - cur_bottom;
    let overflows_bottom = current.y + next_h > area.y + area.height - EDGE_MARGIN_PX;
    let target_y = if dist_to_bottom <= BOTTOM_SNAP_THRESHOLD_PX || overflows_bottom {
        cur_bottom - next_h
    } else {
        current.y
    };
    clamp_point_to_work_area(LogicalPoint { x: current.x, y: target_y }, next_w, next_h, area)
}

#[derive(Clone)]
pub struct TrayUi {
    pub status: MenuItem<Wry>,
    pub always_listening: CheckMenuItem<Wry>,
}

pub fn request_exit(app:&AppHandle<Wry>){
    if let Some(window)=app.get_webview_window(MAIN){let _=window.eval("window.dispatchEvent(new Event('nexa-exit'));");}
    let app=app.clone();std::thread::spawn(move||{std::thread::sleep(std::time::Duration::from_secs(3));app.exit(0);});
}

pub fn show(app: &AppHandle<Wry>) {
    if let Some(window) = app.get_webview_window(MAIN) {
        let _ = window.unminimize();
        let _ = window.show();
        let _ = window.eval("window.dispatchEvent(new CustomEvent('nexa-window-visibility',{detail:true}));");
        let _ = window.set_focus();
    }
}

pub fn hide_window(app: &AppHandle<Wry>, label: &str) {
    if label == AMBIENT {
        AMBIENT_OPEN.store(false, Ordering::Release);
    }
    if let Some(window) = app.get_webview_window(label) {
        let _ = window.hide();
        let _ = window.eval("window.dispatchEvent(new CustomEvent('nexa-window-visibility',{detail:false}));");
    }
}

pub fn open_workspace(app: &AppHandle<Wry>, route: Option<&str>) {
    let handle = app.clone();
    let target_route = route.map(str::to_string);
    let _ = app.run_on_main_thread(move || {
        hide_window(&handle, AMBIENT);
        if let Some(window) = handle.get_webview_window(MAIN) {
            if let Some(path) = target_route {
                let js = format!(
                    "window.dispatchEvent(new CustomEvent('nexa-navigate', {{ detail: '{path}' }}));"
                );
                let _ = window.eval(&js);
            }
            let _ = window.unminimize();
            let _ = window.show();
            let _ = window.eval("window.dispatchEvent(new CustomEvent('nexa-window-visibility',{detail:true}));");
            let _ = window.set_focus();
        }
    });
}

pub fn open_ambient(app: &AppHandle<Wry>, width: f64, height: f64, pos_mode: &str, hide_main: bool) {
    AMBIENT_OPEN.store(true, Ordering::Release);
    let handle = app.clone();
    let mode = pos_mode.to_string();
    let _ = app.run_on_main_thread(move || {
        if hide_main {
            hide_window(&handle, MAIN);
        }
        if let Some(window) = handle.get_webview_window(AMBIENT) {
            let _ = window.eval(
                "if (window.location.pathname !== '/ambient') { window.location.replace('/ambient'); }",
            );
            apply_ambient_geometry(&handle, &window, width, height, &mode);
            let _ = window.unminimize();
            let _ = window.show();
            let _ = window.eval("window.dispatchEvent(new CustomEvent('nexa-window-visibility',{detail:true}));");
            if hide_main {
                let _ = window.set_focus();
            }
        }
    });
}

pub fn resize_ambient(app: &AppHandle<Wry>, width: f64, height: f64, pos_mode: &str) {
    let handle = app.clone();
    let mode = pos_mode.to_string();
    let _ = app.run_on_main_thread(move || {
        if let Some(window) = handle.get_webview_window(AMBIENT) {
            apply_ambient_geometry(&handle, &window, width, height, &mode);
        }
    });
}

pub fn can_start_ambient_drag(ambient_open: bool) -> bool {
    ambient_open
}

pub fn start_ambient_drag(app: &AppHandle<Wry>) {
    if !can_start_ambient_drag(AMBIENT_OPEN.load(Ordering::Acquire)) {
        return;
    }
    let handle = app.clone();
    let _ = app.run_on_main_thread(move || {
        if !can_start_ambient_drag(AMBIENT_OPEN.load(Ordering::Acquire)) {
            return;
        }
        if let Some(window) = handle.get_webview_window(AMBIENT) {
            if window.is_visible().unwrap_or(false) {
                let _ = window.start_dragging();
            }
        }
    });
}

fn monitor_rect(mon: &tauri::Monitor) -> LogicalRect {
    let scale = mon.scale_factor().max(1.0);
    let area = mon.work_area();
    work_area_to_logical(
        area.position.x,
        area.position.y,
        area.size.width,
        area.size.height,
        scale,
    )
}

fn connected_work_areas(window: &tauri::WebviewWindow<Wry>) -> Vec<LogicalRect> {
    window
        .available_monitors()
        .ok()
        .map(|list| list.iter().map(monitor_rect).collect())
        .unwrap_or_default()
}

fn preferred_fallback_area(
    app: &AppHandle<Wry>,
    window: &tauri::WebviewWindow<Wry>,
) -> Option<LogicalRect> {
    let monitor = window
        .cursor_position()
        .ok()
        .and_then(|point| {
            window.available_monitors().ok()?.into_iter().find(|monitor| {
                let p = monitor.position();
                let size = monitor.size();
                point.x >= p.x as f64
                    && point.y >= p.y as f64
                    && point.x < (p.x as f64 + size.width as f64)
                    && point.y < (p.y as f64 + size.height as f64)
            })
        })
        .or_else(|| window.current_monitor().ok().flatten())
        .or_else(|| {
            app.get_webview_window(MAIN)
                .and_then(|m| m.current_monitor().ok().flatten())
        })
        .or_else(|| app.primary_monitor().ok().flatten());
    monitor.as_ref().map(monitor_rect)
}

fn saved_ambient_point(app: &AppHandle<Wry>) -> Option<LogicalPoint> {
    app.try_state::<Arc<Mutex<gateway::UiPreferences>>>()
        .and_then(|prefs| {
            prefs.lock().ok().and_then(|p| match (p.ambient_x, p.ambient_y) {
                (Some(x), Some(y)) if x.is_finite() && y.is_finite() => {
                    Some(LogicalPoint { x, y })
                }
                _ => None,
            })
        })
}

fn apply_ambient_geometry(
    app: &AppHandle<Wry>,
    window: &tauri::WebviewWindow<Wry>,
    width: f64,
    height: f64,
    pos_mode: &str,
) {
    let (w, h) = clamp_ambient_size(width, height);
    let (prev_w, prev_h) = LAST_AMBIENT_SIZE
        .lock()
        .map(|mut s| {
            let prev = *s;
            *s = (w, h);
            prev
        })
        .unwrap_or((384.0, 154.0));

    let pgen = PROGRAMMATIC_MOVE_GEN.fetch_add(1, Ordering::AcqRel) + 1;
    AMBIENT_PROGRAMMATIC_MOVE.store(true, Ordering::Release);
    let _ = window.set_size(tauri::LogicalSize::new(w, h));

    let positioned = AMBIENT_POSITIONED.load(Ordering::Acquire);
    let mut next_pos: Option<LogicalPoint> = None;

    if positioned {
        if let (Ok(cur_pos), Ok(Some(mon))) = (window.outer_position(), window.current_monitor()) {
            let scale = mon.scale_factor().max(1.0);
            let current = LogicalPoint {
                x: cur_pos.x as f64 / scale,
                y: cur_pos.y as f64 / scale,
            };
            let area = monitor_rect(&mon);
            let adjusted = compute_resize_position(current, prev_w, prev_h, w, h, area);
            if (adjusted.x - current.x).abs() > 0.5 || (adjusted.y - current.y).abs() > 0.5 {
                next_pos = Some(adjusted);
            }
        } else if let Some(fallback) = preferred_fallback_area(app, window) {
            let areas = connected_work_areas(window);
            let saved = saved_ambient_point(app);
            next_pos = Some(resolve_ambient_open_position(
                saved,
                pos_mode,
                w,
                h,
                &areas,
                fallback,
            ));
        }
    } else if let Some(fallback) = preferred_fallback_area(app, window) {
        let areas = connected_work_areas(window);
        let saved = saved_ambient_point(app);
        next_pos = Some(resolve_ambient_open_position(
            saved,
            pos_mode,
            w,
            h,
            &areas,
            fallback,
        ));
        AMBIENT_POSITIONED.store(true, Ordering::Release);
    }

    if let Some(pos) = next_pos {
        let _ = window.set_position(tauri::LogicalPosition::new(pos.x, pos.y));
    }

    std::thread::spawn(move || {
        std::thread::sleep(std::time::Duration::from_millis(160));
        if PROGRAMMATIC_MOVE_GEN.load(Ordering::Acquire) == pgen {
            AMBIENT_PROGRAMMATIC_MOVE.store(false, Ordering::Release);
        }
    });
}

fn physical_to_logical_ambient(
    window: &tauri::Window<Wry>,
    phys: tauri::PhysicalPosition<i32>,
) -> Option<(f64, f64)> {
    let scale = window
        .current_monitor()
        .ok()
        .flatten()
        .map(|m| m.scale_factor())
        .or_else(|| window.scale_factor().ok())
        .unwrap_or(1.0);
    let safe_scale = if scale.is_finite() && scale > 0.0 {
        scale
    } else {
        1.0
    };
    Some((
        (phys.x as f64 / safe_scale).round(),
        (phys.y as f64 / safe_scale).round(),
    ))
}

fn project_root() -> PathBuf {
    std::env::var_os("JARVIS_DESKTOP_ROOT")
        .map(PathBuf::from)
        .unwrap_or_else(|| PathBuf::from(r"D:\jarvis"))
}

fn run_launcher(root: &std::path::Path, resources: &std::path::Path) -> bool {
    let Some(system_root) = std::env::var_os("SystemRoot") else {
        return false;
    };
    let powershell = PathBuf::from(system_root).join(r"System32\WindowsPowerShell\v1.0\powershell.exe");
    let script = root.join(r"scripts\start-dev.ps1");
    if !root.is_absolute() || !script.is_file() {
        return false;
    }
    let mut command = Command::new(powershell);
    command
        .args(["-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-File"])
        .arg(script)
        .args(["-Desktop", "-NoBrowser"])
        .current_dir(root)
        .creation_flags(NO_WINDOW);
    let java = resources.join("java");
    if java.join(r"bin\java.exe").is_file() {
        command.env("JARVIS_DESKTOP_JAVA_HOME", java);
    }
    command.output().is_ok_and(|output| output.status.success())
}

pub fn spawn_startup_check(
    app: AppHandle<Wry>,
    resources: PathBuf,
    online: Arc<AtomicU8>,
    connection: MenuItem<Wry>,
) {
    let ui_handle = app.clone();
    let status_item = connection.clone();
    let _ = app.run_on_main_thread(move || {
        let _ = status_item.set_text("NEXA · Đang kết nối hệ thống…");
    });
    std::thread::spawn(move || {
        let ready = run_launcher(&project_root(), &resources);
        online.store(
            if ready { gateway::READY } else { gateway::FAILED },
            Ordering::Release,
        );
        let _ = ui_handle.run_on_main_thread(move || {
            let _ = connection.set_text(if ready {
                "NEXA · Đã kết nối (Sẵn sàng)"
            } else {
                "NEXA · Lỗi kết nối máy chủ"
            });
        });
    });
}

fn same_origin_guard(url: &tauri::Url) -> bool {
    url.scheme() == "http"
        && url.host_str() == Some("127.0.0.1")
        && url.port() == Some(8080)
        && url.username().is_empty()
        && url.password().is_none()
}

fn main() {
    tauri::Builder::default()
        .plugin(tauri_plugin_single_instance::init(|app, _, _| show(app)))
        .setup(|app| {
            let resources = app.path().resource_dir()?;
            let assets = resources.join("angular");
            if !assets.join("index.html").is_file() {
                return Err("Angular production assets are missing".into());
            }
            let listener = TcpListener::bind("127.0.0.1:8080")
                .map_err(|error| format!("Cổng Desktop 8080 không khả dụng: {error}"))?;
            listener.set_nonblocking(true)?;
            let online = Arc::new(AtomicU8::new(gateway::STARTING));
            let prefs = gateway::load_preferences();
            let prefs_arc = Arc::new(Mutex::new(prefs.clone()));

            let status_item = MenuItem::with_id(
                app,
                "status",
                "NEXA · Đang kết nối hệ thống…",
                false,
                None::<&str>,
            )?;
            let open_workspace_item = MenuItem::with_id(app, "open", "Mở NEXA", true, None::<&str>)?;
            let open_ambient_item = MenuItem::with_id(
                app,
                "ambient",
                "Kích hoạt trợ lý giọng nói",
                true,
                None::<&str>,
            )?;
            let always_listen_item = CheckMenuItem::with_id(
                app,
                "always_listening",
                "Bật/tắt Always Listening",
                true,
                prefs.always_listening_opt_in,
                None::<&str>,
            )?;
            let settings_item = MenuItem::with_id(app, "settings", "Cài đặt", true, None::<&str>)?;
            let quit_item = MenuItem::with_id(app, "quit", "Thoát", true, None::<&str>)?;

            let menu = Menu::with_items(
                app,
                &[
                    &status_item,
                    &open_workspace_item,
                    &open_ambient_item,
                    &always_listen_item,
                    &settings_item,
                    &quit_item,
                ],
            )?;

            let tray_ui = TrayUi {
                status: status_item.clone(),
                always_listening: always_listen_item.clone(),
            };

            gateway::serve(
                listener,
                assets,
                resources.clone(),
                online.clone(),
                app.handle().clone(),
                tray_ui,
                prefs_arc.clone(),
            );

            app.manage(prefs_arc.clone());
            let tray_prefs = prefs_arc.clone();
            let mut tray = TrayIconBuilder::with_id("nexa")
                .tooltip("NEXA Sentient")
                .menu(&menu)
                .on_menu_event(move |app, event| match event.id().as_ref() {
                    "open" => open_workspace(app, None),
                    "ambient" => {
                        let pos = tray_prefs
                            .lock()
                            .map(|p| p.ambient_position.clone())
                            .unwrap_or_else(|_| "free-float".to_string());
                        open_ambient(app, 384., 154., &pos, false);
                    }
                    "always_listening" => {if let Some(window)=app.get_webview_window(MAIN){let _=window.eval("window.dispatchEvent(new Event('nexa-toggle-listening'));");}}
                    "settings" => open_workspace(app, Some("/settings")),
                    "quit" => request_exit(app),
                    _ => {}
                });
            if let Some(icon) = app.default_window_icon() {
                tray = tray.icon(icon.clone());
            }
            tray.build(app)?;

            let main_window = WebviewWindowBuilder::new(
                app,
                MAIN,
                WebviewUrl::External(format!("{}/_desktop/start", gateway::ORIGIN).parse()?),
            )
            .title("NEXA")
            .inner_size(1160., 800.)
            .min_inner_size(420., 540.)
            .on_new_window(|_, _| tauri::webview::NewWindowResponse::Deny)
            .on_navigation(same_origin_guard)
            .build()?;

            // Real borderless always-on-top Ambient Window (hidden at startup until invoked)
            let ambient_window = WebviewWindowBuilder::new(
                app,
                AMBIENT,
                WebviewUrl::External(format!("{}/ambient", gateway::ORIGIN).parse()?),
            )
            .title("NEXA Ambient")
            .decorations(false)
            .transparent(true)
            .always_on_top(true)
            .skip_taskbar(true)
            .resizable(false)
            .visible(false)
            .inner_size(384., 154.)
            .on_new_window(|_, _| tauri::webview::NewWindowResponse::Deny)
            .on_navigation(same_origin_guard)
            .build()?;

            let _ = ambient_window.set_shadow(false);
            spawn_startup_check(app.handle().clone(), resources, online, status_item);
            let heartbeat_app=app.handle().clone();
            std::thread::spawn(move||loop { std::thread::sleep(std::time::Duration::from_secs(4));
                if let Some(window)=heartbeat_app.get_webview_window(MAIN){let _=window.eval("window.dispatchEvent(new Event('nexa-runtime-heartbeat'));");}else{break;}
            });
            main_window.show()?;
            Ok(())
        })
        .on_window_event(|window, event| {
            match event {
                WindowEvent::CloseRequested { api, .. } => {
                    api.prevent_close();
                    if window.label() == MAIN {
                        let (keep_running, pos_mode) = window
                            .app_handle()
                            .try_state::<Arc<Mutex<gateway::UiPreferences>>>()
                            .and_then(|prefs| {
                                prefs
                                    .lock()
                                    .ok()
                                    .map(|p| (p.background_operation, p.ambient_position.clone()))
                            })
                            .unwrap_or((true, "free-float".to_string()));
                        if !keep_running {
                            request_exit(window.app_handle());
                        } else {
                            open_ambient(window.app_handle(), 384., 154., &pos_mode, true);
                        }
                    } else {
                        hide_window(window.app_handle(), window.label());
                    }
                }
                WindowEvent::Moved(phys_pos) => {
                    if window.label() == AMBIENT
                        && AMBIENT_OPEN.load(Ordering::Acquire)
                        && !AMBIENT_PROGRAMMATIC_MOVE.load(Ordering::Acquire)
                    {
                        AMBIENT_POSITIONED.store(true, Ordering::Release);
                        if let Some((lx, ly)) = physical_to_logical_ambient(window, *phys_pos) {
                            let gen = AMBIENT_MOVE_GEN.fetch_add(1, Ordering::AcqRel) + 1;
                            let handle = window.app_handle().clone();
                            std::thread::spawn(move || {
                                std::thread::sleep(std::time::Duration::from_millis(400));
                                if AMBIENT_MOVE_GEN.load(Ordering::Acquire) != gen {
                                    return;
                                }
                                if let Some(prefs_arc) =
                                    handle.try_state::<Arc<Mutex<gateway::UiPreferences>>>()
                                {
                                    if let Ok(mut guard) = prefs_arc.lock() {
                                        guard.ambient_x = Some(lx);
                                        guard.ambient_y = Some(ly);
                                        gateway::save_preferences(&guard);
                                    }
                                }
                            });
                        }
                    }
                }
                _ => {}
            }
        })
        .run(tauri::generate_context!())
        .expect("NEXA Desktop could not start");
}

#[cfg(test)]
mod tests {
    use super::*;

    const PRIMARY: LogicalRect = LogicalRect {
        x: 0.0,
        y: 0.0,
        width: 1920.0,
        height: 1032.0,
    };

    const LEFT_EXTENDED: LogicalRect = LogicalRect {
        x: -1920.0,
        y: 0.0,
        width: 1920.0,
        height: 1040.0,
    };

    #[test]
    fn start_positions_center_right_and_free_float_stay_within_work_area() {
        let center = compute_start_position("bottom-center", 384.0, 154.0, PRIMARY);
        assert_eq!(center, LogicalPoint { x: 768.0, y: 858.0 });

        let right = compute_start_position("bottom-right", 384.0, 154.0, PRIMARY);
        assert_eq!(right, LogicalPoint { x: 1516.0, y: 858.0 });

        let free = compute_start_position("free-float", 384.0, 154.0, PRIMARY);
        assert_eq!(free, LogicalPoint { x: 768.0, y: 858.0 });
    }

    #[test]
    fn resize_anchors_bottom_edge_and_never_resets_dragged_position() {
        // Window sits near bottom edge (y = 858, bottom = 1012, work_area bottom = 1032 => gap 20 <= 48)
        let next = compute_resize_position(
            LogicalPoint { x: 240.0, y: 858.0 },
            384.0,
            154.0,
            412.0,
            230.0,
            PRIMARY,
        );
        // Bottom edge stays at 1012 => y moves upward to 1012 - 230 = 782; x stays dragged at 240!
        assert_eq!(next, LogicalPoint { x: 240.0, y: 782.0 });

        // Window dragged near top-middle expands downward cleanly without jumping
        let mid = compute_resize_position(
            LogicalPoint { x: 300.0, y: 120.0 },
            384.0,
            154.0,
            412.0,
            230.0,
            PRIMARY,
        );
        assert_eq!(mid, LogicalPoint { x: 300.0, y: 120.0 });
    }

    #[test]
    fn restores_multi_monitor_and_dpi_coords_and_falls_back_when_unplugged() {
        let scaled = work_area_to_logical(-2880, 0, 2880, 1560, 1.5);
        assert_eq!(
            scaled,
            LogicalRect {
                x: -1920.0,
                y: 0.0,
                width: 1920.0,
                height: 1040.0,
            }
        );

        let restored_left = resolve_ambient_open_position(
            Some(LogicalPoint { x: -1600.0, y: 400.0 }),
            "free-float",
            384.0,
            154.0,
            &[PRIMARY, LEFT_EXTENDED],
            PRIMARY,
        );
        assert_eq!(restored_left, LogicalPoint { x: -1600.0, y: 400.0 });

        // Unplugged secondary monitor -> falls back cleanly inside connected primary work area
        let unplugged = resolve_ambient_open_position(
            Some(LogicalPoint { x: -1600.0, y: 400.0 }),
            "free-float",
            384.0,
            154.0,
            &[PRIMARY],
            PRIMARY,
        );
        assert_eq!(unplugged, LogicalPoint { x: 768.0, y: 858.0 });
    }

    #[test]
    fn ambient_drag_gate_and_dragged_position_preservation() {
        assert!(can_start_ambient_drag(true));
        assert!(!can_start_ambient_drag(false));

        let dragged = LogicalPoint { x: 240.0, y: 180.0 };
        assert_eq!(
            resolve_ambient_open_position(
                Some(dragged),
                "free-float",
                384.0,
                154.0,
                &[PRIMARY],
                PRIMARY,
            ),
            dragged
        );
        assert_eq!(
            resolve_ambient_open_position(
                Some(dragged),
                "bottom-center",
                384.0,
                154.0,
                &[PRIMARY],
                PRIMARY,
            ),
            dragged
        );
    }
}
