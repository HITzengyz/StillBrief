use crate::{
    book::{self, now, Result},
    network::{Invitation, Server},
    storage,
};
use serde_json::{json, Value};
use std::{
    path::PathBuf,
    sync::{Mutex, MutexGuard},
    time::Duration,
};
use tauri::{ipc::Channel, AppHandle, Manager};
use tokio::sync::Notify;

pub struct Model {
    pub dir: PathBuf,
    pub data: Value,
    pub server: Option<Server>,
    pub cloud: &'static str,
    pub link: &'static str,
    pub tag: Option<String>,
    pub relay_tag: Option<String>,
    pub briefs: Vec<Value>,
    pub banner: Option<Value>,
    pub presented: Option<Value>,
    pub last_sent: i64,
    pub pairing: bool,
    pub invite: Option<Invitation>,
    pub generation: u64,
    pub deep_link: Option<String>,
    pub channel: Option<Channel<String>>,
    pub view: Value,
    pub compact: Option<(tauri::PhysicalSize<u32>, tauri::PhysicalPosition<i32>, bool)>,
}
impl Model {
    pub fn new(dir: PathBuf, data: Value, server: Option<Server>, cloud: &'static str) -> Self {
        Self {
            dir,
            data,
            server,
            cloud,
            link: "",
            tag: None,
            relay_tag: None,
            briefs: vec![],
            banner: None,
            presented: None,
            last_sent: 0,
            pairing: false,
            invite: None,
            generation: 0,
            deep_link: None,
            channel: None,
            view: Value::Null,
            compact: None,
        }
    }
    fn route(&self) -> Option<&'static str> {
        match (
            self.data["link"] == true,
            self.data["receive_briefs"] != false,
        ) {
            (true, true) => Some("relay/desktop"),
            (true, false) => Some("relay"),
            (false, true) => Some("briefs"),
            (false, false) => None,
        }
    }
    pub fn snapshot(&self) -> Value {
        json!({"briefs":self.briefs,"platform":std::env::consts::OS,"data":self.data,"origin":self.server.as_ref().map(|s|&s.profile.url),"cloud":self.cloud,"link":self.link,"pendingLink":self.deep_link.is_some(),"view":self.view})
    }
    // Commit only after the atomic rename. Failed writes do not advance the sync cursor.
    pub fn change(&mut self, edit: impl FnOnce(&mut Value) -> Result<()>) -> Result<()> {
        let mut next = self.data.clone();
        edit(&mut next)?;
        if next != self.data {
            storage::save(&self.dir, &next)?;
            self.data = next;
        }
        Ok(())
    }
    pub fn send(&self, key: &str) -> bool {
        self.channel
            .as_ref()
            .is_some_and(|c| c.send(key.to_owned()).is_ok())
    }
    fn current(&self, s: &Server) -> bool {
        self.server.as_ref().is_some_and(|v| v.profile == s.profile)
    }
    fn command(&self) -> Option<(Value, bool)> {
        if let Some(c) = self.data["outbox"].get(0) {
            return Some((c.clone(), true));
        }
        (self.data["link"] == true && !self.data["timer"].is_null())
            .then(|| (book::command(&self.data["timer"], false), false))
    }
}

pub struct Engine {
    pub model: Mutex<Model>,
    pub plans: Notify,
    pub focus: Notify,
    pub tray: Notify,
    pub issuing: tokio::sync::Mutex<()>,
    focus_lock: tokio::sync::Mutex<()>,
    pub quitting: std::sync::atomic::AtomicBool,
}
impl Engine {
    pub fn new(model: Model) -> Self {
        Self {
            model: Mutex::new(model),
            plans: Notify::new(),
            focus: Notify::new(),
            tray: Notify::new(),
            issuing: Default::default(),
            focus_lock: Default::default(),
            quitting: Default::default(),
        }
    }
    pub fn lock(&self) -> MutexGuard<'_, Model> {
        self.model.lock().unwrap()
    }
    pub fn wake(&self) {
        self.plans.notify_one();
        self.focus.notify_one();
        self.tray.notify_one()
    }
    pub fn mutate_timer(&self, action: &str, item: Option<Value>) -> Result<()> {
        let mut m = self.lock();
        let paired = m.server.is_some();
        m.change(|b| book::timer(b, action, item, now(), paired))?;
        if paired && m.data["link"] == true {
            m.link = "等待手机响应"
        }
        self.focus.notify_one();
        self.tray.notify_one();
        m.send("changed");
        Ok(())
    }
    async fn plans_once(&self, s: &Server) -> Result<()> {
        let tag = self.lock().tag.clone();
        let r = s.request("plans", None, tag.as_deref()).await?;
        let pending = {
            let mut m = self.lock();
            if !m.current(s) {
                return Ok(());
            }
            if r.status == 200 {
                let days = r.data["days"].as_object().ok_or("日程格式异常")?;
                m.change(|b| {
                    for (k, v) in days {
                        book::merge(b, k, v.clone())?
                    }
                    Ok(())
                })?;
                m.tag = r.tag;
            } else if r.status != 304 {
                return Err("日程格式异常");
            }
            m.data["days"].as_object().unwrap().iter()
                .filter(|(_,d)|d["dirty"]==true&&d["conflict"].is_null())
                .map(|(k,d)|json!({"date":k,"base":d["rev"].as_str().unwrap_or(""),"slots":d["slots"]})).collect::<Vec<_>>()
        };
        for day in pending {
            if !self.lock().current(s) {
                return Ok(());
            }
            let r = s.request("plans", Some(day.clone()), None).await?;
            let mut m = self.lock();
            if !m.current(s) {
                return Ok(());
            }
            let key = day["date"].as_str().unwrap();
            m.change(|b| {
                if r.status == 409 {
                    book::merge(b, key, r.data)
                } else {
                    book::saved(
                        &mut b["days"][key],
                        &day["slots"],
                        r.data["rev"].as_str().ok_or("日程格式异常")?,
                    );
                    Ok(())
                }
            })?;
        }
        Ok(())
    }
    pub async fn sync_plans(&self) {
        let s = {
            let m = self.lock();
            if m.pairing {
                return;
            }
            let Some(s) = m.server.clone() else { return };
            s
        };
        let result = self.plans_once(&s).await;
        let mut m = self.lock();
        if !m.current(&s) {
            return;
        }
        m.cloud = match result {
            Err(storage::SAVE_ERROR) => storage::SAVE_ERROR,
            Err(_) => "同步失败 · 稍后重试",
            Ok(_)
                if m.data["days"]
                    .as_object()
                    .unwrap()
                    .values()
                    .any(|d| d["dirty"] == true && d["conflict"].is_null()) =>
            {
                self.plans.notify_one();
                "待同步"
            }
            Ok(_) => "计划已同步",
        };
        self.tray.notify_one();
        m.send("changed");
    }
    async fn focus_once(&self, s: &Server) -> Result<()> {
        let mut remote = s.request("focus", None, None).await?.data;
        loop {
            let (cmd, pending, last) = {
                let m = self.lock();
                if !m.current(s) {
                    return Ok(());
                }
                let Some((cmd, pending)) = m.command() else {
                    return Ok(());
                };
                (cmd, pending, m.last_sent)
            };
            let stop = cmd["state"] == "stopped";
            let other = remote["state"] != "stopped" && remote["session"] != cmd["session"];
            if other && !stop {
                return Err("另一台电脑正在联动");
            }
            let recent = !pending
                && remote["session"] == cmd["session"]
                && remote["state"] == cmd["state"]
                && (0..45000).contains(&(now() - last));
            if !other && !recent && (!stop || remote["state"] != "stopped") {
                let mut payload = cmd.clone();
                payload.as_object_mut().unwrap().remove("clock");
                payload["base"] = remote["rev"].clone();
                let r = s.request("focus", Some(payload), None).await?;
                if r.status == 409 {
                    return Err("联动状态已变更");
                }
                remote = r.data;
                self.lock().last_sent = now();
            }
            let mut m = self.lock();
            if !m.current(s) {
                return Ok(());
            }
            m.link = if stop {
                ""
            } else {
                match remote["ack"].as_str() {
                    Some("applied") => "手机已响应",
                    Some("busy") => "手机有独立专注",
                    _ => "等待手机响应",
                }
            };
            if pending && m.data["outbox"][0] == cmd {
                m.change(|b| {
                    b["outbox"].as_array_mut().unwrap().remove(0);
                    Ok(())
                })?;
            }
            if !pending || m.data["outbox"].get(0).is_none() {
                return Ok(());
            }
        }
    }
    /// Older servers still accept desktop -> phone control. Only use this
    /// path after the relay endpoint itself returned 404.
    async fn legacy_focus(&self, s: &Server) -> Result<()> {
        if self.lock().command().is_none() {
            return Ok(());
        }
        self.focus_once(s).await
    }
    async fn exchange(&self, s: &Server, route: &str) -> Result<()> {
        let mut response = match s.request(route, None, None).await {
            Err("请更新同步服务") => {
                if route != "briefs" {
                    self.legacy_focus(s).await?;
                }
                return Err("请更新同步服务");
            }
            other => other?,
        };
        if route != "briefs" {
            let mut wrote = false;
            loop {
                let cmd = {
                    let m = self.lock();
                    if !m.current(s) || m.route() != Some(route) {
                        return Ok(());
                    }
                    m.data["outbox"].get(0).cloned()
                };
                let Some(mut cmd) = cmd else { break };
                wrote = true;
                if cmd.get("clock").is_none() {
                    // Finish any command persisted by desktop 1.4 before upgrading.
                    self.legacy_focus(s).await?;
                    break;
                }
                let sent = cmd.clone();
                if cmd["base"].is_null() {
                    cmd["base"] = json!("")
                }
                let result = s.request("focus", Some(cmd), None).await?;
                let mut m = self.lock();
                if !m.current(s) || m.route() != Some(route) {
                    return Ok(());
                }
                m.change(|b| crate::relay::sent(b, &sent, &result.data, result.status == 409))?;
                if result.status == 409 && result.data["session"] != sent["session"] {
                    m.link = "另有专注 · 当前仅在本机计时";
                }
                if m.data["outbox"].get(0).is_none() {
                    break;
                }
            }
            // The response may predate an outgoing write. Never apply the old clock.
            if wrote {
                response = s.request(route, None, None).await?;
            }
        }
        let mut m = self.lock();
        if !m.current(s) || m.route() != Some(route) {
            return Ok(());
        }
        crate::briefs::receive(&mut m, &response.data["briefs"], now())?;
        let result = m.change(|b| crate::relay::accept(b, &response.data));
        if result.is_err() && result != Err("另有专注 · 当前仅在本机计时") {
            return result;
        }
        let f = &response.data["focus"];
        m.link = if route == "briefs" || m.data["timer"].is_null() {
            ""
        } else if f["ack"] == "busy" {
            "手机有独立专注"
        } else if f["ack"] == "applied" {
            "手机已响应"
        } else if f["clock"].is_object() {
            "跨端专注中"
        } else {
            "等待手机响应"
        };
        if let Err(msg) = result {
            m.link = msg
        }
        m.relay_tag = response.tag;
        self.tray.notify_one();
        m.send("changed");
        Ok(())
    }
    pub async fn sync_focus(&self) {
        let _serial = self.focus_lock.lock().await;
        let (s, route) = {
            let mut m = self.lock();
            if m.pairing {
                return;
            }
            m.relay_tag = None;
            let Some(route) = m.route() else { return };
            let Some(s) = m.server.clone() else { return };
            (s, route)
        };
        if let Err(error) = self.exchange(&s, route).await {
            let mut m = self.lock();
            if !m.current(&s) {
                return;
            }
            m.link = match error {
                "另一台电脑正在联动"
                | "联动状态已变更"
                | "请更新同步服务"
                | storage::SAVE_ERROR
                | "另有专注 · 当前仅在本机计时"
                | "接力数据格式有误" => error,
                _ => "手机联动暂时离线",
            };
            m.send("changed");
        }
    }

    async fn watch(&self) {
        let (server, route, tag, active) = {
            let m = self.lock();
            (
                m.server.clone(),
                m.route(),
                m.relay_tag.clone(),
                m.command().is_some(),
            )
        };
        let (Some(s), Some(route)) = (server, route) else {
            return std::future::pending::<()>().await;
        };
        if let Some(tag) = tag {
            loop {
                match s.request(route, None, Some(&tag)).await {
                    Ok(r) if r.status == 304 => continue,
                    Ok(_) => return,
                    Err(_) => break,
                }
            }
        }
        tokio::time::sleep(Duration::from_secs(if active { 5 } else { 60 })).await;
    }
}

pub fn start(app: &AppHandle) {
    let plans = app.clone();
    tauri::async_runtime::spawn(async move {
        let e = plans.state::<Engine>();
        loop {
            e.sync_plans().await;
            tokio::select! {
                _=tokio::time::sleep(Duration::from_secs(60))=>{},
                _=e.plans.notified()=>tokio::time::sleep(Duration::from_millis(300)).await,
            }
        }
    });
    let focus = app.clone();
    tauri::async_runtime::spawn(async move {
        let e = focus.state::<Engine>();
        loop {
            e.sync_focus().await;
            crate::briefs::announce(&focus);
            tokio::select! {
                _=e.watch()=>{},
                _=e.focus.notified()=>{},
            }
        }
    });
}
