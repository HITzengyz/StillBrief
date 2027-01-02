use crate::{
    book::{self, now, Result},
    network::{Invitation, Profile, Server, Ticket},
    runtime::Engine,
    storage,
};
use serde_json::Value;
use std::io::Read;
use tauri::{AppHandle, Manager, State};
use tauri_plugin_clipboard_manager::ClipboardExt;
use tauri_plugin_dialog::{DialogExt, MessageDialogButtons};

enum Source {
    File(Profile),
    Link(Ticket),
}
async fn connect(app: AppHandle, e: &Engine, source: String) -> Result<()> {
    let input = match source.as_str() {
        "paste-link" => Source::Link(Ticket::parse(
            &app.clipboard().read_text().map_err(|_| "无法读取剪贴板")?,
        )?),
        "open-link" => Source::Link(Ticket::parse(
            &e.lock().deep_link.take().ok_or("请重新打开配对链接")?,
        )?),
        "pair" => {
            let Some(path) = app
                .dialog()
                .file()
                .set_title("选择 StillBrief-pair.json")
                .add_filter("JSON", &["json"])
                .blocking_pick_file()
            else {
                return Ok(());
            };
            let mut bytes = Vec::new();
            std::fs::File::open(path.into_path().map_err(|_| "文件路径无效")?)
                .and_then(|file| file.take(32769).read_to_end(&mut bytes))
                .map_err(|_| "配对文件无法读取")?;
            Source::File(Profile::parse(&bytes)?)
        }
        _ => return Err("无效的配对方式"),
    };
    let target = match &input {
        Source::File(p) => &p.url,
        Source::Link(t) => &t.url,
    };
    if !app
        .dialog()
        .message(format!(
            "连接到 {target}？\n所有日期的计划都会双向同步。开启专注接力后，手机和电脑都能控制同一轮计时。你可以在手机上选择是否发送摘要。"
        ))
        .title("息间")
        .buttons(MessageDialogButtons::OkCancelCustom(
            "开始同步".into(),
            "取消".into(),
        ))
        .blocking_show()
    {
        return Ok(());
    }
    let profile = match input {
        Source::File(p) => p,
        Source::Link(t) => t.claim().await?,
    };
    let s = Server::new(profile)?;
    let check = s.request("plans", None, None).await?;
    if check.status != 200 || !check.data["days"].is_object() {
        return Err("请核对服务器");
    }
    let mut m = e.lock();
    storage::store_profile(&m.dir, &s.profile)?;
    if let Err(err) = m.change(|b| {
        book::change_server(b, Some(&s.profile.url));
        Ok(())
    }) {
        storage::unpair(&m.dir)?;
        return Err(err);
    }
    m.server = Some(s);
    m.cloud = "正在同步";
    m.link = "";
    m.tag = None;
    Ok(())
}

#[tauri::command]
pub async fn pair(app: AppHandle, state: State<'_, Engine>, source: String) -> Result<()> {
    {
        let mut m = state.lock();
        if m.server.is_some() || m.pairing {
            return Err("已连接服务器或正在配对");
        }
        m.pairing = true;
    }
    let r = connect(app, &state, source).await;
    state.lock().pairing = false;
    state.wake();
    r
}
#[tauri::command]
pub async fn unpair(app: AppHandle, state: State<'_, Engine>) -> Result<()> {
    {
        let mut m = state.lock();
        if m.pairing || m.server.is_none() {
            return Err("请先完成配对");
        }
        if !m.data["timer"].is_null() && m.data["link"] == true {
            return Err("先结束专注，或关闭联动后再断开");
        }
        let mut next = m.data.clone();
        book::change_server(&mut next, None);
        storage::save(&m.dir, &next)?;
        if let Err(err) = storage::unpair(&m.dir) {
            storage::save(&m.dir, &m.data)?;
            return Err(err);
        }
        m.data = next;
        m.server = None;
        m.briefs.clear();
        m.banner = None;
        m.presented = None;
        m.relay_tag = None;
        m.tag = None;
        m.cloud = "";
        m.link = "";
        m.deep_link = None;
    }
    if let Some(window) = app.get_webview_window("brief-notice") {
        let _ = window.destroy();
    }
    hide(&state, true);
    state.wake();
    Ok(())
}
pub fn hide(e: &Engine, force: bool) {
    let mut m = e.lock();
    m.generation += 1;
    if !force && m.invite.as_ref().is_some_and(|i| i.copied) {
        return;
    }
    if let Some(i) = m.invite.take() {
        tauri::async_runtime::spawn(async move {
            let _ = i.action("cancel").await;
        });
    }
}
#[tauri::command]
pub fn hide_code(state: State<Engine>) {
    hide(&state, false)
}
#[tauri::command]
pub async fn show_code(state: State<'_, Engine>) -> Result<Value> {
    let (s, generation) = {
        let mut m = state.lock();
        m.generation += 1;
        (m.server.clone().ok_or("尚未配对")?, m.generation)
    };
    let _issue = state.issuing.lock().await;
    if state.lock().generation != generation {
        return Err("已关闭邀请");
    }
    let (invite, image) = Invitation::issue(s).await?;
    {
        let mut m = state.lock();
        if m.generation == generation {
            m.invite = Some(invite);
            return Ok(image);
        }
    }
    invite.action("cancel").await?;
    Err("已关闭邀请")
}
#[tauri::command]
pub fn copy_link(app: AppHandle, state: State<Engine>) -> Result<bool> {
    let mut m = state.lock();
    let Some(i) = m.invite.as_mut() else {
        return Ok(false);
    };
    if i.expires <= now() {
        return Ok(false);
    }
    app.clipboard()
        .write_text(&i.link)
        .map_err(|_| "复制失败")?;
    i.copied = true;
    Ok(true)
}
#[tauri::command]
pub async fn code_status(state: State<'_, Engine>) -> Result<String> {
    let i = state.lock().invite.clone().ok_or("邀请已失效")?;
    i.action("status").await
}
