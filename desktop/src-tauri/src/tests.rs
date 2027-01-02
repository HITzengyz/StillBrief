use super::*;
use crate::network::{Invitation, Profile, Ticket};
use serde_json::json;
use std::{
    fs,
    net::TcpListener,
    process::{Command, Stdio},
    thread,
};
fn slot() -> Value {
    json!({"id":"a","project":"go","name":"学习","title":"阅读","from":540,"until":600})
}

#[test]
fn pause_midnight_and_restart() {
    let mut b = book::fresh();
    let t = 20000 * 86400000 - 28800000 - 30000;
    book::timer(&mut b, "start", Some(slot()), t, true).unwrap();
    assert_eq!(b["outbox"][0]["edge"], t + 35 * 60000);
    assert_eq!(book::tray(&b, t + 35 * 60000).1, "35:00");
    assert!(b["outbox"][0].get("title").is_none());
    book::timer(&mut b, "pause", None, t + 45000, true).unwrap();
    assert_eq!(book::tray(&b, t + 55000).1, "34:15");
    assert_eq!(b["logs"].as_object().unwrap().len(), 2);
    let dir = tempfile::tempdir().unwrap();
    storage::save(dir.path(), &b).unwrap();
    let mut b = storage::load(dir.path()).unwrap();
    book::timer(&mut b, "pause", None, t + 65000, true).unwrap();
    assert_eq!(b["outbox"][0]["edge"], t + 35 * 60000 + 20000);
    book::timer(&mut b, "stop", None, t + 35 * 60000 + 20000, true).unwrap();
    let minutes: f64 = b["logs"]
        .as_object()
        .unwrap()
        .values()
        .flat_map(|v| v.as_array().unwrap())
        .map(|v| v["until"].as_f64().unwrap() - v["from"].as_f64().unwrap())
        .sum();
    assert!((minutes - 35.).abs() < 1e-8);
    assert_eq!(b["outbox"].as_array().unwrap().len(), 1);
    assert_eq!(b["outbox"][0]["state"], "stopped");
    assert!(b["timer"].is_null())
}
#[test]
fn stop_ack_and_reconnect_preserve_local_edits() {
    let mut b = book::fresh();
    let start = 20000 * 86400000;
    book::timer(&mut b, "start", Some(slot()), start, true).unwrap();
    book::timer(&mut b, "stop", None, start + 60000, true).unwrap();
    let cmd = b["outbox"][0].clone();
    let mut saved = cmd.clone();
    saved["rev"] = json!("v1");
    crate::relay::sent(&mut b, &cmd, &saved, false).unwrap();
    let key = book::date(20000);
    b["logs"][&key][0]["title"] = json!("已修正");
    let packet = json!({"focus":saved,"history":[saved]});
    for _ in 0..2 {
        crate::relay::accept(&mut b, &packet).unwrap();
    }
    assert_eq!(b["logs"][&key][0]["title"], "已修正");
    assert_eq!(b["logs"][&key].as_array().unwrap().len(), 1);
}

#[test]
fn old_schedule_keeps_extra_fields_and_damaged_files_are_never_reset() {
    let dir = tempfile::tempdir().unwrap();
    let mut b = book::fresh();
    b["extra"] = json!([1, 2]);
    b["queue"] = json!([{"title":"保留","duration":25}]);
    storage::save(dir.path(), &b).unwrap();
    let mut m = Model::new(
        dir.path().to_owned(),
        storage::load(dir.path()).unwrap(),
        None,
        "",
    );
    m.change(|b| book::timer(b, "start", None, now(), false))
        .unwrap();
    let reloaded = storage::load(dir.path()).unwrap();
    assert_eq!(reloaded["extra"], b["extra"]);
    assert_eq!(reloaded["queue"], b["queue"]);
    let file = dir.path().join("schedule.json");
    fs::write(&file, b"{broken").unwrap();
    assert!(storage::load(dir.path()).is_err());
    assert_eq!(fs::read(&file).unwrap(), b"{broken")
}
#[test]
fn conflicts_and_late_acknowledgements() {
    let mut b = book::fresh();
    let key = "2027-01-01";
    book::merge(&mut b, key, json!({"rev":"v1","slots":[slot()]})).unwrap();
    b["days"][key]["dirty"] = json!(true);
    b["days"][key]["slots"][0]["title"] = json!("线下");
    book::merge(&mut b, key, json!({"rev":"v1","slots":[slot()]})).unwrap();
    assert!(b["days"][key]["conflict"].is_null());
    book::merge(&mut b, key, json!({"rev":"v2","slots":[]})).unwrap();
    assert!(book::resolve(&mut b, key, "v1", true).is_err());
    book::resolve(&mut b, key, "v2", false).unwrap();
    book::saved(&mut b["days"][key], &json!([slot()]), "v3");
    assert_eq!(b["days"][key]["dirty"], true);
    assert_eq!(b["days"][key]["slots"][0]["title"], "线下")
}
#[test]
fn validates_origin_and_ticket() {
    for url in [
        "http://local",
        "https://a/b",
        "https://user@host",
        "file:///a",
        "https://host:0",
    ] {
        assert!(Profile::parse(
            json!({"url":url,"token":"a".repeat(43)})
                .to_string()
                .as_bytes()
        )
        .is_err());
    }
    assert!(Ticket::parse("stillbrief://pair#e30").is_err());
    assert!(Ticket::parse("stillbrief://pair?secret").is_err());
}
#[test]
fn local_server_round_trip() {
    let dir = tempfile::tempdir().unwrap();
    let port = TcpListener::bind("127.0.0.1:0")
        .unwrap()
        .local_addr()
        .unwrap()
        .port();
    let start = || {
        let child = Command::new(std::env::var("PYTHON").unwrap_or_else(|_| "python3".into()))
            .args([
                "-B",
                "../../sync-server/serve.py",
                "--ip",
                "127.0.0.1",
                "--port",
                &port.to_string(),
                "--data",
            ])
            .arg(dir.path())
            .stdout(Stdio::null())
            .spawn()
            .unwrap();
        for _ in 0..150 {
            if std::net::TcpStream::connect(("127.0.0.1", port)).is_ok() {
                break;
            }
            thread::sleep(Duration::from_millis(50));
        }
        Process(child)
    };
    struct Process(std::process::Child);
    impl Drop for Process {
        fn drop(&mut self) {
            let _ = self.0.kill();
            let _ = self.0.wait();
        }
    }
    let first = start();
    tauri::async_runtime::block_on(async {
        let file = dir.path().join("StillBrief-pair.json");
        let bytes = fs::read(file).unwrap();
        let mut invalid: Value = serde_json::from_slice(&bytes).unwrap();
        invalid["token"] = json!("x".repeat(43));
        let denied = Server::new(Profile::parse(invalid.to_string().as_bytes()).unwrap()).unwrap();
        assert!(matches!(
            denied.request("plans", None, None).await,
            Err("配对已失效")
        ));
        let profile = Profile::parse(&bytes).unwrap();
        let s = Server::new(profile).unwrap();
        let p = s.request("plans", None, None).await.unwrap();
        assert_eq!(
            s.request("plans", None, p.tag.as_deref())
                .await
                .unwrap()
                .status,
            304
        );
        let (i, image) = Invitation::issue(s.clone()).await.unwrap();
        assert!(image["pixels"].as_array().unwrap().len() > 20);
        assert!((598000..=600000).contains(&(i.expires - now())));
        let (j, _) = Invitation::issue(s.clone()).await.unwrap();
        assert_eq!(i.action("status").await.unwrap(), "expired");
        let mut wrong = serde_json::from_slice::<Value>(
            &base64::Engine::decode(
                &base64::engine::general_purpose::URL_SAFE_NO_PAD,
                j.link.split('#').nth(1).unwrap(),
            )
            .unwrap(),
        )
        .unwrap();
        wrong["sha256"] = json!("0".repeat(64));
        let bad = format!(
            "stillbrief://pair#{}",
            base64::Engine::encode(
                &base64::engine::general_purpose::URL_SAFE_NO_PAD,
                wrong.to_string()
            )
        );
        assert!(Ticket::parse(&bad).unwrap().claim().await.is_err());
        let paired = Ticket::parse(&j.link).unwrap().claim().await.unwrap();
        assert_eq!(j.action("status").await.unwrap(), "used");
        assert!(Ticket::parse(&j.link).unwrap().claim().await.is_err());
        let mut b = book::fresh();
        let key = "2027-03-01";
        b["days"][key] = json!({"slots":[slot()],"dirty":true});
        let engine = Engine::new(Model::new(
            dir.path().to_owned(),
            b,
            Some(Server::new(paired).unwrap()),
            "",
        ));
        engine.sync_plans().await;
        assert_eq!(engine.lock().cloud, "计划已同步");
        assert_eq!(
            s.request("plans", None, None).await.unwrap().data["days"][key]["slots"][0],
            slot()
        );
        let remote = json!({"base":engine.lock().data["days"][key]["rev"],"date":key,"slots":[]});
        s.request("plans", Some(remote), None).await.unwrap();
        engine.sync_plans().await;
        assert_eq!(engine.lock().data["days"][key]["slots"], json!([]));
        for (action, expected) in [
            ("start", "running"),
            ("pause", "paused"),
            ("pause", "running"),
            ("stop", "stopped"),
        ] {
            engine.mutate_timer(action, None).unwrap();
            engine.sync_focus().await;
            let cmd = s.request("focus", None, None).await.unwrap().data;
            assert_eq!(cmd["state"], expected);
            assert!(cmd.get("title").is_none());
            s.request(
                "focus",
                Some(json!({"base":cmd["rev"],"ack":"applied"})),
                None,
            )
            .await
            .unwrap();
            if expected != "stopped" {
                engine.sync_focus().await;
                assert_eq!(engine.lock().link, "手机已响应")
            }
        }
        drop(first);
        engine.sync_plans().await;
        assert!(engine.lock().cloud.contains("失败"));
        let _again = start();
        assert_eq!(
            s.request("plans", None, None).await.unwrap().data["days"][key]["slots"],
            json!([])
        );
        engine.sync_plans().await;
        assert_eq!(engine.lock().cloud, "计划已同步");
    })
}

/// Run together with HandoffNetworkTest on a disposable Android emulator.
#[test]
#[ignore = "requires isolated Android companion"]
fn android_handoff() {
    let input = fs::read(std::env::var("SB_HANDOFF_PROFILE").unwrap()).unwrap();
    let profile = Profile::parse(&input).unwrap();
    assert!(profile.url.starts_with("https://127.0.0.1:"));
    let dir = tempfile::tempdir().unwrap();
    let engine = Engine::new(Model::new(
        dir.path().to_owned(),
        book::fresh(),
        Some(Server::new(profile).unwrap()),
        "",
    ));
    tauri::async_runtime::block_on(async {
        if std::env::var_os("SB_DESKTOP_FIRST").is_some() {
            let server = engine.lock().server.clone().unwrap();
            for (action, state) in [
                ("start", "running"),
                ("pause", "paused"),
                ("pause", "running"),
                ("stop", "stopped"),
            ] {
                engine.mutate_timer(action, None).unwrap();
                engine.sync_focus().await;
                let mut ack = false;
                for _ in 0..120 {
                    let f = server.request("focus", None, None).await.unwrap().data;
                    assert_eq!(f["state"], state);
                    if f["ack"] == "applied" {
                        ack = true;
                        break;
                    }
                    tokio::time::sleep(std::time::Duration::from_millis(125)).await;
                }
                assert!(ack, "phone did not acknowledge {action}");
                tokio::time::sleep(std::time::Duration::from_millis(400)).await;
            }
            return;
        }
        for _ in 0..200 {
            engine.sync_focus().await;
            if !engine.lock().data["timer"].is_null() {
                break;
            }
            tokio::time::sleep(std::time::Duration::from_millis(200)).await;
        }
        let first = engine.lock().data["timer"].clone();
        assert_eq!(first["minutes"], 15);
        assert_eq!(first["clock"]["mode"], "SINGLE");
        let since = first["since"].as_i64().unwrap();
        tokio::time::sleep(std::time::Duration::from_millis(1300)).await;
        engine.mutate_timer("pause", None).unwrap();
        engine.sync_focus().await;
        for _ in 0..150 {
            engine.sync_focus().await;
            let ready = {
                let m = engine.lock();
                m.data["timer"]["since"].is_i64() && !m.briefs.is_empty()
            };
            if ready {
                break;
            }
            tokio::time::sleep(std::time::Duration::from_millis(200)).await;
        }
        assert_eq!(engine.lock().briefs.len(), 1);
        assert_eq!(
            engine.lock().briefs[0]["text"],
            "张老师提醒明天 15:00 组会，准备实验结果。"
        );
        assert!(engine.lock().data["timer"]["since"].as_i64().unwrap() > since);
        let ideas = engine.lock().briefs[0]["suggestions"].clone();
        assert_eq!(ideas[0]["title"], "组会");
        assert_eq!(ideas[1]["title"], "准备实验结果");
        assert!(ideas[0].get("source").is_none());
        let date = ideas[0]["date"].as_str().unwrap();
        engine.sync_plans().await;
        assert!(engine.lock().data["days"][date].is_null());
        let edit: book::Edit=serde_json::from_value(json!({"days":{(date):{"slots":[
            {"id":ideas[0]["id"], "name":"专注工作","project":"thesis","title":"组会 · 线上","from":900,"until":930}
        ]}}})).unwrap();
        engine.lock().change(|b| edit.apply(b, true)).unwrap();
        engine.sync_plans().await;
        assert_eq!(engine.lock().cloud, "计划已同步");
        engine.mutate_timer("stop", None).unwrap();
        engine.sync_focus().await;
        engine.sync_focus().await;
        let m = engine.lock();
        assert!(m.data["timer"].is_null());
        // Both test directions share a service. A fresh desktop also receives
        // the earlier session, so compare each session to its own ledger.
        let all: Vec<_> = m.data["logs"]
            .as_object()
            .unwrap()
            .values()
            .flat_map(|day| day.as_array().unwrap())
            .collect();
        let logs: Vec<_> = all
            .iter()
            .filter(|l| l["session"] == first["session"])
            .collect();
        assert_eq!(logs.len(), 2);
        assert!(logs[1]["from"].as_f64().unwrap() > logs[0]["until"].as_f64().unwrap());
        assert_eq!(
            all.len(),
            all.iter()
                .map(|l| l["id"].as_str().unwrap())
                .collect::<std::collections::HashSet<_>>()
                .len()
        );
        let key = book::date((since + book::OFFSET) / book::DAY);
        assert!(m.data["logs"][&key].is_array());
    });
}
