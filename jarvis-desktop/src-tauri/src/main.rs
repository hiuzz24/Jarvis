#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

mod gateway;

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
    menu::{CheckMenuItem, Menu, MenuItem},
    tray::TrayIconBuilder,
    AppHandle, Manager, WebviewUrl, WebviewWindowBuilder, WindowEvent, Wry,
};

pub const MAIN: &str = "main";
pub const AMBIENT: &str = "ambient";
const NO_WINDOW: u32 = 0x08000000;
pub static AMBIENT_OPEN: AtomicBool = AtomicBool::new(false);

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

fn apply_ambient_geometry(
    app: &AppHandle<Wry>,
    window: &tauri::WebviewWindow<Wry>,
    width: f64,
    height: f64,
    pos_mode: &str,
) {
    let w = width.clamp(180., 760.);
    let h = height.clamp(48., 460.);
    let _ = window.set_size(tauri::LogicalSize::new(w, h));

    if pos_mode == "free-float" {
        if let (Ok(cur_pos), Ok(Some(mon))) = (window.outer_position(), window.current_monitor()) {
            let scale = mon.scale_factor().max(1.0);
            let area = mon.work_area();
            let min_x = area.position.x as f64 / scale;
            let min_y = area.position.y as f64 / scale;
            let max_x = min_x + (area.size.width as f64 / scale) - w;
            let max_y = min_y + (area.size.height as f64 / scale) - h;
            let cur_x = cur_pos.x as f64 / scale;
            let cur_y = cur_pos.y as f64 / scale;
            let clamped_x = cur_x.clamp(min_x + 8., max_x.max(min_x + 8.));
            let clamped_y = cur_y.clamp(min_y + 8., max_y.max(min_y + 8.));
            if (clamped_x - cur_x).abs() > 1. || (clamped_y - cur_y).abs() > 1. {
                let _ = window.set_position(tauri::LogicalPosition::new(clamped_x, clamped_y));
            }
            return;
        }
    }

    let monitor = window.cursor_position().ok().and_then(|point| {
        window.available_monitors().ok()?.into_iter().find(|monitor| {
            let p=monitor.position();let size=monitor.size();
            point.x>=p.x as f64&&point.y>=p.y as f64&&point.x<(p.x as f64+size.width as f64)&&point.y<(p.y as f64+size.height as f64)
        })
    }).or_else(||window.current_monitor().ok().flatten())
        .or_else(|| {
            app.get_webview_window(MAIN)
                .and_then(|m| m.current_monitor().ok().flatten())
        })
        .or_else(|| app.primary_monitor().ok().flatten());

    if let Some(mon) = monitor {
        let scale = mon.scale_factor().max(1.0);
        let area = mon.work_area();
        let ax = area.position.x as f64 / scale;
        let ay = area.position.y as f64 / scale;
        let aw = area.size.width as f64 / scale;
        let ah = area.size.height as f64 / scale;

        let x = if pos_mode == "bottom-right" {
            ax + (aw - w - 20.).max(12.)
        } else {
            ax + ((aw - w) / 2.).max(12.)
        };
        let y = ay + (ah - h - 20.).max(12.);
        let _ = window.set_position(tauri::LogicalPosition::new(x, y));
    }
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
                            .unwrap_or_else(|_| "bottom-center".to_string());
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
            if let WindowEvent::CloseRequested { api, .. } = event {
                api.prevent_close();
                let background=window.app_handle().try_state::<Arc<Mutex<gateway::UiPreferences>>>()
                    .and_then(|prefs|prefs.lock().ok().map(|p|p.background_operation)).unwrap_or(false);
                if window.label()==MAIN&&!background {request_exit(window.app_handle());}else{hide_window(window.app_handle(),window.label());}
            }
        })
        .run(tauri::generate_context!())
        .expect("NEXA Desktop could not start");
}
