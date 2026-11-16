#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

mod gateway;

use std::{net::TcpListener, os::windows::process::CommandExt, path::PathBuf, process::Command};
use tauri::{
    menu::{Menu, MenuItem},
    tray::TrayIconBuilder,
    Manager, WebviewUrl, WebviewWindowBuilder, WindowEvent,
};

const MAIN: &str = "main";
const NO_WINDOW: u32 = 0x08000000;

fn show(app: &tauri::AppHandle) {
    if let Some(window) = app.get_webview_window(MAIN) {
        let _ = window.unminimize();
        let _ = window.show();
        let _ = window.set_focus();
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
    let powershell = PathBuf::from(system_root)
        .join(r"System32\WindowsPowerShell\v1.0\powershell.exe");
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
            let online = std::sync::Arc::new(std::sync::atomic::AtomicU8::new(gateway::STARTING));
            gateway::serve(listener, assets, online.clone());

            let open = MenuItem::with_id(app, "open", "Mở NEXA", true, None::<&str>)?;
            let hide = MenuItem::with_id(app, "hide", "Ẩn NEXA", true, None::<&str>)?;
            let connection = MenuItem::with_id(app, "status", "Đang kiểm tra kết nối…", false, None::<&str>)?;
            let compact = MenuItem::with_id(app, "compact", "Cửa sổ nhỏ", true, None::<&str>)?;
            let full = MenuItem::with_id(app, "full", "Cửa sổ đầy đủ", true, None::<&str>)?;
            let quit = MenuItem::with_id(app, "quit", "Thoát NEXA Desktop", true, None::<&str>)?;
            let menu = Menu::with_items(app, &[&open, &hide, &connection, &compact, &full, &quit])?;
            let mut tray = TrayIconBuilder::with_id("jarvis")
                .tooltip("NEXA")
                .menu(&menu)
                .on_menu_event(|app, event| match event.id().as_ref() {
                    "open" => show(app),
                    "hide" => {
                        if let Some(window) = app.get_webview_window(MAIN) {
                            let _ = window.hide();
                        }
                    }
                    "compact" | "full" => {
                        if let Some(window) = app.get_webview_window(MAIN) {
                            let _ = window.unmaximize();
                            let size = if event.id().as_ref() == "compact" {
                                tauri::LogicalSize::new(720., 560.)
                            } else {
                                tauri::LogicalSize::new(1180., 760.)
                            };
                            let _ = window.set_size(size);
                            show(app);
                        }
                    }
                    "quit" => app.exit(0),
                    _ => {}
                });
            if let Some(icon) = app.default_window_icon() {
                tray = tray.icon(icon.clone());
            }
            tray.build(app)?;
            let window = WebviewWindowBuilder::new(app, MAIN,
                WebviewUrl::External(format!("{}/_desktop/start", gateway::ORIGIN).parse()?))
                .title("NEXA")
                .inner_size(1180., 760.)
                .min_inner_size(640., 480.)
                .on_new_window(|_, _| tauri::webview::NewWindowResponse::Deny)
                .on_navigation(|url| url.scheme() == "http" && url.host_str() == Some("127.0.0.1")
                    && url.port() == Some(8080) && url.username().is_empty() && url.password().is_none())
                .build()?;
            let handle = app.handle().clone();
            std::thread::spawn(move || {
                let ready = run_launcher(&project_root(), &resources);
                online.store(if ready { gateway::READY } else { gateway::FAILED }, std::sync::atomic::Ordering::Release);
                let _ = handle.run_on_main_thread(move || {
                    let _ = connection.set_text(if ready { "Kiểm tra khởi động: sẵn sàng" } else { "Khởi động chưa sẵn sàng" });
                });
            });
            window.show()?;
            Ok(())
        })
        .on_window_event(|window, event| {
            if let WindowEvent::CloseRequested { api, .. } = event {
                api.prevent_close();
                let _ = window.hide();
            }
        })
        .run(tauri::generate_context!())
        .expect("NEXA Desktop could not start");
}
