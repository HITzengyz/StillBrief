//! Focus handoff. Only a local user action puts a command in the outbox.
//! Receiving a snapshot cannot start a second stream of writes.
use crate::book::{date, Result, DAY, OFFSET};
use serde_json::{json, Value};

const BAD: &str = "接力数据格式有误";

pub fn new_clock(minutes: i64, now: i64, project: &Value, slot: &Value) -> Value {
    json!({"since":now,"spans":[],"left":minutes*60000,"mode":"LOOP","rounds":0,"deadline":0,
           "project":project.as_str().unwrap_or(""),"slot":slot.as_str().unwrap_or("")})
}

pub fn deadline(t: &Value) -> Option<i64> {
    let c = &t["clock"];
    let hard = c["deadline"].as_i64().filter(|v| *v > 0);
    let rounds = c["rounds"].as_i64().unwrap_or(0);
    let end = if rounds > 0 {
        t["since"].as_i64().map(|s| {
            s + c["left"].as_i64().unwrap_or(0)
                + (rounds - 1) * t["minutes"].as_i64().unwrap_or(0) * 60000
        })
    } else {
        None
    };
    hard.into_iter().chain(end).min()
}

/// Time left in the current interval can differ from total time spent modulo
/// the period, for instance when the phone adds five minutes mid-round.
pub fn left(t: &Value, now: i64) -> i64 {
    let period = t["minutes"].as_i64().unwrap() * 60000;
    let Some(first) = t["clock"]["left"].as_i64() else {
        return period - crate::book::active(t, now) % period;
    };
    let elapsed = t["since"].as_i64().map_or(0, |s| (now - s).max(0));
    let remaining = if elapsed < first {
        first - elapsed
    } else {
        period - (elapsed - first) % period
    };
    deadline(t).map_or(remaining, |d| remaining.min((d - now).max(0)))
}

pub fn pause(t: &mut Value, since: i64, at: i64) {
    if !t["clock"].is_object() {
        return;
    }
    let period = t["minutes"].as_i64().unwrap() * 60000;
    let left = left(t, at).max(1);
    let c = &mut t["clock"];
    if at > since {
        c["spans"].as_array_mut().unwrap().push(json!([since, at]));
    }
    let elapsed = at - since;
    let first = c["left"].as_i64().unwrap();
    let rounds = c["rounds"].as_i64().unwrap();
    if elapsed >= first && rounds > 0 {
        c["rounds"] = json!((rounds - 1 - (elapsed - first) / period).max(1));
    }
    c["left"] = json!(left);
    c["since"] = json!(0);
}

fn session_timer(b: &Value, f: &Value) -> Result<Value> {
    let c = &f["clock"];
    let session = f["session"]
        .as_str()
        .filter(|s| !s.is_empty() && s.len() <= 64)
        .ok_or(BAD)?;
    let minutes = f["minutes"]
        .as_i64()
        .filter(|n| (1..=180).contains(n))
        .ok_or(BAD)?;
    let since = c["since"]
        .as_i64()
        .filter(|n| (0..10_000_000_000_000).contains(n))
        .ok_or(BAD)?;
    let rounds = c["rounds"]
        .as_i64()
        .filter(|n| (0..=999).contains(n))
        .ok_or(BAD)?;
    let mode = c["mode"].as_str().ok_or(BAD)?;
    if !matches!(mode, "SINGLE" | "LOOP")
        || mode == "SINGLE" && rounds != 1
        || !matches!(f["state"].as_str(), Some("running" | "paused" | "stopped"))
        || (since > 0) != (f["state"] == "running")
        || !c["left"]
            .as_i64()
            .is_some_and(|l| (1..=10800000).contains(&l))
        || !c["deadline"]
            .as_i64()
            .is_some_and(|d| (0..10_000_000_000_000).contains(&d))
    {
        return Err(BAD);
    }
    let mut spent = 0;
    let mut previous = 0;
    let spans = c["spans"].as_array().ok_or(BAD)?;
    for span in spans {
        let from = span[0].as_i64().ok_or(BAD)?;
        let until = span[1].as_i64().ok_or(BAD)?;
        if from < previous || until <= from || until >= 10_000_000_000_000 {
            return Err(BAD);
        }
        previous = until;
        spent += until - from;
    }
    if (since != 0 && since < previous) || spent > 366 * DAY {
        return Err(BAD);
    }
    let project = c["project"]
        .as_str()
        .filter(|p| !p.is_empty())
        .unwrap_or("thesis");
    let existing = &b["timer"];
    let at = c["spans"][0][0].as_i64().unwrap_or(since);
    let slots = &b["days"][date((at + OFFSET) / DAY)]["slots"];
    let matches = slots.as_array().and_then(|slots| {
        slots
            .iter()
            .find(|s| s["id"] == c["slot"] && s["project"] == project)
    });
    let source = if existing["session"] == session {
        existing
    } else {
        matches.unwrap_or(&Value::Null)
    };
    let name = source["name"].as_str().unwrap_or(match project {
        "go" => "学习",
        "gym" => "健身",
        "paint" => "画画",
        "rest" => "自由时间",
        _ => "专注工作",
    });
    let title = source["title"]
        .as_str()
        .filter(|s| !s.is_empty())
        .unwrap_or(if matches.is_some() {
            name
        } else {
            "自由专注"
        });
    Ok(
        json!({"session":session,"project":project,"title":title,"name":name,"minutes":minutes,"spent":spent,
        "since":(since>0).then_some(since),"clock":c,"base":f["rev"].as_str().ok_or(BAD)?}),
    )
}

fn write_log(b: &mut Value, t: &Value) -> Result<()> {
    // A single ledger entry per active span and local day. Replacement only
    // touches this session, never a manually entered neighbouring time block.
    for logs in b["logs"].as_object_mut().ok_or(BAD)?.values_mut() {
        logs.as_array_mut()
            .ok_or(BAD)?
            .retain(|l| l["session"] != t["session"]);
    }
    for segment in t["clock"]["spans"].as_array().ok_or(BAD)? {
        let a = segment[0].as_i64().unwrap();
        let z = segment[1].as_i64().unwrap();
        crate::book::record(b, t, a, z);
    }
    Ok(())
}

fn settled(b: &Value, id: &Value) -> bool {
    b["relay_seen"].as_array().is_some_and(|v| v.contains(id))
}

pub fn completed(b: &mut Value, f: &Value) -> Result<()> {
    if settled(b, &f["session"]) {
        return Ok(());
    }
    let t = session_timer(b, f)?;
    write_log(b, &t)?;
    if b["timer"]["session"] == f["session"] {
        b["timer"] = Value::Null
    }
    remember(b, &f["session"]);
    Ok(())
}

fn remember(b: &mut Value, session: &Value) {
    if !b["relay_seen"].is_array() {
        b["relay_seen"] = json!([]);
    }
    let ids = b["relay_seen"].as_array_mut().unwrap();
    ids.push(session.clone());
    if ids.len() > 240 {
        ids.remove(0);
    }
}

pub fn accept(b: &mut Value, data: &Value) -> Result<()> {
    let Some(f) = data.get("focus") else {
        return Ok(());
    };
    if b["link"] != true || b["outbox"].get(0).is_some() {
        return Ok(());
    }
    for entry in data["history"].as_array().ok_or(BAD)?.iter().rev() {
        if entry["state"] != "stopped" {
            return Err(BAD);
        }
        completed(b, entry)?;
    }
    if f["clock"].is_null() {
        return Ok(());
    }
    if f["state"] == "stopped" {
        return completed(b, f);
    }
    if b["timer"]["base"] == f["rev"] || settled(b, &f["session"]) {
        return Ok(());
    }
    if !b["timer"].is_null() && b["timer"]["session"] != f["session"] {
        return Err("另有专注 · 当前仅在本机计时");
    }
    let t = session_timer(b, f)?;
    write_log(b, &t)?;
    b["timer"] = t;
    Ok(())
}

/// Rebase only a newer local command for this very session, and only on the
/// server reply to our own previous write. A peer's edit always wins a race.
pub fn sent(b: &mut Value, cmd: &Value, saved: &Value, conflict: bool) -> Result<()> {
    let id = &cmd["session"];
    if b["outbox"][0]["session"] != *id {
        return Ok(());
    }
    if conflict || b["outbox"][0] == *cmd {
        b["outbox"].as_array_mut().unwrap().remove(0);
    } else {
        b["outbox"][0]["base"] = saved["rev"].clone();
    }
    // The local stop has already written these spans. Importing our own
    // acknowledgement again would overwrite local titles and late edits.
    if !conflict && cmd["state"] == "stopped" && !settled(b, id) {
        remember(b, id);
    }
    if !conflict && b["timer"]["session"] == *id {
        b["timer"]["base"] = saved["rev"].clone();
    }
    if conflict && saved["session"] == *id && !saved["clock"].is_null() && b["link"] == true {
        return accept(b, &json!({"focus":saved,"history":[]}));
    }
    Ok(())
}
