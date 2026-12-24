use axum::{
    body::{to_bytes, Body},
    extract::State,
    http::{header, HeaderMap, Method, Request, StatusCode, Uri},
    response::{Html, IntoResponse, Redirect, Response},
    routing::{any, get, get_service, post},
    Router,
};
use std::{
    collections::hash_map::RandomState,
    fs,
    hash::{BuildHasher, Hasher},
    net::TcpListener,
    path::PathBuf,
    process,
    sync::{
        atomic::{AtomicU8, Ordering},
        Arc, Mutex, OnceLock,
    },
    time::{Duration, SystemTime, UNIX_EPOCH},
};
use tauri::{AppHandle, Wry};
use tower_http::services::{ServeDir, ServeFile};

pub const ORIGIN: &str = "http://127.0.0.1:8080";
const HOST: &str = "127.0.0.1:8080";

pub fn port() -> u16 {
    static PORT: OnceLock<u16> = OnceLock::new();
    *PORT.get_or_init(|| {
        if let Some(p) = std::env::var("NEXA_DESKTOP_PORT")
            .ok()
            .and_then(|v| v.parse::<u16>().ok())
            .filter(|p| *p >= 1024)
        {
            p
        } else if crate::preview() {
            14842
        } else {
            8080
        }
    })
}

pub fn origin() -> &'static str {
    static ORIG: OnceLock<String> = OnceLock::new();
    ORIG.get_or_init(|| format!("http://127.0.0.1:{}", port())).as_str()
}

pub fn host() -> &'static str {
    static H: OnceLock<String> = OnceLock::new();
    H.get_or_init(|| format!("127.0.0.1:{}", port())).as_str()
}
const API_DEFAULT_PORT: u16 = 8081;

pub const STARTING: u8 = 0;
pub const READY: u8 = 1;
pub const FAILED: u8 = 2;

#[derive(Clone, Debug, PartialEq)]
pub struct UiPreferences {
    pub theme: String,
    pub motion: String,
    pub ambient_position: String,
    pub dock_position: String,
    pub dock_x: Option<f64>,
    pub dock_y: Option<f64>,
    pub cursor_speed: String,
    pub local_vad_enabled: bool,
    pub background_no_focus: bool,
    pub always_listening_opt_in: bool,
    pub background_operation: bool,
    pub ambient_x: Option<f64>,
    pub ambient_y: Option<f64>,
}

impl Default for UiPreferences {
    fn default() -> Self {
        Self {
            theme: "ethereal".to_string(),
            motion: "auto".to_string(),
            ambient_position: "free-float".to_string(),
            dock_position: "center".to_string(),
            dock_x: None,
            dock_y: None,
            cursor_speed: "fastest".to_string(),
            local_vad_enabled: false,
            background_no_focus: true,
            always_listening_opt_in: false,
            background_operation: true,
            ambient_x: None,
            ambient_y: None,
        }
    }
}

pub fn prefs_path() -> PathBuf {
    let base = std::env::var_os("JARVIS_DESKTOP_PREFS_DIR")
        .or_else(|| std::env::var_os("LOCALAPPDATA"))
        .map(PathBuf::from)
        .unwrap_or_else(|| PathBuf::from(r"D:\jarvis\.local"));
    base.join("NEXA").join("ui-preferences.json")
}

pub fn load_preferences() -> UiPreferences {
    let path = prefs_path();
    let Ok(raw) = fs::read_to_string(path) else {
        return UiPreferences::default();
    };
    parse_preferences(&raw).unwrap_or_default()
}

pub fn save_preferences(prefs: &UiPreferences) {
    let path = prefs_path();
    if let Some(parent) = path.parent() {
        let _ = fs::create_dir_all(parent);
    }
    let json = preferences_json(prefs);
    let _ = fs::write(path, json);
}

fn extract_json_str(body: &str, key: &str) -> Option<String> {
    let needle = format!(r#""{key}""#);
    let idx = body.find(&needle)?;
    let rest = &body[idx + needle.len()..];
    let colon = rest.find(':')?;
    let after = rest[colon + 1..].trim_start();
    if !after.starts_with('"') {
        return None;
    }
    let inner = &after[1..];
    let end = inner.find('"')?;
    Some(inner[..end].to_string())
}

fn extract_json_bool(body: &str, key: &str) -> Option<bool> {
    let needle = format!(r#""{key}""#);
    let idx = body.find(&needle)?;
    let rest = &body[idx + needle.len()..];
    let colon = rest.find(':')?;
    let after = rest[colon + 1..].trim_start();
    if after.starts_with("true") {
        Some(true)
    } else if after.starts_with("false") {
        Some(false)
    } else {
        None
    }
}

fn extract_json_f64(body: &str, key: &str) -> Option<f64> {
    let needle = format!(r#""{key}""#);
    let idx = body.find(&needle)?;
    let rest = &body[idx + needle.len()..];
    let colon = rest.find(':')?;
    let after = rest[colon + 1..].trim_start();
    if after.is_empty() || after.starts_with('"') || after.starts_with("null") {
        return None;
    }
    let end = after
        .find(|c: char| !(c.is_ascii_digit() || c == '-' || c == '+' || c == '.' || c == 'e' || c == 'E'))
        .unwrap_or(after.len());
    if end == 0 {
        return None;
    }
    after[..end].parse::<f64>().ok().filter(|v| v.is_finite())
}

pub fn parse_preferences(body: &str) -> Option<UiPreferences> {
    let mut prefs = UiPreferences::default();
    if let Some(t) = extract_json_str(body, "theme") {
        if matches!(t.as_str(), "ethereal" | "humanized" | "monochrome") {
            prefs.theme = t;
        }
    }
    if let Some(m) = extract_json_str(body, "motion") {
        if matches!(m.as_str(), "auto" | "high" | "reduced") {
            prefs.motion = m;
        }
    }
    if let Some(p) = extract_json_str(body, "ambientPosition") {
        if matches!(p.as_str(), "bottom-center" | "bottom-right" | "free-float") {
            prefs.ambient_position = p;
        }
    }
    if let Some(dp) = extract_json_str(body, "dockPosition") {
        if matches!(dp.as_str(), "left" | "center" | "right") {
            prefs.dock_position = dp;
        }
    }
    if let (Some(x),Some(y))=(extract_json_f64(body,"dockX"),extract_json_f64(body,"dockY")) {
        if x.is_finite() && y.is_finite() && (0.0..=1.0).contains(&x) && (0.0..=1.0).contains(&y) {
            prefs.dock_x=Some(x);prefs.dock_y=Some(y);
        }
    }
    if let Some(cs) = extract_json_str(body, "cursorSpeed") {
        if matches!(cs.as_str(), "standard" | "fastest") {
            prefs.cursor_speed = cs;
        }
    }
    if let Some(v) = extract_json_bool(body, "localVadEnabled") {
        prefs.local_vad_enabled = v;
    }
    if let Some(v) = extract_json_bool(body, "backgroundNoFocus") {
        prefs.background_no_focus = v;
        prefs.background_operation = v;
    }
    if let Some(v) = extract_json_bool(body, "alwaysListeningOptIn") {
        prefs.always_listening_opt_in = v;
    }
    if let Some(v) = extract_json_bool(body, "keepRunning")
        .or_else(|| extract_json_bool(body, "backgroundOperation"))
    {
        prefs.background_operation = v;
        if extract_json_bool(body, "backgroundNoFocus").is_none() {
            prefs.background_no_focus = v;
        }
    }
    if let (Some(x), Some(y)) = (
        extract_json_f64(body, "ambientX"),
        extract_json_f64(body, "ambientY"),
    ) {
        prefs.ambient_x = Some(if x == 0.0 { 0.0 } else { x });
        prefs.ambient_y = Some(if y == 0.0 { 0.0 } else { y });
    }
    Some(prefs)
}

pub fn preferences_json(prefs: &UiPreferences) -> String {
    let coords = match (
        prefs.ambient_x.filter(|v| v.is_finite()),
        prefs.ambient_y.filter(|v| v.is_finite()),
    ) {
        (Some(x), Some(y)) => {
            let nx = if x == 0.0 { 0.0 } else { x };
            let ny = if y == 0.0 { 0.0 } else { y };
            format!(r#","ambientX":{nx},"ambientY":{ny}"#)
        }
        _ => String::new(),
    };
    let coords = match (prefs.dock_x,prefs.dock_y) {
        (Some(x),Some(y)) if x.is_finite() && y.is_finite() && (0.0..=1.0).contains(&x) && (0.0..=1.0).contains(&y) => format!(r#"{coords},"dockX":{x},"dockY":{y}"#),
        _ => coords,
    };
    format!(
        r#"{{"theme":"{}","motion":"{}","ambientPosition":"{}","dockPosition":"{}","cursorSpeed":"{}","localVadEnabled":{},"backgroundNoFocus":{},"alwaysListeningOptIn":{},"backgroundOperation":{},"keepRunning":{}{}}}"#,
        prefs.theme,
        prefs.motion,
        prefs.ambient_position,
        prefs.dock_position,
        prefs.cursor_speed,
        prefs.local_vad_enabled,
        prefs.background_no_focus,
        prefs.always_listening_opt_in,
        prefs.background_operation,
        prefs.background_operation,
        coords
    )
}

fn api_base() -> String {
    let port = std::env::var("JARVIS_DESKTOP_API_PORT")
        .ok()
        .and_then(|v| v.parse::<u16>().ok())
        .filter(|p| *p > 0)
        .unwrap_or(API_DEFAULT_PORT);
    format!("http://127.0.0.1:{port}")
}

fn generate_desktop_token() -> String {
    let h1 = RandomState::new().build_hasher().finish();
    let mut hasher2 = RandomState::new().build_hasher();
    hasher2.write_u32(process::id());
    if let Ok(d) = SystemTime::now().duration_since(UNIX_EPOCH) {
        hasher2.write_u128(d.as_nanos());
    }
    let h2 = hasher2.finish();
    format!("{h1:016x}{h2:016x}")
}

fn constant_time_eq(a: &str, b: &str) -> bool {
    let (ab, bb) = (a.as_bytes(), b.as_bytes());
    if ab.len() != bb.len() {
        return false;
    }
    ab.iter().zip(bb.iter()).fold(0u8, |acc, (x, y)| acc | (x ^ y)) == 0
}

#[derive(Clone)]
pub struct DesktopState {
    pub client: reqwest::Client,
    pub ready: Arc<AtomicU8>,
    pub assets: PathBuf,
    pub resources: PathBuf,
    pub app: AppHandle<Wry>,
    pub tray: crate::TrayUi,
    pub prefs: Arc<Mutex<UiPreferences>>,
    pub token: Arc<String>,
    pub api: Arc<String>,
}

pub fn serve(
    listener: TcpListener,
    assets: PathBuf,
    resources: PathBuf,
    ready: Arc<AtomicU8>,
    app: AppHandle<Wry>,
    tray: crate::TrayUi,
    prefs: Arc<Mutex<UiPreferences>>,
) {
    tauri::async_runtime::spawn(async move {
        let result = run(listener, assets, resources, ready, app, tray, prefs).await;
        if let Err(error) = result {
            eprintln!("Desktop gateway stopped: {error}");
        }
    });
}

async fn run(
    listener: TcpListener,
    assets: PathBuf,
    resources: PathBuf,
    ready: Arc<AtomicU8>,
    app: AppHandle<Wry>,
    tray: crate::TrayUi,
    prefs: Arc<Mutex<UiPreferences>>,
) -> Result<(), Box<dyn std::error::Error>> {
    let listener = tokio::net::TcpListener::from_std(listener)?;
    let client = reqwest::Client::builder()
        .connect_timeout(Duration::from_secs(3))
        .redirect(reqwest::redirect::Policy::none())
        .no_proxy()
        .build()?;
    let state = DesktopState {
        client,
        ready,
        assets: assets.clone(),
        resources,
        app,
        tray,
        prefs,
        token: Arc::new(generate_desktop_token()),
        api: Arc::new(api_base()),
    };
    let app = Router::new()
        .route("/_desktop/start", get(startup))
        .route("/_desktop/retry", post(retry_startup))
        .route("/_desktop/version", get(version_meta))
        .route("/_desktop/window", post(window_mode))
        .route("/_desktop/overlay/state", post(overlay_state))
        .route("/_desktop/overlay/clear", post(overlay_clear))
        .route("/_desktop/overlay/regions", post(overlay_regions))
        .route("/_desktop/preferences", get(get_preferences).post(post_preferences))
        .route("/api/v1/{*path}", any(proxy))
        .merge(web_assets(&assets))
        .layer(axum::middleware::from_fn(local_only))
        .with_state(state);
    axum::serve(listener, app).await?;
    Ok(())
}

fn web_assets<S: Clone + Send + Sync + 'static>(assets: &std::path::Path) -> Router<S> {
    let index = ServeFile::new(assets.join("index.html"));
    let mut router = Router::new();
    // Sample the current entry document only on client routes. Missing chunks get a real 404.
    for path in ["/", "/index.html", "/ambient", "/overlay", "/tray-popover", "/login", "/setup", "/chat",
        "/settings", "/settings/{section}", "/devices", "/tools", "/history"] {
        router = router.route(path, get_service(index.clone()));
    }
    router.fallback_service(ServeDir::new(assets).append_index_html_on_directories(false))
}

pub fn fresh_document_path(path: &str) -> String {
    static BOOT: OnceLock<u128> = OnceLock::new();
    let stamp = BOOT.get_or_init(|| {
        SystemTime::now().duration_since(UNIX_EPOCH).unwrap_or_default().as_nanos()
    });
    // A fresh cache key on next launch also bypasses HTML cached by older executables.
    format!("{path}?nexaBoot={stamp}-{}", process::id())
}

async fn startup(State(state): State<DesktopState>) -> Response {
    let status = state.ready.load(Ordering::Acquire);
    if status == READY {
        return Redirect::to(&fresh_document_path("/")).into_response();
    }
    let failed = status == FAILED;
    let refresh = if failed {
        ""
    } else {
        r#"<meta http-equiv="refresh" content="1">"#
    };
    let headline = if failed {
        "Không thể kết nối tới NEXA"
    } else {
        "Đang khởi động NEXA…"
    };
    let subtitle = if failed {
        "Chưa kết nối được Core Server (cổng 8081) hoặc Windows Agent. Kiểm tra PostgreSQL và nhật ký trong .local\\runtime rồi thử lại."
    } else {
        "Đang đồng bộ PostgreSQL, Core Server và Windows Agent…"
    };
    let badge_text = if failed { "Mất kết nối" } else { "Đang chuẩn bị" };
    let badge_class = if failed { "badge err" } else { "badge" };
    let silk_class = if failed { "silk-halo err" } else { "silk-halo" };
    let action_block = if failed {
        format!(
            r#"<div class="actions">
          <form method="post" action="/_desktop/retry?token={token}"><button class="btn primary" type="submit">Thử kết nối lại</button></form>
          <a class="btn secondary" href="/_desktop/start">Kiểm tra lại</a>
        </div>"#,
            token = state.token
        )
    } else {
        r#"<div class="progress-track" aria-hidden="true"><div class="progress-bar"></div></div>"#.to_string()
    };

    let html = format!(
        r##"<!doctype html>
<html lang="vi">
<head>
  <meta charset="utf-8">
  <meta name="viewport" content="width=device-width, initial-scale=1">
  {refresh}
  <title>NEXA · Khởi động</title>
  <style>
    :root {{ color-scheme: dark; }}
    * {{ box-sizing: border-box; }}
    html, body {{ margin: 0; min-height: 100%; background: transparent; color: #e2e2ec; font-family: "Inter", "Segoe UI Variable Text", "Segoe UI", system-ui, -apple-system, sans-serif; }}
    body {{ display: grid; place-items: center; padding: 12px; min-height: 100dvh; }}
    .card {{
      width: min(440px, 100%);
      padding: 22px 18px;
      border-radius: 24px;
      border: 1px solid rgba(255, 255, 255, 0.1);
      background: rgba(16, 19, 30, 0.82); backdrop-filter: blur(32px) saturate(185%);
      box-shadow: 0 24px 48px -12px rgba(0, 0, 0, 0.78);
      display: grid;
      justify-items: center;
      text-align: center;
      gap: 14px;
    }}
    .silk-wrap {{ position: relative; width: 76px; height: 76px; display: grid; place-items: center; margin-bottom: 4px; }}
    .silk-halo {{ position: absolute; inset: -12px; border-radius: 9999px; background: radial-gradient(circle, rgba(184, 167, 236, 0.24), rgba(144, 209, 223, 0.08) 58%, transparent 74%); filter: blur(10px); animation: breathe 4s ease-in-out infinite; }}
    .silk-halo.err {{ background: radial-gradient(circle, rgba(248, 113, 113, 0.24), transparent 70%); animation: none; }}
    @keyframes breathe {{ 0%, 100% {{ transform: scale(0.96); opacity: 0.75; }} 50% {{ transform: scale(1.06); opacity: 1; }} }}
    .badge {{
      display: inline-flex; align-items: center; padding: 4px 12px; border-radius: 9999px;
      border: 1px solid rgba(169, 154, 245, 0.3); background: rgba(169, 154, 245, 0.12);
      color: #cabeff; font-size: 11px; font-weight: 500; letter-spacing: 0.04em;
    }}
    .badge.err {{ border-color: rgba(248, 113, 113, 0.35); background: rgba(248, 113, 113, 0.14); color: #fecaca; }}
    .brand {{ margin: 0; font-size: 13px; font-weight: 600; letter-spacing: 0.18em; color: #e7e0f2; }}
    h1 {{ margin: 0; font-size: 18px; font-weight: 300; color: #e2e2ec; }}
    .msg {{ margin: 0; font-size: 13px; line-height: 1.55; color: #c9c4d3; opacity: 0.78; }}
    .progress-track {{ width: 100%; height: 3px; border-radius: 9999px; background: rgba(255, 255, 255, 0.08); overflow: hidden; margin-top: 6px; }}
    .progress-bar {{ width: 42%; height: 100%; border-radius: 9999px; background: linear-gradient(90deg, #a99af5, #90d1df); animation: slide 1.4s ease-in-out infinite; }}
    @keyframes slide {{ 0% {{ transform: translateX(-110%); }} 100% {{ transform: translateX(250%); }} }}
    .actions {{ display: flex; flex-wrap: wrap; justify-content: center; gap: 10px; margin-top: 6px; }}
    .btn {{ display: inline-flex; align-items: center; justify-content: center; height: 36px; padding: 0 16px; border-radius: 10px; font: inherit; font-size: 13px; font-weight: 600; text-decoration: none; cursor: pointer; }}
    .btn.primary {{ border: none; background: linear-gradient(135deg, #a99af5, #91cfd8); color: #090a0e; }}
    .btn.secondary {{ border: 1px solid rgba(255, 255, 255, 0.12); background: rgba(255, 255, 255, 0.06); color: #e2e2ec; }}
  </style>
</head>
<body>
  <main class="card">
    <div class="silk-wrap" aria-hidden="true">
      <div class="{silk_class}"></div>
      <svg width="56" height="56" viewBox="0 0 32 32" fill="none">
        <defs>
          <linearGradient id="sa" x1="0%" y1="0%" x2="100%" y2="100%">
            <stop offset="0%" stop-color="#E7E0F2" stop-opacity="0.96"/>
            <stop offset="52%" stop-color="#B8A7EC" stop-opacity="0.92"/>
            <stop offset="100%" stop-color="#91CFD8" stop-opacity="0.88"/>
          </linearGradient>
          <linearGradient id="sb" x1="100%" y1="0%" x2="0%" y2="100%">
            <stop offset="0%" stop-color="#91CFD8" stop-opacity="0.9"/>
            <stop offset="100%" stop-color="#B8A7EC" stop-opacity="0.82"/>
          </linearGradient>
        </defs>
        <path d="M7 23C7 16 11 10 18 8C14 13 14 19 19 23C15 25 10 26 7 23Z" fill="url(#sa)"/>
        <path d="M12 9C15 5 21 6 25 10C21 13 19 17 21 22C17 20 13 17 12 9Z" fill="url(#sb)"/>
      </svg>
    </div>
    <p class="brand">NEXA</p>
    <span class="{badge_class}">{badge_text}</span>
    <h1>{headline}</h1>
    <p class="msg" role="status">{subtitle}</p>
    {action_block}
  </main>
</body>
</html>"##
    );

    let mut response = Html(html).into_response();
    response
        .headers_mut()
        .insert(header::CACHE_CONTROL, header::HeaderValue::from_static("no-store"));
    response
}

fn valid_desktop_token(state: &DesktopState, headers: &HeaderMap, uri: Option<&Uri>) -> bool {
    if headers
        .get("x-jarvis-desktop-token")
        .and_then(|v| v.to_str().ok())
        .is_some_and(|val| constant_time_eq(val, state.token.as_str()))
    {
        return true;
    }
    if let Some(u) = uri {
        if let Some(q) = u.query() {
            return q.split('&').any(|pair| {
                pair.strip_prefix("token=")
                    .is_some_and(|val| constant_time_eq(val, state.token.as_str()))
            });
        }
    }
    false
}

async fn retry_startup(
    State(state): State<DesktopState>,
    headers: HeaderMap,
    uri: Uri,
) -> Response {
    if crate::preview() { return StatusCode::FORBIDDEN.into_response(); }
    if !valid_desktop_token(&state, &headers, Some(&uri)) {
        return StatusCode::FORBIDDEN.into_response();
    }
    if state
        .ready
        .compare_exchange(FAILED, STARTING, Ordering::AcqRel, Ordering::Acquire)
        .is_ok()
    {
        crate::spawn_startup_check(
            state.app.clone(),
            state.resources.clone(),
            state.ready.clone(),
            state.tray.status.clone(),
        );
    }
    Redirect::to("/_desktop/start").into_response()
}

async fn version_meta(State(state): State<DesktopState>, req_headers: HeaderMap) -> Response {
    let status_label = match state.ready.load(Ordering::Acquire) {
        READY => "ready",
        FAILED => "failed",
        _ => "starting",
    };
    let meta_path = state.assets.join("build-meta.json");
    let body = fs::read_to_string(&meta_path).unwrap_or_else(|_| {
        format!(
            r#"{{"application":"NEXA","brand":"NEXA","version":"2.0.0-sentient","buildId":"dev-fallback","multiWindow":false,"status":"{status_label}"}}"#
        )
    });
    let mut response = (
        StatusCode::OK,
        [(header::CONTENT_TYPE, "application/json; charset=utf-8")],
        body,
    )
        .into_response();
    let is_same_origin = req_headers
        .get("sec-fetch-site")
        .and_then(|v| v.to_str().ok())
        == Some("same-origin");
    let headers = response.headers_mut();
    headers.insert(header::CACHE_CONTROL, header::HeaderValue::from_static("no-store"));
    headers.insert("x-jarvis-desktop-shell", header::HeaderValue::from_static("1"));
    headers.insert(
        "x-jarvis-desktop-status",
        header::HeaderValue::from_static(status_label),
    );
    let ambient_vis = crate::AMBIENT_OPEN.load(Ordering::Acquire);
    if is_same_origin {
        headers.insert(
            "x-jarvis-ambient-visible",
            header::HeaderValue::from_static(if ambient_vis { "1" } else { "0" }),
        );
        headers.insert(
            "x-jarvis-ambient-drag",
            header::HeaderValue::from_static("1"),
        );
        if let Ok(tok) = header::HeaderValue::from_str(state.token.as_str()) {
            headers.insert("x-jarvis-desktop-token", tok);
        }
    }
    response
}

fn query_param<'a>(uri: &'a Uri, key: &str) -> Option<&'a str> {
    uri.query()?.split('&').find_map(|pair| {
        let mut it = pair.splitn(2, '=');
        if it.next() == Some(key) {
            it.next()
        } else {
            None
        }
    })
}

async fn window_mode(
    State(state): State<DesktopState>,
    headers: HeaderMap,
    uri: Uri,
) -> Response {
    if !valid_desktop_token(&state, &headers, None) {
        return StatusCode::FORBIDDEN.into_response();
    }
    let mode = query_param(&uri, "mode").unwrap_or("workspace");
    if mode == "ambient-drag" {
        let open = crate::can_start_ambient_drag(&state.app);
        if !open {
            let mut response = (
                StatusCode::CONFLICT,
                [(header::CONTENT_TYPE, "application/json; charset=utf-8")],
                r#"{"mode":"ambient-drag","error":"ambient_hidden"}"#,
            )
                .into_response();
            response
                .headers_mut()
                .insert(header::CACHE_CONTROL, header::HeaderValue::from_static("no-store"));
            return response;
        }
        crate::start_ambient_drag(&state.app);
        let mut response = (
            StatusCode::OK,
            [(header::CONTENT_TYPE, "application/json; charset=utf-8")],
            r#"{"mode":"ambient-drag"}"#,
        )
            .into_response();
        response
            .headers_mut()
            .insert(header::CACHE_CONTROL, header::HeaderValue::from_static("no-store"));
        return response;
    }
    let pos_default = state
        .prefs
        .lock()
        .map(|p| p.ambient_position.clone())
        .unwrap_or_else(|_| "free-float".to_string());
    let pos = query_param(&uri, "pos").unwrap_or(pos_default.as_str());
    let w = query_param(&uri, "w")
        .and_then(|v| v.parse::<f64>().ok())
        .unwrap_or(104.);
    let h = query_param(&uri, "h")
        .and_then(|v| v.parse::<f64>().ok())
        .unwrap_or(104.);
    if !w.is_finite() || !h.is_finite() {
        return StatusCode::BAD_REQUEST.into_response();
    }

    let label = match mode {
        // Only a real click on the tray's Quit item may start shutdown.
        // The renderer only acknowledges completion of voice/speech cleanup.
        "exit" if crate::tray_host::QUITTING.load(Ordering::Acquire) => {
            state.app.exit(0);
            "exit"
        }
        "exit" => return StatusCode::FORBIDDEN.into_response(),
        "tray-sync" => {
            crate::dispatch(&state.app, crate::Action::Sync, None);
            "tray-sync"
        }
        "tray-attention" => {
            crate::dispatch(&state.app, crate::Action::Attention, None);
            "tray-attention"
        }
        "tray-dismiss" => {
            let Some(rev) = query_param(&uri, "rev").and_then(|v| v.parse::<u64>().ok()) else {
                return StatusCode::BAD_REQUEST.into_response();
            };
            crate::dispatch(&state.app, crate::Action::Dismiss, Some(rev));
            "tray-dismiss"
        }
        "voice" => {
            crate::dispatch(&state.app, crate::Action::Summon, None);
            "voice"
        }
        "ambient" | "compact" => {
            crate::dispatch(&state.app, crate::Action::Attention, None);
            mode
        }
        "auth" => {
            crate::orb_window::login(&state.app);
            "auth"
        }
        "dock-snap" => {
            crate::orb_window::snap(&state.app, pos, true);
            "dock-snap"
        }
        "emergency-stop" => {
            let elapsed_us = crate::tray_host::trigger_emergency_stop(&state.app, false);
            let elapsed_ms = (elapsed_us as f64) / 1000.0;
            let body = format!(r#"{{"mode":"emergency-stop","cleared":true,"elapsedMs":{elapsed_ms:.3}}}"#);
            let mut response = (
                StatusCode::OK,
                [(header::CONTENT_TYPE, "application/json; charset=utf-8")],
                body,
            )
                .into_response();
            response
                .headers_mut()
                .insert(header::CACHE_CONTROL, header::HeaderValue::from_static("no-store"));
            return response;
        }
        "tray-popover-hide" => {
            crate::hide_tray_popover(&state.app);
            "tray-popover-hide"
        }
        "toggle-text" => {
            crate::dispatch(&state.app, crate::Action::ToggleText, None);
            "toggle-text"
        }
        "ambient-hide" => {
            crate::dispatch(&state.app, crate::Action::Dismiss, None);
            "ambient-hide"
        }
        "ambient-resize" => {
            crate::orb_window::resize(&state.app, w, h, pos);
            "ambient-resize"
        }
        "settings" => {
            crate::open_workspace(&state.app, Some("/settings"));
            "settings"
        }
        "hide" => {
            crate::dispatch(&state.app, crate::Action::Dismiss, None);
            "hide"
        }
        _ => {
            crate::open_workspace(&state.app, None);
            "workspace"
        }
    };

    let body = format!(r#"{{"mode":"{label}"}}"#);
    let mut response = (
        StatusCode::OK,
        [(header::CONTENT_TYPE, "application/json; charset=utf-8")],
        body,
    )
        .into_response();
    response
        .headers_mut()
        .insert(header::CACHE_CONTROL, header::HeaderValue::from_static("no-store"));
    response
}

async fn get_preferences(State(state): State<DesktopState>) -> Response {
    let body = state
        .prefs
        .lock()
        .map(|p| preferences_json(&p))
        .unwrap_or_else(|_| preferences_json(&UiPreferences::default()));
    let mut response = (
        StatusCode::OK,
        [(header::CONTENT_TYPE, "application/json; charset=utf-8")],
        body,
    )
        .into_response();
    response
        .headers_mut()
        .insert(header::CACHE_CONTROL, header::HeaderValue::from_static("no-store"));
    response
}

async fn post_preferences(
    State(state): State<DesktopState>,
    headers: HeaderMap,
    request: Request<Body>,
) -> Response {
    if !valid_desktop_token(&state, &headers, None) {
        return StatusCode::FORBIDDEN.into_response();
    }
    let Ok(bytes) = to_bytes(request.into_body(), 2048).await else {
        return StatusCode::BAD_REQUEST.into_response();
    };
    let Ok(text) = std::str::from_utf8(&bytes) else {
        return StatusCode::BAD_REQUEST.into_response();
    };
    let prev_snapshot = state.prefs.lock().ok().map(|p| p.clone());
    let mut next = parse_preferences(text).unwrap_or_default();
    if next.ambient_x.is_none() || next.ambient_y.is_none() {
        if let Some(ref prev) = prev_snapshot {
            if prev.ambient_position == next.ambient_position {
                next.ambient_x = prev.ambient_x;
                next.ambient_y = prev.ambient_y;
            }
        }
    }
    if let Ok(mut guard) = state.prefs.lock() {
        // Geometry has one writer: native drag or explicit dock-snap, never a stale settings snapshot.
        next.dock_position=guard.dock_position.clone();next.dock_x=guard.dock_x;next.dock_y=guard.dock_y;
        save_preferences(&next);
        *guard=next.clone();
    }
    let body = preferences_json(&next);
    let broadcast = format!(
        "window.dispatchEvent(new CustomEvent('nexa-prefs-updated',{{detail:{{...{body},geometrySnapshot:false}}}}));"
    );
    for label in [crate::MAIN, crate::TRAY_POPOVER] {
        if let Some(win) = tauri::Manager::get_webview_window(&state.app, label) {
            let _ = win.eval(&broadcast);
        }
    }
    let mut response = (
        StatusCode::OK,
        [(header::CONTENT_TYPE, "application/json; charset=utf-8")],
        body,
    )
        .into_response();
    response
        .headers_mut()
        .insert(header::CACHE_CONTROL, header::HeaderValue::from_static("no-store"));
    response
}

async fn overlay_state(
    State(state): State<DesktopState>,
    headers: HeaderMap,
    request: Request<Body>,
) -> Response {
    if !valid_desktop_token(&state, &headers, None) {
        return StatusCode::FORBIDDEN.into_response();
    }
    let Ok(bytes) = to_bytes(request.into_body(), 65_536).await else {
        return StatusCode::BAD_REQUEST.into_response();
    };
    let Ok(text) = std::str::from_utf8(&bytes) else {
        return StatusCode::BAD_REQUEST.into_response();
    };
    let trimmed = text.trim();
    if !trimmed.starts_with('{') || !trimmed.ends_with('}') {
        return StatusCode::BAD_REQUEST.into_response();
    }
    crate::overlay_window::push_state(&state.app, trimmed.to_owned());
    let mut response = (
        StatusCode::OK,
        [(header::CONTENT_TYPE, "application/json; charset=utf-8")],
        r#"{"ok":true}"#,
    )
        .into_response();
    response
        .headers_mut()
        .insert(header::CACHE_CONTROL, header::HeaderValue::from_static("no-store"));
    response
}

async fn overlay_clear(State(state): State<DesktopState>, headers: HeaderMap) -> Response {
    if !valid_desktop_token(&state, &headers, None) {
        return StatusCode::FORBIDDEN.into_response();
    }
    let elapsed_us = crate::overlay_window::clear_now(&state.app);
    let elapsed_ms = (elapsed_us as f64) / 1000.0;
    let body = format!(r#"{{"cleared":true,"elapsedMs":{elapsed_ms:.3}}}"#);
    let mut response = (
        StatusCode::OK,
        [(header::CONTENT_TYPE, "application/json; charset=utf-8")],
        body,
    )
        .into_response();
    response
        .headers_mut()
        .insert(header::CACHE_CONTROL, header::HeaderValue::from_static("no-store"));
    response
}

async fn overlay_regions(
    State(state): State<DesktopState>,
    headers: HeaderMap,
    request: Request<Body>,
) -> Response {
    if !valid_desktop_token(&state, &headers, None) {
        return StatusCode::FORBIDDEN.into_response();
    }
    let Ok(bytes) = to_bytes(request.into_body(), 16_384).await else {
        return StatusCode::BAD_REQUEST.into_response();
    };
    let Ok(text) = std::str::from_utf8(&bytes) else {
        return StatusCode::BAD_REQUEST.into_response();
    };
    crate::overlay_window::set_regions(&state.app, text);
    let mut response = (
        StatusCode::OK,
        [(header::CONTENT_TYPE, "application/json; charset=utf-8")],
        r#"{"ok":true}"#,
    )
        .into_response();
    response
        .headers_mut()
        .insert(header::CACHE_CONTROL, header::HeaderValue::from_static("no-store"));
    response
}

async fn local_only(request: Request<Body>, next: axum::middleware::Next) -> Response {
    let headers = request.headers();
    let host_ok = headers.get(header::HOST).and_then(|v| v.to_str().ok()) == Some(host());
    let sender_origin = headers.get(header::ORIGIN).and_then(|v| v.to_str().ok());
    let sec_fetch = headers.get("sec-fetch-site").and_then(|v| v.to_str().ok());
    let is_safe = matches!(*request.method(), Method::GET | Method::HEAD);

    let origin_ok = if is_safe {
        sender_origin.is_none_or(|o| o == origin())
    } else {
        sender_origin == Some(origin())
    };
    let fetch_site_ok = if is_safe {
        sec_fetch.is_none_or(|s| s == "same-origin" || s == "none")
    } else {
        sec_fetch == Some("same-origin")
    };

    if !host_ok || !origin_ok || !fetch_site_ok {
        return StatusCode::FORBIDDEN.into_response();
    }
    let mut response = next.run(request).await;
    if response.headers().get(header::CONTENT_TYPE).and_then(|value| value.to_str().ok())
        .is_some_and(|mime| mime.split(';').next() == Some("text/html"))
    {
        response.headers_mut().insert(
            header::CACHE_CONTROL,
            header::HeaderValue::from_static("no-store"),
        );
    }
    response.headers_mut().insert(
        header::CONTENT_SECURITY_POLICY,
        header::HeaderValue::from_static(
            "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data: blob:; font-src 'self' data:; connect-src 'self'; media-src 'self' blob:; object-src 'none'; base-uri 'self'; frame-ancestors 'none'; form-action 'self'",
        ),
    );
    response
}

async fn proxy(State(state): State<DesktopState>, request: Request<Body>) -> Response {
    if crate::preview() || state.ready.load(Ordering::Acquire) != READY {
        return StatusCode::SERVICE_UNAVAILABLE.into_response();
    }
    let (parts, body) = request.into_parts();
    let Some(path) = parts.uri.path_and_query() else {
        return StatusCode::BAD_REQUEST.into_response();
    };
    let response = state
        .client
        .request(parts.method, format!("{}{path}", state.api))
        .headers(filtered(
            &parts.headers,
            &[
                "accept",
                "content-type",
                "cookie",
                "origin",
                "x-csrf-token",
                "x-xsrf-token",
                "idempotency-key",
                "last-event-id",
            ],
        ))
        .body(reqwest::Body::wrap_stream(body.into_data_stream()))
        .send()
        .await;
    let Ok(upstream) = response else {
        return StatusCode::BAD_GATEWAY.into_response();
    };
    let status = upstream.status();
    let headers = filtered(
        upstream.headers(),
        &["content-type", "cache-control", "set-cookie", "retry-after"],
    );
    let mut response = Response::new(Body::from_stream(upstream.bytes_stream()));
    *response.status_mut() = status;
    *response.headers_mut() = headers;
    response
}

fn filtered(headers: &HeaderMap, allowed: &[&'static str]) -> HeaderMap {
    let mut result = HeaderMap::new();
    for name in allowed {
        for value in headers.get_all(*name) {
            result.append(*name, value.clone());
        }
    }
    result
}

#[cfg(test)]
mod tests {
    #[test]
    fn free_dock_coordinates_roundtrip_without_changing_input_mode() {
        let prefs=super::parse_preferences(r#"{"dockPosition":"center","dockX":0.123,"dockY":0.234,"backgroundNoFocus":true}"#).unwrap();
        assert_eq!((prefs.dock_x,prefs.dock_y),(Some(0.123),Some(0.234)));
        assert!(prefs.background_no_focus);
        let restored=super::parse_preferences(&super::preferences_json(&prefs)).unwrap();
        assert_eq!((restored.dock_x,restored.dock_y),(prefs.dock_x,prefs.dock_y));
        let invalid=super::parse_preferences(r#"{"dockX":1.1,"dockY":0.5}"#).unwrap();
        assert_eq!((invalid.dock_x,invalid.dock_y),(None,None));
    }

    use super::*;

    #[test]
    fn serves_current_entry_without_cache_and_missing_chunks_as_404() {
        tauri::async_runtime::block_on(async {
            let dir = PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("target")
                .join(format!("web-cache-test-{}", process::id()));
            fs::create_dir_all(&dir).unwrap();
            fs::write(dir.join("index.html"), "<html>first build</html>").unwrap();
            fs::write(dir.join("chunk-current.js"), "export {};").unwrap();

            let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
            let base = format!("http://{}", listener.local_addr().unwrap());
            let router: Router = web_assets(&dir).layer(axum::middleware::from_fn(local_only));
            let server = tauri::async_runtime::spawn(async move {
                axum::serve(listener, router).await.unwrap();
            });
            let client = reqwest::Client::builder().no_proxy().build().unwrap();
            let get = |path: &str| client.get(format!("{base}{path}")).header(header::HOST, HOST);

            let ambient = fresh_document_path("/ambient");
            assert_eq!(ambient, fresh_document_path("/ambient"));
            for (path, expected) in [(&ambient[..], "first build"), ("/settings/chung", "second build")] {
                let document = get(path).send().await.unwrap();
                assert_eq!(document.status(), StatusCode::OK);
                assert_eq!(document.headers()[header::CACHE_CONTROL], "no-store");
                assert!(document.text().await.unwrap().contains(expected));
                fs::write(dir.join("index.html"), "<html>second build</html>").unwrap();
            }
            let current = get(&ambient).send().await.unwrap();
            assert!(current.text().await.unwrap().contains("second build"));
            let missing = get("/chunk-old.js").send().await.unwrap();
            assert_eq!(missing.status(), StatusCode::NOT_FOUND);
            assert!(!missing.headers().get(header::CONTENT_TYPE)
                .is_some_and(|value| value.as_bytes().starts_with(b"text/html")));
            let current_chunk = get("/chunk-current.js").send().await.unwrap();
            assert_eq!(current_chunk.status(), StatusCode::OK);
            assert_eq!(current_chunk.text().await.unwrap(), "export {};");
            server.abort();
        });
    }

    #[test]
    fn defaults_keep_running_true_and_free_float() {
        let def = UiPreferences::default();
        assert_eq!(def.background_operation, true);
        assert_eq!(def.local_vad_enabled, false);
        assert_eq!(def.ambient_position, "free-float");
        assert_eq!(def.ambient_x, None);
        assert_eq!(def.ambient_y, None);
    }

    #[test]
    fn parses_legacy_background_operation_and_new_keep_running() {
        let legacy = parse_preferences(
            r#"{"theme":"humanized","ambientPosition":"bottom-right","backgroundOperation":false}"#,
        )
        .unwrap();
        assert_eq!(legacy.theme, "humanized");
        assert_eq!(legacy.ambient_position, "bottom-right");
        assert_eq!(legacy.background_operation, false);

        let modern = parse_preferences(
            r#"{"backgroundOperation":false,"keepRunning":true,"ambientX":320.5,"ambientY":-120}"#,
        )
        .unwrap();
        assert_eq!(modern.background_operation, true);
        assert_eq!(modern.ambient_x, Some(320.5));
        assert_eq!(modern.ambient_y, Some(-120.0));
    }

    #[test]
    fn rejects_partial_or_invalid_coordinates_and_roundtrips_json() {
        let partial = parse_preferences(r#"{"ambientX":100,"ambientY":"bad"}"#).unwrap();
        assert_eq!(partial.ambient_x, None);
        assert_eq!(partial.ambient_y, None);

        let prefs = UiPreferences {
            theme: "ethereal".to_string(),
            motion: "reduced".to_string(),
            ambient_position: "free-float".to_string(),
            dock_x:None,
            dock_y:None,
            dock_position: "right".to_string(),
            cursor_speed: "standard".to_string(),
            local_vad_enabled: false,
            background_no_focus: true,
            always_listening_opt_in: true,
            background_operation: true,
            ambient_x: Some(410.5),
            ambient_y: Some(620.0),
        };
        let encoded = preferences_json(&prefs);
        assert!(encoded.contains(r#""keepRunning":true"#));
        assert!(encoded.contains(r#""backgroundOperation":true"#));
        assert!(encoded.contains(r#""dockPosition":"right""#));
        assert!(encoded.contains(r#""cursorSpeed":"standard""#));
        assert!(encoded.contains(r#""localVadEnabled":false"#));
        assert!(encoded.contains(r#""backgroundNoFocus":true"#));
        let decoded = parse_preferences(&encoded).unwrap();
        assert_eq!(decoded, prefs);
    }
}
