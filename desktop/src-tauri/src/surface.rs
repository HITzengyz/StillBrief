//! Platform chrome and widgets have no separate copy of the session or sync credentials.
#[cfg(any(test, target_os = "macos"))]
use crate::book;
use serde_json::Value;
use tauri::{AppHandle, Manager, WebviewWindow};

#[cfg(any(test, windows))]
fn progress(data: &Value, now: i64) -> Option<(u64, bool)> {
    let timer = &data["timer"];
    let span = timer["minutes"].as_i64()? * 60_000;
    let done = (span - crate::relay::left(timer, now)).max(0);
    Some(((100 * done / span) as u64, timer["since"].is_null()))
}

#[cfg(any(test, target_os = "macos"))]
fn card(data: &Value, now: i64) -> Value {
    use serde_json::json;
    let day = (now + book::OFFSET).div_euclid(book::DAY);
    let key = book::date(day);
    let start = day * book::DAY - book::OFFSET;
    let timer = &data["timer"];
    let mut plans = Vec::new();
    if let Some(slots) = data["days"][&key]["slots"].as_array() {
        for slot in slots {
            if let (Some(from), Some(until)) = (slot["from"].as_i64(), slot["until"].as_i64()) {
                if (0..1440).contains(&from) && (from + 1..=1440).contains(&until) {
                    let title = slot["title"]
                        .as_str()
                        .filter(|t| !t.is_empty())
                        .or_else(|| slot["name"].as_str())
                        .unwrap_or("计划");
                    plans.push(json!({"from":from,"until":until,"title":title}));
                }
            }
        }
    }
    plans.sort_by_key(|s| s["from"].as_i64());
    json!({
        "start":start,"plans":plans,"period":timer["minutes"].as_u64().or_else(||data["period"].as_u64()).unwrap_or(35),
        "since":timer["since"],"spent":timer["spent"].as_i64().unwrap_or(0),
        "leftAtStart":timer["clock"]["left"],"expires":crate::relay::deadline(timer),
        "title":timer["title"],"theme":data["theme"].as_str().unwrap_or("auto"),
        "size":data["desktop_widget"].as_str().unwrap_or("off")
    })
}

#[cfg(target_os = "macos")]
pub use mac::tray_time;

#[cfg(target_os = "macos")]
mod mac {
    use super::*;
    use crate::runtime::Engine;
    use std::{
        ffi::{c_char, c_void, CStr, CString},
        sync::OnceLock,
    };
    static HOST: OnceLock<AppHandle> = OnceLock::new();
    extern "C" {
        fn sb_tray_time(item: *const c_void, time: *const c_char);
        fn sb_install(window: *mut c_void, event: extern "C" fn(*const c_char));
        fn sb_chrome(
            window: *mut c_void,
            label: *const c_char,
            week: bool,
            mini: bool,
            locked: bool,
        );
        fn sb_card(data: *const u8, length: usize);
    }

    pub fn tray_time(tray: &tauri::tray::TrayIcon, time: String) {
        let _ = tray.with_inner_tray_icon(move |inner| {
            if let Some(item) = inner.ns_status_item() {
                let title = CString::new(time).expect("formatted timer");
                // Tauri runs this closure on the main thread and retains the item for the call.
                unsafe { sb_tray_time(std::ptr::from_ref(&*item).cast(), title.as_ptr()) };
            }
        });
    }

    extern "C" fn event(action: *const c_char) {
        let Some(app) = HOST.get() else { return };
        // Swift holds the C string for this synchronous callback. Dispatch after AppKit's
        // action returns, especially for actions that may re-create the calendar window.
        let Ok(action) = unsafe { CStr::from_ptr(action) }.to_str() else {
            return;
        };
        let action = action.to_owned();
        let _ = app.run_on_main_thread(move || {
            let e = app.state::<Engine>();
            match action.as_str() {
                "show" => crate::display(app),
                "start" | "resume" | "pause" | "stop" => {
                    let valid = match action.as_str() {
                        "start" => e.lock().data["timer"].is_null(),
                        "resume" => {
                            let m = e.lock();
                            !m.data["timer"].is_null() && m.data["timer"]["since"].is_null()
                        }
                        "pause" => e.lock().data["timer"]["since"].is_i64(),
                        _ => true,
                    };
                    if valid {
                        crate::menu_action(
                            app,
                            if action == "start" || action == "resume" {
                                "pause"
                            } else {
                                &action
                            },
                        )
                    }
                }
                "prev" | "today" | "next" | "day" | "week" | "side" | "add" | "settings" => {
                    e.lock().send(&action);
                }
                _ => (),
            }
        });
    }

    pub(super) fn install(w: &WebviewWindow) -> tauri::Result<()> {
        HOST.get_or_init(|| w.app_handle().clone());
        // A second instance or a background reopen can originate on a worker thread.
        // Acquire and use the unretained NSWindow pointer only inside the AppKit queue.
        let window = w.clone();
        w.run_on_main_thread(move || {
            if let Ok(ptr) = window.ns_window() {
                unsafe { sb_install(ptr, event) }
            }
        })
    }
    pub(super) fn chrome(
        w: &WebviewWindow,
        label: String,
        week: bool,
        mini: bool,
        locked: bool,
    ) -> tauri::Result<()> {
        let label = CString::new(label.replace('\0', "")).unwrap();
        let window = w.clone();
        w.run_on_main_thread(move || {
            if let Ok(ptr) = window.ns_window() {
                unsafe { sb_chrome(ptr, label.as_ptr(), week, mini, locked) }
            }
        })
    }
    pub(super) fn publish(app: &AppHandle, data: Vec<u8>) {
        let _ = app.run_on_main_thread(move || unsafe { sb_card(data.as_ptr(), data.len()) });
    }
}

#[tauri::command]
pub fn chrome(
    window: WebviewWindow,
    label: String,
    week: bool,
    mini: bool,
    locked: bool,
    theme: String,
) -> tauri::Result<()> {
    #[cfg(target_os = "macos")]
    {
        let _ = theme;
        mac::chrome(&window, label, week, mini, locked)
    }
    #[cfg(windows)]
    {
        use tauri::window::{Effect, EffectsBuilder};
        let _ = (label, week, mini, locked);
        let (mode, effect) = match theme.as_str() {
            "dark" => (Some(tauri::Theme::Dark), Effect::MicaDark),
            "light" => (Some(tauri::Theme::Light), Effect::MicaLight),
            _ => (None, Effect::Mica),
        };
        window.set_theme(mode)?;
        window.set_effects(EffectsBuilder::new().effect(effect).build())
    }
}

pub fn install(w: &WebviewWindow) -> tauri::Result<()> {
    #[cfg(target_os = "macos")]
    mac::install(w)?;
    w.app_handle()
        .state::<crate::runtime::Engine>()
        .tray
        .notify_one();
    Ok(())
}

#[derive(Default)]
pub struct Surface {
    #[cfg(target_os = "macos")]
    last: Vec<u8>,
    #[cfg(windows)]
    last: Option<(u64, bool)>,
}
impl Surface {
    pub fn publish(&mut self, app: &AppHandle, now: i64, forced: bool) {
        let state = app.state::<crate::runtime::Engine>();
        #[cfg(target_os = "macos")]
        {
            let next = serde_json::to_vec(&card(&state.lock().data, now)).unwrap();
            if forced || next != self.last {
                self.last.clone_from(&next);
                mac::publish(app, next);
            }
        }
        #[cfg(windows)]
        {
            use tauri::window::{ProgressBarState, ProgressBarStatus};
            let next = progress(&state.lock().data, now);
            if forced || self.last != next {
                if let Some(window) = app.get_webview_window("main") {
                    let status = match next {
                        None => ProgressBarStatus::None,
                        Some((_, true)) => ProgressBarStatus::Paused,
                        _ => ProgressBarStatus::Normal,
                    };
                    if window
                        .set_progress_bar(ProgressBarState {
                            status: Some(status),
                            progress: next.map(|v| v.0),
                        })
                        .is_ok()
                    {
                        self.last = next;
                    }
                }
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;
    #[test]
    fn progress_tracks_pause_rollover_and_finish() {
        let t = 1_770_000_000_000;
        let mut b = book::fresh();
        assert_eq!(progress(&b, t), None);
        book::timer(&mut b, "start", None, t, false).unwrap();
        assert_eq!(progress(&b, t + 1_050_000), Some((50, false)));
        assert_eq!(progress(&b, t + 2_100_000), Some((0, false)));
        book::timer(&mut b, "pause", None, t + 3_150_000, false).unwrap();
        assert_eq!(progress(&b, t + 9_000_000), Some((50, true)));
        book::timer(&mut b, "stop", None, t + 9_000_000, false).unwrap();
        assert_eq!(progress(&b, t + 9_000_000), None);
    }
    #[test]
    fn widget_shares_only_today_and_display_fields() {
        let t = 20000 * book::DAY - book::OFFSET;
        let mut b = book::fresh();
        b["server"] = json!("hidden");
        b["days"][book::date(20000)] = json!({"rev":"hidden","slots":[{"from":600,"until":660,"title":"","name":"读书","id":"hidden"}]});
        let v = card(&b, t);
        assert_eq!(v["plans"][0]["title"], "读书");
        assert_eq!(v["start"], t);
        assert!(!v.to_string().contains("hidden"));
        assert_eq!(card(&b, t + book::DAY)["plans"], json!([]));
        assert!(
            serde_json::from_value::<book::Edit>(json!({"desktop_widget":"invalid"}))
                .unwrap()
                .apply(&mut b, false)
                .is_err()
        )
    }
}
