"""Build the real WebView with a temporary user directory and synthetic inputs."""
from pathlib import Path
from tempfile import TemporaryDirectory
import os
import sys
import socket
import shutil
import time
import subprocess

root = Path(__file__).resolve().parents[1]
target = root / "src-tauri/target"
with TemporaryDirectory() as tmp:
    tmp = Path(tmp)
    src = tmp / "src-tauri"
    shutil.copytree(root / "src-tauri", src, ignore=shutil.ignore_patterns("target","gen"))
    shutil.copytree(root / "app", tmp / "app")
    shutil.copy(root / "tests/window.js", tmp / "app/window.js")
    def edit(file, old, new):
        text = file.read_text()
        assert old in text, old
        file.write_text(text.replace(old, new, 1))

    edit(tmp/"app/index.html", "</head>", '<script src="./window.js" defer></script></head>')
    edit(tmp/"app/brief.js", "document.querySelector('b').textContent=brief.text", """
    document.querySelector('b').textContent=brief.text
    if(brief.text.includes('组会'))setTimeout(()=>document.getElementById('open').click(),250)""")
    edit(src/"tauri.conf.json", "com.focusinbox.stillbrief", "com.focusinbox.stillbrief.test")
    edit(src/"Cargo.toml",'name = "StillBrief"', 'name = "StillBriefTest"')
    edit(src/"Cargo.toml",'default-run = "StillBrief"', 'default-run = "StillBriefTest"')
    main=src/"src/main.rs"
    edit(main, "let dir = storage::directory()?;", 'let dir = std::path::PathBuf::from(std::env::var_os("SB_FIXTURE").unwrap());')
    edit(main, "storage::profile(&dir)", """std::fs::read(dir.join("StillBrief-pair.json"))
        .map_err(|_|"fixture").and_then(|b| network::Profile::parse(&b)).map(Some)""")
    edit(main, "fn main() {", """
#[tauri::command]
fn result(app:AppHandle,message:String) {
    eprintln!("WebView: {message}");
    app.exit(if message=="ok" {0} else {1});
}
fn main() {""")
    edit(main, "tauri::generate_handler![", "tauri::generate_handler![result,")
    edit(main, "window.destroy()", """
    let app = window.app_handle().clone();
    tauri::async_runtime::spawn(async move{
        tokio::time::sleep(Duration::from_secs(2)).await;
        assert!(app.get_webview_window("main").is_none());
        display(&app)
    });
    window.destroy()""")
    edit(main, "app.deep_link().register_all()?;", "let _ = app;")
    env = dict(os.environ, CARGO_TARGET_DIR=str(target),SB_FIXTURE=str(tmp))
    subprocess.run(["cargo","build","--release","--locked","-j","4"],env=env,cwd=src,check=True)
    binary=target/"release"/("StillBriefTest.exe" if os.name=="nt" else "StillBriefTest")
    with socket.socket() as probe:
        probe.bind(("127.0.0.1",0))
        port = str(probe.getsockname()[1])
    with subprocess.Popen([sys.executable,"-B",root.parent/"sync-server/serve.py","--ip","127.0.0.1",
                           "--data",tmp,"--port",port],stdout=subprocess.PIPE) as service:
        try:
            assert b"StillBrief ready" in service.stdout.readline()
            sys.path.insert(0,str(root.parent/"sync-server"))
            from server import Plans
            item=dict(id="demo-1",at=int(time.time()*1000),text="明天下午三点开组会，带上实验记录。<b>示例</b>")
            import datetime
            next_day = datetime.datetime.now(datetime.timezone(datetime.timedelta(hours=8))).date()+datetime.timedelta(days=1)
            item["suggestions"]=[
                dict(id="msg-meeting", title="组会", date=next_day.isoformat(), start="15:00", end=""),
                dict(id="msg-prep", title="带上实验记录", date="", start="", end="")]
            assert Plans(tmp).brief(item)[0]==200
            subprocess.run([binary],env=env,timeout=35,check=True)
        finally:
            service.terminate()
    assert (tmp/"schedule.json").exists()
