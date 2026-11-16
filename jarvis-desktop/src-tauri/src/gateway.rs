use axum::{
    body::Body,
    extract::State,
    http::{header, HeaderMap, Request, StatusCode},
    response::{Html, IntoResponse, Redirect, Response},
    routing::{any, get},
    Router,
};
use std::{net::TcpListener, path::PathBuf, sync::{Arc, atomic::{AtomicU8, Ordering}}, time::Duration};
use tower_http::services::{ServeDir, ServeFile};

pub const ORIGIN: &str = "http://127.0.0.1:8080";
const HOST: &str = "127.0.0.1:8080";
const API: &str = "http://127.0.0.1:8081";

pub fn serve(listener: TcpListener, assets: PathBuf, ready: Arc<AtomicU8>) {
    tauri::async_runtime::spawn(async move {
        let result = run(listener, assets, ready).await;
        if let Err(error) = result {
            eprintln!("Desktop gateway stopped: {error}");
        }
    });
}

async fn run(listener: TcpListener, assets: PathBuf, ready: Arc<AtomicU8>) -> Result<(), Box<dyn std::error::Error>> {
    let listener = tokio::net::TcpListener::from_std(listener)?;
    let client = reqwest::Client::builder()
        .connect_timeout(Duration::from_secs(3))
        .redirect(reqwest::redirect::Policy::none())
        .no_proxy()
        .build()?;
    let app = Router::new()
        .route("/_desktop/start", get(startup))
        .route("/api/v1/{*path}", any(proxy))
        .fallback_service(ServeDir::new(&assets).fallback(ServeFile::new(assets.join("index.html"))))
        .layer(axum::middleware::from_fn(local_only))
        .with_state((client, ready));
    axum::serve(listener, app).await?;
    Ok(())
}

pub const STARTING: u8 = 0;
pub const READY: u8 = 1;
pub const FAILED: u8 = 2;

async fn startup(State((_, ready)): State<(reqwest::Client, Arc<AtomicU8>)>) -> Response {
    let (refresh, message) = match ready.load(Ordering::Acquire) {
        READY => return Redirect::to("/").into_response(),
        FAILED => ("", "Không khởi động được Server hoặc Windows Agent. Xem nhật ký launcher, sau đó thoát NEXA từ khay hệ thống và mở lại."),
        _ => (r#"<meta http-equiv="refresh" content="1">"#, "Đang kiểm tra Server, PostgreSQL và Windows Agent…"),
    };
    let mut response = Html(format!(
        r#"<!doctype html><html lang="vi"><head><meta charset="utf-8">{refresh}<title>NEXA</title></head><body><main><h1>NEXA</h1><p role="status">{message}</p></main></body></html>"#
    )).into_response();
    response.headers_mut().insert(header::CACHE_CONTROL, header::HeaderValue::from_static("no-store"));
    response
}
async fn local_only(request: Request<Body>, next: axum::middleware::Next) -> Response {
    let headers = request.headers();
    if headers.get(header::HOST).and_then(|value| value.to_str().ok()) != Some(HOST)
        || headers.get(header::ORIGIN).is_some_and(|origin| origin != ORIGIN)
        || headers.get("sec-fetch-site").is_some_and(|site| site == "cross-site")
    {
        return StatusCode::FORBIDDEN.into_response();
    }
    let mut response = next.run(request).await;
    response.headers_mut().insert(header::CONTENT_SECURITY_POLICY, header::HeaderValue::from_static(
        "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data: blob:; font-src 'self' data:; connect-src 'self'; media-src 'self' blob:; object-src 'none'; base-uri 'self'; frame-ancestors 'none'; form-action 'self'",
    ));
    response
}

async fn proxy(State((client, ready)): State<(reqwest::Client, Arc<AtomicU8>)>, request: Request<Body>) -> Response {
    if ready.load(Ordering::Acquire) != READY {
        return StatusCode::SERVICE_UNAVAILABLE.into_response();
    }
    let (parts, body) = request.into_parts();
    let Some(path) = parts.uri.path_and_query() else {
        return StatusCode::BAD_REQUEST.into_response();
    };
    let response = client
        .request(parts.method, format!("{API}{path}"))
        .headers(filtered(&parts.headers, &["accept", "content-type", "cookie", "origin",
            "x-csrf-token", "x-xsrf-token", "idempotency-key", "last-event-id"]))
        .body(reqwest::Body::wrap_stream(body.into_data_stream()))
        .send().await;
    let Ok(upstream) = response else {
        return StatusCode::BAD_GATEWAY.into_response();
    };
    let status = upstream.status();
    let headers = filtered(upstream.headers(), &["content-type", "cache-control", "set-cookie", "retry-after"]);
    let mut response = Response::new(Body::from_stream(upstream.bytes_stream()));
    *response.status_mut() = status;
    // Preserve backend status and the multiple Set-Cookie headers.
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

