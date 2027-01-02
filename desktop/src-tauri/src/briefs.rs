//! Brief text lives in memory only. The calendar stores a few opaque IDs to
//! avoid repeating a banner after a reconnect, relaunch or missed check-in.
use crate::{
    book,
    runtime::{Engine, Model},
};
use serde_json::{json, Value};
use tauri::{AppHandle, Manager, WebviewUrl, WebviewWindow, WebviewWindowBuilder};

pub fn receive(m: &mut Model, data: &Value, now: i64) -> book::Result<()> {
    let briefs: Vec<Value> = data
        .as_array()
        .into_iter()
        .flatten()
        .take(40)
        .filter(|item| {
            item["id"]
                .as_str()
                .is_some_and(|v| !v.is_empty() && v.len() <= 80)
                && item["text"]
                    .as_str()
                    .is_some_and(|s| !s.trim().is_empty() && s.len() <= 4800)
                && item["at"]
                    .as_i64()
                    .is_some_and(|t| t > now - book::DAY && t <= now + 300_000)
        })
        .cloned()
        .collect();
    if m.briefs == briefs {
        return Ok(());
    }
    let ids = |key: &str| m.data[key].as_array().map(Vec::as_slice).unwrap_or(&[]);
    let mut known = ids("brief_notified").to_vec();
    let mut banner = None;
    for item in briefs.iter().rev() {
        if known.contains(&item["id"]) {
            continue;
        }
        if item["at"].as_i64().unwrap() >= now - 600_000
            && m.data["brief_banner"] != false
            && !ids("brief_read").contains(&item["id"])
        {
            banner = Some(item["id"].clone());
        }
        known.push(item["id"].clone());
    }
    if !known.is_empty() {
        known.drain(..known.len().saturating_sub(80));
        m.change(|b| {
            b["brief_notified"] = json!(known);
            Ok(())
        })?;
    }
    m.briefs = briefs;
    m.banner = banner;
    Ok(())
}

pub fn announce(app: &AppHandle) {
    let engine = app.state::<Engine>();
    let Some(id) = engine.lock().banner.take() else {
        return;
    };
    let handle = app.clone();
    let _ = app.run_on_main_thread(move || {
        if let Some(old) = handle.get_webview_window("brief-notice") {
            let _ = old.destroy();
        }
        let Some(monitor) = handle.primary_monitor().ok().flatten() else {
            return;
        };
        let area = monitor.work_area();
        let scale = monitor.scale_factor();
        let x = (area.position.x as f64 + area.size.width as f64) / scale - 364.;
        let y = area.position.y as f64 / scale + 16.;
        let state = handle.state::<Engine>();
        {
            let mut m = state.lock();
            if !m.briefs.iter().any(|b| b["id"] == id) || m.data["brief_banner"] == false {
                return;
            }
            m.presented = Some(id);
        }
        // A transient, non-activating view. The inbox is still available if
        // the host cannot present a popup (e.g. while switching monitors).
        let _ = WebviewWindowBuilder::new(
            &handle,
            "brief-notice",
            WebviewUrl::App("brief.html".into()),
        )
        .title("息间 · 手机摘要")
        .inner_size(348., 118.)
        .position(x, y)
        .decorations(false)
        .resizable(false)
        .skip_taskbar(true)
        .always_on_top(true)
        .focused(false)
        .disable_drag_drop_handler()
        .on_navigation(crate::internal_url)
        .on_new_window(|_, _| tauri::webview::NewWindowResponse::Deny)
        .build();
    });
}

#[tauri::command]
pub fn brief_banner(window: WebviewWindow) -> Value {
    let e = window.state::<Engine>();
    let m = e.lock();
    let item = m
        .briefs
        .iter()
        .find(|b| Some(&b["id"]) == m.presented.as_ref());
    json!({"brief":item,"theme":m.data["theme"]})
}

#[tauri::command]
pub fn dismiss_brief(window: WebviewWindow, open: bool) -> tauri::Result<()> {
    if window.label() != "brief-notice" {
        return Ok(());
    }
    let app = window.app_handle().clone();
    window.destroy()?;
    if open {
        crate::display(&app);
        let state = app.state::<Engine>();
        let mut m = state.lock();
        if !m.send("briefs") {
            m.view["action"] = json!("briefs")
        }
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn fresh_only_once_and_no_text_on_disk() {
        let tmp = tempfile::tempdir().unwrap();
        let mut m = Model::new(tmp.path().to_owned(), book::fresh(), None, "");
        let t = book::now();
        let past = json!({"id":"a","at":t-990000,"text":"old brief"});
        let new = json!({"id":"b","at":t,"text":"synthetic meeting"});
        receive(&mut m, &json!([past]), t).unwrap();
        assert!(m.banner.is_none());
        let pool = json!([new,past,{"id":"x","at":t-book::DAY,"text":"expired"}]);
        receive(&mut m, &pool, t).unwrap();
        assert_eq!(m.banner.take(), Some(json!("b")));
        assert_eq!(m.briefs.len(), 2);
        assert!(!std::fs::read_to_string(tmp.path().join("schedule.json"))
            .unwrap()
            .contains("synthetic"));
        m.briefs.clear();
        receive(&mut m, &pool, t).unwrap();
        assert!(m.banner.is_none());
        m.data["brief_banner"] = json!(false);
        receive(&mut m, &json!([{"id":"c","at":t,"text":"silent"}]), t).unwrap();
        assert!(m.banner.is_none());
        assert_eq!(m.briefs.len(), 1);
    }
}
