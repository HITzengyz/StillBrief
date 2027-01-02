#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]
mod book;
mod briefs;
mod network;
mod pairing;
mod relay;
mod runtime;
mod storage;
mod surface;
#[cfg(test)]
mod tests;

use crate::{
    book::{now, Result},
    network::Server,
    runtime::{Engine, Model},
};
use serde_json::Value;
use std::{sync::atomic::Ordering, time::Duration};
use tauri::{
    ipc::Channel,
    menu::{MenuBuilder, MenuItem},
    tray::TrayIconBuilder,
    AppHandle, LogicalSize, Manager, RunEvent, State, WebviewUrl, WebviewWindow,
    WebviewWindowBuilder, WindowEvent,
};
use tauri_plugin_deep_link::DeepLinkExt;
use tauri_plugin_dialog::DialogExt;

#[tauri::command]
fn load(state: State<Engine>) -> Value {
    state.lock().snapshot()
}
#[tauri::command]
fn connect(state: State<Engine>, channel: Channel<String>) -> Value {
    let mut m = state.lock();
    m.channel = Some(channel);
    let snapshot = m.snapshot();
    m.view = Value::Null;
    snapshot
}
#[tauri::command]
fn edit(app: AppHandle, state: State<Engine>, patch: book::Edit) -> Result<()> {
    let mut m = state.lock();
    let paired = m.server.is_some();
    m.change(|b| patch.apply(b, paired))?;
    if m.data["link"] != true {
        m.link = ""
    }
    if m.data["receive_briefs"] == false {
        m.briefs.clear();
    }
    let hide = m.data["receive_briefs"] == false || m.data["brief_banner"] == false;
    if hide {
        m.banner = None;
        m.presented = None
    }
    drop(m);
    if hide {
        if let Some(old) = app.get_webview_window("brief-notice") {
            let _ = old.destroy();
        }
    }
    state.wake();
    Ok(())
}
#[tauri::command]
fn resolve(state: State<Engine>, key: String, rev: String, remote: bool) -> Result<()> {
    state
        .lock()
        .change(|b| book::resolve(b, &key, &rev, remote))?;
    state.plans.notify_one();
    state.tray.notify_one();
    Ok(())
}
#[tauri::command]
fn timer(state: State<Engine>, action: String, item: Option<Value>) -> Result<()> {
    if !matches!(action.as_str(), "start" | "pause" | "stop") {
        return Err("无效的专注操作");
    }
    state.mutate_timer(&action, item)
}
#[tauri::command]
fn quit_main(app: AppHandle) {
    quit(&app)
}
#[tauri::command]
fn close_main(window: WebviewWindow) -> tauri::Result<()> {
    window.close()
}
#[tauri::command]
fn sync_now(state: State<Engine>) {
    state.wake()
}

#[tauri::command]
fn compact(window: WebviewWindow, state: State<Engine>, on: bool) -> tauri::Result<bool> {
    if on {
        if window.is_fullscreen()? {
            return Ok(false);
        }
        let maximized = window.is_maximized()?;
        if maximized {
            window.unmaximize()?
        }
        let geometry = (window.inner_size()?, window.outer_position()?, maximized);
        state.lock().compact = Some(geometry);
        window.set_min_size(Some(LogicalSize::new(465., 78.)))?;
        window.set_size(LogicalSize::new(515., 82.))?;
        window.set_always_on_top(true)?;
        window.set_resizable(false)?;
    } else {
        let previous = state.lock().compact.take();
        if let Some((size, pos, max)) = previous {
            window.set_resizable(true)?;
            window.set_always_on_top(false)?;
            window.set_min_size(Some(LogicalSize::new(760., 520.)))?;
            window.set_size(size)?;
            window.set_position(pos)?;
            if max {
                window.maximize()?
            }
        }
    }
    Ok(on)
}
#[tauri::command]
fn release_window(window: WebviewWindow, state: State<Engine>, view: Value) -> tauri::Result<()> {
    if window.is_visible()? {
        return Ok(());
    }
    {
        let mut m = state.lock();
        m.view = view;
        m.channel = None;
        m.compact = None;
    }
    window.destroy()
}

fn internal_url(url: &tauri::Url) -> bool {
    matches!(
        (url.scheme(), url.host_str()),
        ("tauri", Some("localhost")) | ("http" | "https", Some("tauri.localhost"))
    )
}

fn show(app: &AppHandle) -> tauri::Result<()> {
    if let Some(w) = app.get_webview_window("main") {
        w.unminimize()?;
        w.show()?;
        w.set_focus()?;
        app.state::<Engine>().lock().send("wake");
        return Ok(());
    }
    let builder = WebviewWindowBuilder::new(app, "main", WebviewUrl::default())
        .title("息间 · StillBrief")
        .inner_size(1192., 820.)
        .min_inner_size(760., 520.)
        .disable_drag_drop_handler()
        .on_navigation(internal_url)
        .on_new_window(|_, _| tauri::webview::NewWindowResponse::Deny);
    #[cfg(windows)]
    let builder = builder.transparent(true).effects(
        tauri::window::EffectsBuilder::new()
            .effect(tauri::window::Effect::Mica)
            .build(),
    );
    let w = builder.build()?;
    surface::install(&w)?;
    let handle = app.clone();
    w.on_window_event(move |event| {
        let e = handle.state::<Engine>();
        match event {
            WindowEvent::CloseRequested { api, .. } => {
                api.prevent_close();
                if let Some(w) = handle.get_webview_window("main") {
                    if w.hide().is_err() {
                        return;
                    }
                    pairing::hide(&e, false);
                    if !e.lock().send("release") {
                        let _ = w.destroy();
                    }
                }
            }
            WindowEvent::Focused(true) => e.wake(),
            _ => (),
        }
    });
    Ok(())
}

fn display(app: &AppHandle) {
    if show(app).is_err() {
        app.dialog()
            .message("无法打开日程窗口，请重启息间")
            .show(|_| {});
    }
}
fn open_link(app: &AppHandle, text: String) {
    if !text.starts_with("stillbrief:") {
        return;
    }
    app.state::<Engine>().lock().deep_link = Some(text);
    display(app);
    app.state::<Engine>().lock().send("open-link");
}
fn quit(app: &AppHandle) {
    let e = app.state::<Engine>();
    if e.quitting.swap(true, Ordering::SeqCst) {
        return;
    }
    // Exiting a client is not a Stop command for the other device.
    let relay = {
        let m = e.lock();
        m.server.is_some() && m.data["link"] == true && m.data["timer"]["base"].is_string()
    };
    if let Err(err) = if relay {
        Ok(())
    } else {
        e.mutate_timer("stop", None)
    } {
        e.quitting.store(false, Ordering::SeqCst);
        app.dialog().message(err).show(|_| {});
        return;
    }
    let invite = e.lock().invite.take().filter(|i| !i.copied);
    let app = app.clone();
    tauri::async_runtime::spawn(async move {
        let e = app.state::<Engine>();
        let _ = tokio::time::timeout(Duration::from_millis(2400), async {
            tokio::join!(e.sync_focus(), async {
                if let Some(i) = invite {
                    let _ = i.action("cancel").await;
                }
            });
        })
        .await;
        app.exit(0);
    });
}

fn menu_action(app: &AppHandle, id: &str) {
    let e = app.state::<Engine>();
    match id {
        "show" => display(app),
        "pause" | "stop" => {
            if let Err(err) = e.mutate_timer(id, None) {
                app.dialog().message(err).show(|_| {});
            }
        }
        "quit-app" => quit(app),
        "close" => {
            if let Some(w) = app.get_webview_window("main") {
                let _ = w.close();
            }
        }
        "settings" | "add" | "today" => {
            display(app);
            let mut m = e.lock();
            if !m.send(id) {
                m.view["action"] = Value::String(id.to_owned());
            }
        }
        _ => (),
    }
}
fn menus(app: &AppHandle) -> tauri::Result<()> {
    #[cfg(target_os = "macos")]
    {
        use tauri::menu::SubmenuBuilder;
        let shortcut =
            |id: &str, label: &str, acc: &str| MenuItem::with_id(app, id, label, true, Some(acc));
        let file = SubmenuBuilder::new(app, "StillBrief")
            .about(None)
            .separator()
            .hide()
            .hide_others()
            .separator()
            .item(&shortcut("quit-app", "退出息间", "CmdOrCtrl+Q")?)
            .build()?;
        let edit = SubmenuBuilder::new(app, "编辑")
            .undo()
            .redo()
            .separator()
            .cut()
            .copy()
            .paste()
            .select_all()
            .build()?;
        let schedule = SubmenuBuilder::new(app, "日程")
            .item(&shortcut("add", "新建计划", "CmdOrCtrl+N")?)
            .item(&shortcut("today", "今天", "CmdOrCtrl+T")?)
            .item(&shortcut("settings", "设置", "CmdOrCtrl+,")?)
            .item(&shortcut("close", "关闭窗口", "CmdOrCtrl+W")?)
            .build()?;
        let window = SubmenuBuilder::new(app, "窗口")
            .minimize()
            .text("show", "显示息间")
            .build()?;
        app.set_menu(
            MenuBuilder::new(app)
                .items(&[&file, &edit, &schedule, &window])
                .build()?,
        )?;
    }
    let pause = MenuItem::with_id(app, "pause", "开始专注", true, None::<&str>)?;
    let stop = MenuItem::with_id(app, "stop", "结束专注", false, None::<&str>)?;
    let menu = MenuBuilder::new(app)
        .text("show", "显示息间")
        .items(&[&pause, &stop])
        .separator()
        .text("quit-app", "退出息间")
        .build()?;
    let tray = TrayIconBuilder::new()
        .icon(tauri::image::Image::from_bytes(include_bytes!(
            "../icons/icon.png"
        ))?)
        .menu(&menu)
        .on_tray_icon_event(|tray, event| {
            if let tauri::tray::TrayIconEvent::DoubleClick { .. } = event {
                display(tray.app_handle());
            }
        })
        .build(app)?;
    let app = app.clone();
    tauri::async_runtime::spawn(async move {
        let e = app.state::<Engine>();
        let mut last = "";
        let mut surface = surface::Surface::default();
        let mut forced = true;
        let mut minute = -1;
        loop {
            let at = now();
            {
                let mut m = e.lock();
                if relay::deadline(&m.data["timer"]).is_some_and(|d| d <= at) {
                    let paired = m.server.is_some();
                    if m.change(|b| book::timer(b, "stop", None, at, paired))
                        .is_ok()
                    {
                        e.focus.notify_one();
                        m.send("changed");
                        forced = true;
                    }
                }
            }
            let (title, time, kind) = book::tray(&e.lock().data, at);
            if forced || minute != at / 60000 || cfg!(windows) {
                surface.publish(&app, at, forced);
                minute = at / 60000;
            }
            if last != kind {
                let _ = pause.set_text(match kind {
                    "idle" => "开始专注",
                    "paused" => "继续",
                    _ => "暂停",
                });
                let _ = stop.set_enabled(kind != "idle");
                last = kind;
            }
            let _ = tray.set_tooltip(Some(format!("息间 {title} {time}")));
            #[cfg(target_os = "macos")]
            let _ = tray.set_title(Some(time));
            let delay = if kind == "running"
                || kind == "paused" && relay::deadline(&e.lock().data["timer"]).is_some()
            {
                1000
            } else {
                60000 - at % 60000
            };
            forced = tokio::select! {
                _=tokio::time::sleep(Duration::from_millis(delay as u64))=>false,
                _=e.tray.notified()=>true,
            };
        }
    });
    Ok(())
}

fn initialize() -> Result<Model> {
    let dir = storage::directory()?;
    let data = storage::load(&dir)?;
    let (server, cloud) = match storage::profile(&dir).and_then(|p| p.map(Server::new).transpose())
    {
        Ok(Some(s)) if data["server"].is_null() || data["server"] == s.profile.url => {
            (Some(s), "正在同步")
        }
        Ok(Some(_)) => return Err("配对信息与原日程不一致，已停止同步"),
        Ok(None) if data["server"].is_string() && dir.join("pair.bin").exists() => {
            (None, "请先迁移旧版配对或重新配对")
        }
        Ok(None) => (None, ""),
        Err(msg) => (None, msg),
    };

    Ok(Model::new(dir, data, server, cloud))
}

fn main() {
    if std::env::args().nth(1).as_deref() == Some("--import-electron-pair") {
        if let Err(err) = storage::migrate() {
            eprintln!("{err}");
            std::process::exit(1)
        }
        return;
    }
    tauri::Builder::default()
        .plugin(tauri_plugin_single_instance::init(|app, _, _| display(app)))
        .plugin(tauri_plugin_dialog::init())
        .plugin(tauri_plugin_clipboard_manager::init())
        .plugin(tauri_plugin_deep_link::init())
        .invoke_handler(tauri::generate_handler![
            connect,
            surface::chrome,
            briefs::brief_banner,
            briefs::dismiss_brief,
            load,
            edit,
            timer,
            resolve,
            sync_now,
            close_main,
            quit_main,
            compact,
            release_window,
            pairing::pair,
            pairing::unpair,
            pairing::show_code,
            pairing::hide_code,
            pairing::copy_link,
            pairing::code_status
        ])
        .setup(|app| {
            let model = match initialize() {
                Ok(m) => m,
                Err(err) => {
                    let handle = app.handle().clone();
                    app.dialog().message(err).show(move |_| handle.exit(1));
                    return Ok(());
                }
            };
            app.manage(Engine::new(model));
            menus(app.handle())?;
            app.on_menu_event(|app, event| menu_action(app, event.id().as_ref()));
            #[cfg(windows)]
            app.deep_link().register_all()?;
            let handle = app.handle().clone();
            app.deep_link().on_open_url(move |event| {
                if let Some(u) = event.urls().first() {
                    open_link(&handle, u.to_string())
                }
            });
            if let Some(u) = app
                .deep_link()
                .get_current()?
                .and_then(|urls| urls.into_iter().next())
            {
                app.state::<Engine>().lock().deep_link = Some(u.to_string());
            }
            runtime::start(app.handle());
            show(app.handle())?;
            Ok(())
        })
        .build(tauri::generate_context!())
        .expect("无法启动息间")
        .run(|app, event| match event {
            RunEvent::ExitRequested {
                api, code: None, ..
            } => {
                api.prevent_exit();
                // Closing the last WebView must not terminate the native scheduler.
            }
            #[cfg(target_os = "macos")]
            // The desktop card may be the only visible NSPanel when the Dock icon is clicked.
            RunEvent::Reopen { .. } if app.try_state::<Engine>().is_some() => display(app),
            RunEvent::Resumed => {
                if let Some(e) = app.try_state::<Engine>() {
                    e.wake()
                }
            }
            _ => (),
        });
}
