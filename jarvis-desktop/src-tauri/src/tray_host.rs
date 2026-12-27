//! One native window owner for visibility, global OS hotkeys (Ctrl+Space, Ctrl+D),
//! and listen-only double-Esc emergency stop (< 100ms overlay clear + cancel).
use crate::MAIN;
use std::sync::atomic::{AtomicBool, AtomicU32, AtomicU64, Ordering};
use std::sync::OnceLock;
use std::time::{SystemTime, UNIX_EPOCH};
use tauri::{AppHandle, Manager, WebviewWindow, Wry};
use windows_sys::Win32::{
    System::Threading::GetCurrentThreadId,
    UI::{
        Input::KeyboardAndMouse::{
            RegisterHotKey, UnregisterHotKey, MOD_CONTROL, MOD_NOREPEAT, VK_ESCAPE, VK_SPACE,
        },
        WindowsAndMessaging::{
            CallNextHookEx, GetMessageW, GetWindowDisplayAffinity, PeekMessageW,
            PostThreadMessageW, SetWindowDisplayAffinity, SetWindowsHookExW, UnhookWindowsHookEx,
            HHOOK, KBDLLHOOKSTRUCT, MSG, PM_NOREMOVE, WDA_NONE, WH_KEYBOARD_LL,
            LLKHF_INJECTED, WM_HOTKEY, WM_KEYDOWN, WM_KEYUP, WM_QUIT, WM_SYSKEYDOWN, WM_SYSKEYUP,
        },
    },
};

const VK_D: u32 = 0x44;
pub const DOUBLE_ESC_WINDOW_MS: u64 = 600;

static PINNED: AtomicBool = AtomicBool::new(false);
static REVISION: AtomicU64 = AtomicU64::new(0);
static HOTKEY_THREAD: AtomicU32 = AtomicU32::new(0);
const NEXA_INJECTED_TAG: usize = 0x4e455841;
#[derive(Default)]
struct EscapePair {
    held: bool,
    previous: u64,
}

impl EscapePair {
    fn accepts(&mut self, down: bool, flags: u32, extra: usize, now: u64) -> bool {
        if flags & LLKHF_INJECTED != 0 || extra == NEXA_INJECTED_TAG {
            return false;
        }
        if !down {
            self.held = false;
            return false;
        }
        if self.held {
            return false;
        }
        self.held = true;
        let stop = is_double_escape(now, self.previous);
        self.previous = if stop { 0 } else { now };
        stop
    }
}

// The listener is owned by the single message thread. No locks or OS calls in the classifier.
thread_local! {
    static ESCAPES: std::cell::RefCell<EscapePair> = std::cell::RefCell::new(EscapePair::default());
}
static HOOK_APP: OnceLock<AppHandle<Wry>> = OnceLock::new();
pub static QUITTING: AtomicBool = AtomicBool::new(false);

pub fn is_double_escape(now_ms: u64, last_ms: u64) -> bool {
    last_ms > 0 && now_ms >= last_ms && (now_ms - last_ms) < DOUBLE_ESC_WINDOW_MS
}

fn now_epoch_ms() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as u64)
        .unwrap_or(0)
}

/// Listen only. Auto-repeat and synthetic events cannot form or release an Owner press.
unsafe extern "system" fn esc_hook_proc(code: i32, wparam: usize, lparam: isize) -> isize {
    let down = wparam == WM_KEYDOWN as usize || wparam == WM_SYSKEYDOWN as usize;
    let up = wparam == WM_KEYUP as usize || wparam == WM_SYSKEYUP as usize;
    if code >= 0 && (down || up) {
        let info = lparam as *const KBDLLHOOKSTRUCT;
        if !info.is_null() && (*info).vkCode == VK_ESCAPE as u32 {
            let stop = ESCAPES.with(|pair| {
                pair.borrow_mut()
                    .accepts(down, (*info).flags, (*info).dwExtraInfo, now_epoch_ms())
            });
            if stop {
                if let Some(app) = HOOK_APP.get() {
                    let handle = app.clone();
                    // Never block inside the OS keyboard hook callback.
                    std::thread::spawn(move || trigger_emergency_stop(&handle, true));
                }
            }
        }
    }
    CallNextHookEx(std::ptr::null_mut(), code, wparam, lparam)
}

pub fn trigger_emergency_stop(app: &AppHandle<Wry>, notify_renderer: bool) -> u128 {
    let elapsed_us = crate::overlay_window::clear_now(app);
    if notify_renderer {
        let elapsed_ms = (elapsed_us as f64) / 1000.0;
        if let Some(win) = app.get_webview_window(MAIN) {
            let _ = win.eval(format!(
                "window.dispatchEvent(new CustomEvent('nexa-emergency-stop',{{detail:{{source:'native',elapsedMs:{elapsed_ms:.3}}}}}));"
            ));
        }
    }
    elapsed_us
}

/// Owner explicitly permits NEXA UI in screen capture for visual QA.
/// Apply and verify WDA_NONE only on this NEXA-owned window.
pub fn capture_visible(win: &WebviewWindow<Wry>) -> bool {
    let Ok(hwnd) = win.hwnd() else { return false };
    let mut affinity = 0;
    unsafe {
        if GetWindowDisplayAffinity(hwnd.0, &mut affinity) != 0 && affinity == WDA_NONE {
            return true;
        }
        SetWindowDisplayAffinity(hwnd.0, WDA_NONE) != 0
            && GetWindowDisplayAffinity(hwnd.0, &mut affinity) != 0
            && affinity == WDA_NONE
    }
}

#[derive(Clone, Copy)]
pub enum Action {
    Summon,
    Toggle,
    ToggleText,
    Pin(bool),
    Dismiss,
    Attention,
    Sync,
}

fn describe(action: Action, pinned: bool, visible: bool) -> &'static str {
    match action {
        Action::Summon => "orb",
        Action::Toggle if visible => "hidden",
        Action::Toggle => "orb",
        Action::ToggleText => "text",
        Action::Pin(true) => "pin",
        Action::Pin(false) => "unpin",
        Action::Dismiss if pinned => "rest",
        Action::Dismiss => "hidden",
        Action::Attention => "attention",
        Action::Sync if !visible => "hidden",
        Action::Sync if pinned => "pin",
        Action::Sync => "orb",
    }
}

pub fn dispatch(app: &AppHandle<Wry>, action: Action, expected: Option<u64>) {
    let handle = app.clone();
    let _ = app.run_on_main_thread(move || {
        if QUITTING.load(Ordering::Acquire)
            || expected.is_some_and(|v| v != REVISION.load(Ordering::Acquire))
        {
            return;
        }
        let Some(win) = handle.get_webview_window(MAIN) else {
            return;
        };
        if let Action::Pin(value) = action {
            PINNED.store(value, Ordering::Release);
        }
        let pinned = PINNED.load(Ordering::Acquire);
        let was_visible = win.is_visible().unwrap_or(false);
        let mode = describe(action, pinned, was_visible);
        let rev = if matches!(action, Action::Sync) {
            REVISION.load(Ordering::Acquire)
        } else {
            REVISION.fetch_add(1, Ordering::AcqRel) + 1
        };

        if mode == "hidden" {
            crate::AMBIENT_OPEN.store(false, Ordering::Release);
            if was_visible {
                let _ = win.hide();
            }
        } else if !matches!(action, Action::Sync | Action::Pin(false)) {
            if matches!(action, Action::Summon | Action::Toggle | Action::ToggleText) {
                let _ = win.unminimize();
            }
            if !was_visible {
                let _ = win.show();
                crate::orb_window::ensure_top_dock(&win);
            }
            if matches!(action, Action::Summon | Action::Toggle | Action::ToggleText) {
                let _ = win.set_focus();
            }
        }
        if matches!(action, Action::ToggleText) {
            let _ = win.eval("window.dispatchEvent(new Event('nexa-toggle-text-mode'));");
        }
        let visible = win.is_visible().unwrap_or(false);
        let _ = win.eval(format!(
            "window.dispatchEvent(new CustomEvent('nexa-window-visibility',{{detail:{visible}}}));\
             window.dispatchEvent(new CustomEvent('nexa-tray-state',{{detail:{{mode:'{mode}',visible:{visible},pinned:{pinned},rev:{rev}}}}}));"
        ));
    });
}

/// Registers Ctrl+Space (toggle orb visibility), Ctrl+D (toggle Text Pill mode),
/// and the listen-only double-Esc emergency stop hook on a dedicated message thread.
pub fn register(app: AppHandle<Wry>) -> bool {
    let _ = HOOK_APP.set(app.clone());
    let (sender, receiver) = std::sync::mpsc::sync_channel(1);
    let result = std::thread::Builder::new()
        .name("nexa-hotkeys".into())
        .spawn(move || {
            const TOGGLE: i32 = 0x4e58;
            const TEXT_MODE: i32 = 0x4e5a;
            let mut msg = MSG::default();
            let thread_queue = std::ptr::null_mut();
            unsafe {
                PeekMessageW(&mut msg, thread_queue, 0, 0, PM_NOREMOVE);
                let toggle = RegisterHotKey(
                    thread_queue,
                    TOGGLE,
                    MOD_CONTROL | MOD_NOREPEAT,
                    VK_SPACE as u32,
                ) != 0;
                let text_mode = RegisterHotKey(
                    thread_queue,
                    TEXT_MODE,
                    MOD_CONTROL | MOD_NOREPEAT,
                    VK_D,
                ) != 0;
                let esc_hook: HHOOK =
                    SetWindowsHookExW(WH_KEYBOARD_LL, Some(esc_hook_proc), std::ptr::null_mut(), 0);
                if !toggle && !text_mode && esc_hook.is_null() {
                    let _ = sender.send(false);
                    return;
                }
                HOTKEY_THREAD.store(GetCurrentThreadId(), Ordering::Release);
                let _ = sender.send(toggle && text_mode);
                while GetMessageW(&mut msg, thread_queue, 0, 0) > 0 {
                    if msg.message == WM_HOTKEY {
                        if msg.wParam == TOGGLE as usize {
                            dispatch(&app, Action::Toggle, None);
                        }
                        if msg.wParam == TEXT_MODE as usize {
                            dispatch(&app, Action::ToggleText, None);
                        }
                    }
                }
                if !esc_hook.is_null() {
                    UnhookWindowsHookEx(esc_hook);
                }
                if toggle {
                    UnregisterHotKey(thread_queue, TOGGLE);
                }
                if text_mode {
                    UnregisterHotKey(thread_queue, TEXT_MODE);
                }
                HOTKEY_THREAD.store(0, Ordering::Release);
            }
        });
    result.is_ok() && receiver.recv().unwrap_or(false)
}

pub fn release() {
    let id = HOTKEY_THREAD.swap(0, Ordering::AcqRel);
    if id != 0 {
        unsafe {
            PostThreadMessageW(id, WM_QUIT, 0, 0);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn double_escape_stops_strictly_before_six_hundred_ms() {
        assert!(!is_double_escape(500, 0));
        assert!(is_double_escape(1500, 1000));
        assert!(is_double_escape(1599, 1000));
        assert!(!is_double_escape(1600, 1000));
        assert!(!is_double_escape(1999, 1000));
        assert!(!is_double_escape(2000, 1000));
        assert!(!is_double_escape(2500, 1000));
        assert!(!is_double_escape(900, 1000));
    }

    #[test]
    fn only_distinct_owner_presses_can_trigger_stop() {
        let mut p = EscapePair::default();
        assert!(!p.accepts(true, 0, 0, 1000));
        assert!(!p.accepts(false, LLKHF_INJECTED, 0, 1001));
        assert!(!p.accepts(true, 0, 0, 1002));
        assert!(!p.accepts(false, 0, 0, 1003));
        assert!(!p.accepts(true, 0, NEXA_INJECTED_TAG, 1004));
        assert!(!p.accepts(true, LLKHF_INJECTED, 0, 1005));
        assert!(p.accepts(true, 0, 0, 1599));
        assert!(!p.accepts(true, 0, 0, 1600));
        assert!(!p.accepts(false, 0, 0, 1610));
        assert!(!p.accepts(true, 0, 0, 1620));
        assert!(!p.accepts(false, 0, 0, 1630));
        assert!(!p.accepts(true, 0, 0, 2220));
    }

    #[test]
    fn tray_first_and_pin_never_turn_close_into_exit() {
        assert_eq!(describe(Action::Sync, false, false), "hidden");
        assert_eq!(describe(Action::Dismiss, false, true), "hidden");
        assert_eq!(describe(Action::Dismiss, true, true), "rest");
        assert_eq!(describe(Action::Pin(true), true, false), "pin");
        for pinned in [false, true] {
            assert_eq!(describe(Action::Summon, pinned, false), "orb");
            assert_eq!(describe(Action::Toggle, pinned, true), "hidden");
            assert_eq!(describe(Action::Toggle, pinned, false), "orb");
            assert_eq!(describe(Action::ToggleText, pinned, false), "text");
            assert_eq!(describe(Action::Attention, pinned, false), "attention");
        }
    }
}
