//! The on-disk document stays compatible with the original desktop client.
//! UI changes touch only their own fields, so a delayed view cannot overwrite a sync.
use serde::Deserialize;
use serde_json::{json, Value};
use std::collections::BTreeMap;
use time::OffsetDateTime;
use uuid::Uuid;

pub type Result<T> = std::result::Result<T, &'static str>;
pub(crate) const DAY: i64 = 86_400_000;
pub(crate) const OFFSET: i64 = 28_800_000;

pub fn now() -> i64 {
    (OffsetDateTime::now_utc().unix_timestamp_nanos() / 1_000_000) as i64
}
pub(crate) fn date(day: i64) -> String {
    OffsetDateTime::from_unix_timestamp(day * 86400)
        .unwrap()
        .date()
        .to_string()
}
pub fn fresh() -> Value {
    json!({"days":{},"logs":{},"queue":[],"timer":null,"link":true,"period":35,"theme":"auto","goals":true,"spacing":74})
}
pub fn valid(b: &Value) -> bool {
    b["days"]
        .as_object()
        .is_some_and(|days| days.values().all(|d| d["slots"].is_array()))
        && b["logs"]
            .as_object()
            .is_some_and(|logs| logs.values().all(Value::is_array))
        && b["queue"].is_array()
        && valid_period(&b["period"])
        && (b["timer"].is_null()
            || (valid_period(&b["timer"]["minutes"])
                && b["timer"]["spent"].is_i64()
                && (b["timer"]["since"].is_null()
                    || b["timer"]["since"]
                        .as_i64()
                        .is_some_and(|v| (0..10_000_000_000_000).contains(&v)))))
        && (b["outbox"].is_null() || b["outbox"].is_array())
}
fn valid_period(v: &Value) -> bool {
    v.as_u64().is_some_and(|n| (1..=180).contains(&n))
}

pub fn merge(b: &mut Value, key: &str, remote: Value) -> Result<()> {
    if !remote["slots"].is_array() || !remote["rev"].is_string() {
        return Err("日程格式异常");
    }
    let day = &mut b["days"][key];
    if day["dirty"] != true
        && day["conflict"].is_null()
        && day["rev"] == remote["rev"]
        && day["slots"] == remote["slots"]
    {
        return Ok(());
    }
    if day["dirty"] == true && day["slots"] != remote["slots"] {
        if day["rev"] != remote["rev"] {
            day["conflict"] = remote
        }
    } else {
        *day = json!({"rev":remote["rev"],"slots":remote["slots"]});
        if let Some(queue) = b["queue"].as_array_mut() {
            queue.retain(|t| {
                !t["id"].as_str().is_some_and(|id| {
                    id.starts_with("msg-")
                        && remote["slots"]
                            .as_array()
                            .unwrap()
                            .iter()
                            .any(|s| s["id"] == id)
                })
            });
        }
    }
    Ok(())
}
pub fn saved(day: &mut Value, sent: &Value, rev: &str) {
    day["rev"] = json!(rev);
    day["dirty"] = json!(day["slots"] != *sent);
}
pub fn change_server(b: &mut Value, url: Option<&str>) {
    let days = b["days"].as_object_mut().unwrap();
    days.retain(|_, d| d["slots"].as_array().is_some_and(|s| !s.is_empty()));
    for d in days.values_mut() {
        *d = json!({"slots":d["slots"],"dirty":true});
    }
    for key in ["relay_seen", "brief_read", "brief_hidden", "brief_notified"] {
        b.as_object_mut().unwrap().remove(key);
    }
    if b["timer"].is_object() {
        b["timer"].as_object_mut().unwrap().remove("base");
    }
    b["server"] = json!(url);
    b["outbox"] = json!([]);
    if url.is_some() && b["link"] == true {
        enqueue(b, false);
    }
}

// WebKit serializes whole-minute offsets as integers even when Rust saved 15.0.
fn same_logs(a: &Value, b: &Value) -> bool {
    if a == b {
        return true;
    }
    let (Some(x), Some(y)) = (a.as_array(), b.as_array()) else {
        return false;
    };
    x.len() == y.len()
        && x.iter().zip(y).all(|(x, y)| {
            x["id"] == y["id"]
                && x["from"].as_f64() == y["from"].as_f64()
                && x["until"].as_f64() == y["until"].as_f64()
        })
}

#[derive(Default, Deserialize)]
#[serde(default, deny_unknown_fields)]
pub struct Edit {
    days: BTreeMap<String, Value>,
    logs: BTreeMap<String, Value>,
    queue: Option<Vec<Value>>,
    theme: Option<String>,
    goals: Option<bool>,
    desktop_widget: Option<String>,
    period: Option<u16>,
    link: Option<bool>,
    receive_briefs: Option<bool>,
    brief_banner: Option<bool>,
    brief_read: Option<Vec<String>>,
    notes: Option<BTreeMap<String, String>>,
}
impl Edit {
    pub fn apply(self, b: &mut Value, paired: bool) -> Result<()> {
        for (key, change) in self.days {
            let day = &mut b["days"][&key];
            if !change["slots"].is_array() {
                return Err("计划格式有误");
            }
            // A phone edit can arrive while the editor is open. Keep both versions.
            let mut local = json!({"slots":change["slots"],"dirty":true,"rev":day["rev"].as_str().unwrap_or("")});
            if !day["conflict"].is_null() {
                local["conflict"] = day["conflict"].clone()
            } else if day.is_object()
                && change["before"] != day["slots"]
                && change["slots"] != day["slots"]
            {
                local["conflict"] = day.clone();
            }
            *day = local;
        }
        for (key, change) in self.logs {
            let active = &b["timer"]["session"];
            if active.is_string() {
                let parts = |rows: &Value| {
                    rows.as_array()
                        .into_iter()
                        .flatten()
                        .filter(|row| row["session"] == *active)
                        .cloned()
                        .collect::<Vec<_>>()
                };
                if parts(&change["before"]) != parts(&change["slots"]) {
                    return Err("本次专注结束后可以调整这段记录");
                }
            }
            let logs = &mut b["logs"][&key];
            if !same_logs(logs, &change["before"]) || !change["slots"].is_array() {
                return Err("实际记录已更新，请重新编辑");
            }
            *logs = change["slots"].clone();
        }
        if let Some(q) = self.queue {
            b["queue"] = json!(q)
        }
        if let Some(t) = self.theme {
            b["theme"] = json!(t)
        }
        if let Some(size) = self.desktop_widget {
            if !matches!(size.as_str(), "off" | "small" | "medium") {
                return Err("小组件尺寸无效");
            }
            b["desktop_widget"] = json!(size)
        }
        if let Some(g) = self.goals {
            b["goals"] = json!(g)
        }
        if let Some(p) = self.period {
            if !(1..=180).contains(&p) {
                return Err("检查间隔为 1 至 180 分钟");
            }
            b["period"] = json!(p)
        }
        if let Some(on) = self.receive_briefs {
            b["receive_briefs"] = json!(on);
        }
        if let Some(on) = self.brief_banner {
            b["brief_banner"] = json!(on);
        }
        if let Some(notes) = self.notes {
            if notes.values().any(|v| v.chars().count() > 280) {
                return Err("备注最长 280 字");
            }
            b["notes"] = json!(notes);
        }
        if let Some(ids) = self.brief_read {
            if ids.len() > 80 || ids.iter().any(|i| i.len() > 80) {
                return Err("摘要标记格式有误");
            }
            b["brief_read"] = json!(ids);
        }
        if let Some(link) = self.link {
            b["link"] = json!(link);
            if !link {
                b["outbox"] = json!([]);
                if let Some(t) = b["timer"].as_object_mut() {
                    t.remove("base");
                }
            } else if paired && b["timer"]["base"].is_null() {
                enqueue(b, false)
            }
        }
        Ok(())
    }
}
pub fn resolve(b: &mut Value, key: &str, rev: &str, remote: bool) -> Result<()> {
    let day = &mut b["days"][key];
    if day["conflict"]["rev"] != rev {
        return Err("计划已更新，请重新确认");
    }
    *day = if remote {
        day["conflict"].take()
    } else {
        json!({"rev":rev,"dirty":true,"slots":day["slots"]})
    };
    Ok(())
}
pub fn command(t: &Value, stop: bool) -> Value {
    let since = t["since"].as_i64();
    let state = if stop {
        "stopped"
    } else if since.is_some() {
        "running"
    } else {
        "paused"
    };
    let edge = if state == "running" {
        since.unwrap() - t["spent"].as_i64().unwrap() + t["minutes"].as_i64().unwrap() * 60_000
    } else {
        0
    };
    let mut cmd = json!({"session":t["session"],"minutes":t["minutes"],"state":state,"edge":edge});
    if t["clock"].is_object() {
        cmd["clock"] = t["clock"].clone();
        cmd["base"] = json!(t["base"].as_str().unwrap_or(""));
        if let Some(s) = since.filter(|_| !stop) {
            cmd["edge"] = json!(s + t["clock"]["left"].as_i64().unwrap());
        }
    }
    cmd
}
fn enqueue(b: &mut Value, stop: bool) {
    if b["timer"].is_null() {
        return;
    }
    let cmd = command(&b["timer"], stop);
    if !b["outbox"].is_array() {
        b["outbox"] = json!([])
    }
    let q = b["outbox"].as_array_mut().unwrap();
    if q.last()
        .is_some_and(|last| last["session"] == cmd["session"])
    {
        q.pop();
    }
    q.push(cmd);
}
pub(crate) fn active(t: &Value, now: i64) -> i64 {
    t["spent"].as_i64().unwrap() + t["since"].as_i64().map_or(0, |s| (now - s).max(0))
}
pub fn tray(b: &Value, now: i64) -> (String, String, &'static str) {
    let t = &b["timer"];
    if t.is_null() {
        return (String::new(), String::new(), "idle");
    }
    let secs = (crate::relay::left(t, now) + 999) / 1000;
    (
        t["title"].as_str().unwrap_or_default().to_owned(),
        format!("{:02}:{:02}", secs / 60, secs % 60),
        if t["since"].is_null() {
            "paused"
        } else {
            "running"
        },
    )
}
pub fn record(b: &mut Value, t: &Value, since: i64, now: i64) {
    for day in ((since + OFFSET) / DAY)..=((now + OFFSET) / DAY) {
        let start = day * DAY - OFFSET;
        let from = (since - start).max(0) as f64 / 60000.;
        let until = (now - start).min(DAY) as f64 / 60000.;
        if until <= from {
            continue;
        }
        let list = &mut b["logs"][date(day)];
        if list.is_null() {
            *list = json!([])
        }
        let list = list.as_array_mut().unwrap();
        if let Some(last) = list
            .iter_mut()
            .find(|s| s["session"] == t["session"] && s["until"].as_f64() == Some(from))
        {
            last["until"] = json!(until);
        } else {
            let id = format!(
                "{}-{since}-{day}",
                t["session"].as_str().unwrap_or_default()
            );
            list.push(json!({"from":from,"until":until,"id":id,"session":t["session"],"project":t["project"],"name":t["name"],"title":t["title"]}));
        }
    }
}
pub fn timer(
    b: &mut Value,
    action: &str,
    item: Option<Value>,
    now: i64,
    paired: bool,
) -> Result<()> {
    let mut t = b["timer"].take();
    let deadline = crate::relay::deadline(&t);
    let stop = action == "stop" || deadline.is_some_and(|d| d <= now);
    let now = deadline.map_or(now, |d| d.min(now));
    if t.is_null() {
        if stop {
            return Ok(());
        }
        let minute = (now + OFFSET) % DAY / 60000;
        let current = &b["days"][date((now + OFFSET) / DAY)]["slots"];
        let slot = item
            .or_else(|| {
                current
                    .as_array()?
                    .iter()
                    .find(|s| {
                        s["from"].as_i64() <= Some(minute) && s["until"].as_i64() > Some(minute)
                    })
                    .cloned()
            })
            .unwrap_or_else(|| json!({"title":"自由专注","name":"专注工作","project":"thesis"}));
        let title = slot["title"]
            .as_str()
            .filter(|v| !v.is_empty())
            .or_else(|| slot["name"].as_str())
            .ok_or("计划缺少标题")?;
        t = json!({"title":title,"name":slot["name"],"project":slot["project"],"spent":0,"minutes":b["period"],"since":now,"session":Uuid::new_v4().to_string(),
        "clock":crate::relay::new_clock(b["period"].as_i64().unwrap(),now,&slot["project"],&slot["id"])});
    } else if action == "start" {
        return Err("正在专注");
    } else if let Some(since) = t["since"].as_i64() {
        record(b, &t, since, now);
        crate::relay::pause(&mut t, since, now);
        t["spent"] = json!(active(&t, now));
        t["since"] = Value::Null;
    } else if !stop {
        if t["clock"].is_object() {
            t["clock"]["since"] = json!(now);
        }
        t["since"] = json!(now)
    }
    b["timer"] = t;
    if paired && b["link"] == true {
        enqueue(b, stop)
    }
    if stop {
        b["timer"] = Value::Null
    }
    Ok(())
}
