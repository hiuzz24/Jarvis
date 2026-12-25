#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

mod gateway;
mod orb_window;
mod overlay_window;
mod owner_boot;
mod tray_host;
use tray_host::{dispatch, Action};

use std::{
    net::TcpListener,
    os::windows::process::CommandExt,
    path::PathBuf,
    process::Command,
    sync::{
        atomic::{AtomicBool, AtomicU8, Ordering},
        Arc, Mutex,
    },
};
use tauri::{
    menu::{Menu, MenuItem},
    tray::{MouseButton, MouseButtonState, TrayIconBuilder, TrayIconEvent},
    AppHandle, Manager, WebviewUrl, WebviewWindowBuilder, WindowEvent, Wry,
};

pub const MAIN: &str = "main";
pub const TRAY_POPOVER: &str = "tray-popover";

pub fn preview() -> bool {
    if !cfg!(debug_assertions) {
        return false;
    }
    static PREVIEW: std::sync::OnceLock<bool> = std::sync::OnceLock::new();
    *PREVIEW.get_or_init(|| std::env::args_os().any(|a| a == "--orb-preview"))
}

const NO_WINDOW: u32 = 0x08000000;
pub static AMBIENT_OPEN: AtomicBool = AtomicBool::new(false);

#[derive(Clone)]
pub struct TrayUi {
    pub status: MenuItem<Wry>,
}

pub fn request_exit(app: &AppHandle<Wry>) {
    if tray_host::QUITTING.swap(true, Ordering::AcqRel) {
        return;
    }
    tray_host::release();
    let _ = overlay_window::clear_now(app);
    if let Some(window) = app.get_webview_window(MAIN) {
        let _ = window.eval("window.dispatchEvent(new Event('nexa-exit'));");
    }
    let app = app.clone();
    std::thread::spawn(move || {
        std::thread::sleep(std::time::Duration::from_secs(2));
        app.exit(0);
    });
}

pub fn open_workspace(app: &AppHandle<Wry>, _route: Option<&str>) {
    dispatch(app, Action::Summon, None);
}

pub fn toggle_tray_popover(app: &AppHandle<Wry>) {
    let handle = app.clone();
    let _ = app.run_on_main_thread(move || {
        let existing = handle.get_webview_window(TRAY_POPOVER);
        let win = match existing {
            Some(w) => w,
            None => {
                let Ok(url) = format!("{}/tray-popover", gateway::origin()).parse() else {
                    return;
                };
                let b = WebviewWindowBuilder::new(&handle, TRAY_POPOVER, WebviewUrl::External(url))
                    .title("NEXA Settings")
                    .decorations(false)
                    .transparent(true)
                    .background_color(tauri::webview::Color(0, 0, 0, 0))
                    .always_on_top(true)
                    .skip_taskbar(true)
                    .content_protected(false)
                    .shadow(false)
                    .resizable(false)
                    .inner_size(292.0, 236.0)
                    .visible(false)
                    .on_new_window(|_, _| tauri::webview::NewWindowResponse::Deny)
                    .on_navigation(same_origin_guard);
                let b = if preview() {
                    b.data_directory(
                        PathBuf::from(env!("CARGO_MANIFEST_DIR"))
                            .join("target/orb-preview-tray-webview"),
                    )
                } else {
                    b
                };
                let Ok(w) = b.build() else { return };
                let _ = tray_host::capture_visible(&w);
                w
            }
        };
        if win.is_visible().unwrap_or(false) {
            let _ = win.hide();
            return;
        }
        if let Ok(Some(m)) = win.primary_monitor() {
            let a = m.work_area();
            let scale = m.scale_factor();
            let w = (292.0 * scale).round() as i32;
            let h = (236.0 * scale).round() as i32;
            let pad = (12.0 * scale).round() as i32;
            let x = a.position.x + a.size.width as i32 - w - pad;
            let y = a.position.y + a.size.height as i32 - h - pad;
            let _ = win.set_size(tauri::PhysicalSize::new(w as u32, h as u32));
            let _ = win.set_position(tauri::PhysicalPosition::new(x, y));
        }
        let _ = win.show();
        let _ = win.set_focus();
    });
}

pub fn hide_tray_popover(app: &AppHandle<Wry>) {
    let handle = app.clone();
    let _ = app.run_on_main_thread(move || {
        if let Some(win) = handle.get_webview_window(TRAY_POPOVER) {
            let _ = win.hide();
        }
    });
}

pub fn can_start_ambient_drag(app: &AppHandle<Wry>) -> bool {
    app.get_webview_window(MAIN).is_some_and(|win| {
        orb_window::can_drag(
            AMBIENT_OPEN.load(Ordering::Acquire),
            win.is_visible().unwrap_or(false),
            win.is_focused().unwrap_or(false),
        )
    })
}

pub fn start_ambient_drag(app: &AppHandle<Wry>) {
    let handle = app.clone();
    let _ = app.run_on_main_thread(move || {
        if can_start_ambient_drag(&handle) {
            if let Some(window) = handle.get_webview_window(MAIN) {
                orb_window::drag(&window);
            }
        }
    });
}

pub fn project_root() -> PathBuf {
    std::env::var_os("JARVIS_DESKTOP_ROOT")
        .map(PathBuf::from)
        .unwrap_or_else(|| PathBuf::from(r"D:\jarvis"))
}

fn run_launcher(root: &std::path::Path, resources: &std::path::Path) -> bool {
    let Some(system_root) = std::env::var_os("SystemRoot") else {
        return false;
    };
    let powershell =
        PathBuf::from(system_root).join(r"System32\WindowsPowerShell\v1.0\powershell.exe");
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
    if let Ok(exe) = std::env::current_exe() {
        command.env("NEXA_DESKTOP_EXE", exe);
    }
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
                "NEXA · Sẵn sàng"
            } else {
                "NEXA · Lỗi kết nối máy chủ"
            });
        });
    });
}

pub fn same_origin_guard(url: &tauri::Url) -> bool {
    url.scheme() == "http"
        && url.host_str() == Some("127.0.0.1")
        && url.port() == Some(gateway::port())
        && url.username().is_empty()
        && url.password().is_none()
}

fn open_explorer_target(target: &str) {
    let path = match target {
        "config" => gateway::prefs_path(),
        "logs" => project_root().join(".local").join("runtime"),
        _ => return,
    };
    if target == "config" {
        if let Some(parent) = path.parent() {
            let _ = std::fs::create_dir_all(parent);
        }
        let mut cmd = Command::new("explorer.exe");
        cmd.arg(format!("/select,{}", path.display()))
            .creation_flags(NO_WINDOW);
        let _ = cmd.spawn();
    } else {
        let _ = std::fs::create_dir_all(&path);
        let mut cmd = Command::new("explorer.exe");
        cmd.arg(path).creation_flags(NO_WINDOW);
        let _ = cmd.spawn();
    }
}

fn main() {
    std::env::set_var("WEBVIEW2_DEFAULT_BACKGROUND_COLOR", "00000000");
    let builder = tauri::Builder::default();
    let builder = if preview() {
        builder
    } else {
        builder.plugin(tauri_plugin_single_instance::init(|app, _, _| {
            dispatch(app, Action::Summon, None)
        }))
    };
    builder
        .setup(|app| {
            let resources = app.path().resource_dir()?;
            let assets = if preview() {
                std::env::var_os("NEXA_PREVIEW_ASSETS")
                    .map(PathBuf::from)
                    .unwrap_or_else(|| resources.join("angular"))
            } else {
                resources.join("angular")
            };
            if !assets.join("index.html").is_file() {
                return Err("Angular production assets are missing".into());
            }
            let listener = TcpListener::bind(gateway::host())
                .map_err(|error| format!("Cổng Desktop không khả dụng: {error}"))?;
            listener.set_nonblocking(true)?;
            let online = Arc::new(AtomicU8::new(if preview() {
                gateway::READY
            } else {
                gateway::STARTING
            }));
            let prefs = gateway::load_preferences();
            let prefs_arc = Arc::new(Mutex::new(prefs));

            let status_item = MenuItem::with_id(
                app,
                "status",
                if preview() {
                    "NEXA · Cô lập kiểm thử"
                } else {
                    "NEXA · Đang kết nối hệ thống…"
                },
                false,
                None::<&str>,
            )?;
            let toggle_item =
                MenuItem::with_id(app, "toggle", "Hiện / Ẩn NEXA (Ctrl+Space)", true, None::<&str>)?;
            let config_item =
                MenuItem::with_id(app, "config", "Mở file cấu hình", true, None::<&str>)?;
            let logs_item =
                MenuItem::with_id(app, "logs", "Mở thư mục nhật ký", true, None::<&str>)?;
            let quit_item = MenuItem::with_id(app, "quit", "Thoát NEXA", true, None::<&str>)?;
            let menu = Menu::with_items(
                app,
                &[&status_item, &toggle_item, &config_item, &logs_item, &quit_item],
            )?;
            let tray_ui = TrayUi {
                status: status_item.clone(),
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

            app.manage(prefs_arc);
            app.manage(orb_window::Placement::default());

            let mut tray = TrayIconBuilder::with_id("nexa")
                .tooltip("NEXA · Ctrl+Space ẩn/hiện · Ctrl+D gõ lệnh")
                .menu(&menu)
                .show_menu_on_left_click(false)
                .on_tray_icon_event(|tray, event| {
                    if matches!(
                        event,
                        TrayIconEvent::Click {
                            button: MouseButton::Left,
                            button_state: MouseButtonState::Up,
                            ..
                        }
                    ) {
                        toggle_tray_popover(tray.app_handle());
                    }
                })
                .on_menu_event(move |app, event| match event.id().as_ref() {
                    "toggle" => dispatch(app, Action::Toggle, None),
                    "config" => open_explorer_target("config"),
                    "logs" => open_explorer_target("logs"),
                    "quit" => request_exit(app),
                    _ => {}
                });
            if let Some(icon) = app.default_window_icon() {
                tray = tray.icon(icon.clone());
            }
            let _tray = tray.build(app)?;

            let window = WebviewWindowBuilder::new(
                app,
                MAIN,
                WebviewUrl::External(format!("{}/_desktop/start", gateway::origin()).parse()?),
            )
            .title("NEXA")
            .decorations(false)
            .transparent(true)
            .background_color(tauri::webview::Color(0, 0, 0, 0))
            .always_on_top(true)
            .skip_taskbar(true)
            .content_protected(false)
            .shadow(false)
            .resizable(false)
            .visible(false)
            .inner_size(orb_window::ORB_FOOTPRINT_W, orb_window::ORB_FOOTPRINT_H)
            .initialization_script(
                "Object.defineProperties(window,{__nexaOrbHost:{value:true},__nexaTrayHost:{value:true},__nexaSkydiveHost:{value:true}});",
            )
            .on_new_window(|_, _| tauri::webview::NewWindowResponse::Deny)
            .on_navigation(same_origin_guard);
            let main_window = if preview() {
                window
                    .data_directory(
                        PathBuf::from(env!("CARGO_MANIFEST_DIR"))
                            .join("target/orb-preview-webview"),
                    )
                    .build()?
            } else {
                window.initialization_script(owner_boot::script()).build()?
            };

            let _ = tray_host::capture_visible(&main_window);
            let _ = tray_host::register(app.handle().clone());

            // Pre-create universal transparent overlay (hidden, click-through).
            overlay_window::ensure_created(app.handle());

            if !preview() {
                spawn_startup_check(app.handle().clone(), resources, online, status_item);
            }

            // An isolated test host starts on the monitor it was given, so it never appears on the Owner's working screen.
            if let Some((x, y)) = std::env::var("JARVIS_DESKTOP_START_AT")
                .ok()
                .and_then(|v| v.split_once(',').and_then(|(x, y)| Some((x.parse::<i32>().ok()?, y.parse::<i32>().ok()?))))
            {
                let _ = main_window.set_position(tauri::PhysicalPosition::new(x, y));
            }

            // Show Pure Orb at Top-Center on startup.
            let _ = main_window.show();
            orb_window::ensure_top_dock(&main_window);
            AMBIENT_OPEN.store(true, Ordering::Release);

            let heartbeat_app = app.handle().clone();
            std::thread::spawn(move || loop {
                std::thread::sleep(std::time::Duration::from_secs(4));
                if let Some(window) = heartbeat_app.get_webview_window(MAIN) {
                    let _ = window.eval("window.dispatchEvent(new Event('nexa-runtime-heartbeat'));");
                } else {
                    break;
                }
            });
            Ok(())
        })
        .on_window_event(|window, event| {
            let label = window.label();
            if label == TRAY_POPOVER {
                if matches!(event, WindowEvent::Focused(false)) {
                    let _ = window.hide();
                }
                if let WindowEvent::CloseRequested { api, .. } = event {
                    api.prevent_close();
                    let _ = window.hide();
                }
                return;
            }
            if label == OVERLAY_LABEL {
                return;
            }
            if matches!(event, WindowEvent::Moved(_)) {
                orb_window::moved(window.app_handle());
            }
            if matches!(event, WindowEvent::ScaleFactorChanged { .. }) {
                orb_window::refresh(window.app_handle());
            }
            if let WindowEvent::CloseRequested { api, .. } = event {
                api.prevent_close();
                dispatch(window.app_handle(), Action::Dismiss, None);
            }
            if matches!(event, WindowEvent::Destroyed) {
                tray_host::release();
            }
        })
        .run(tauri::generate_context!())
        .expect("NEXA Desktop could not start");
}

const OVERLAY_LABEL: &str = overlay_window::OVERLAY;
