# 息间桌面版 1.5

早上先排个大概。到了工位，点计划里的「开始这件事」。左边留着原来的安排，右边记下你真正花掉的时间。中途接了个电话，暂停一下，回来再继续。

## 安装

选对应芯片的 1.5.0 压缩包。Mac 需要 macOS 14.5 或更高版本，Windows 需要 WebView2 运行时。升级前先退出旧版，用新版替换应用即可，原有日程和配对保存在应用目录之外。也可以查看[已发布的版本](https://github.com/HITzengyz/StillBrief/releases)。

- Windows x64 请解压整个压缩包，打开文件夹里的 `StillBrief.exe`。把它固定到任务栏，其他文件留在原位。
- Mac 在「关于本机」里看芯片类型，M 系列用 AppleSilicon，Intel 用 Intel。解压后把 `StillBrief.app` 拖到「应用程序」。

Mac 包使用本地签名，未做 Apple 公证。Windows 包未附发行商签名。

打开就能用。默认按北京时间显示，右上角「日 / 周」切换视图。

![计划与实际双栏视图](../docs/images/desktop-day.png)

## 把倒计时放到桌面

Mac 上打开 **设置 → 桌面小组件**，选 **小号 · 专注** 或 **中号 · 专注与日程**。小号放得下时间、任务和控制按钮。中号右边多了一栏，能看到下一个安排几点开始。默认关闭。

<p><img src="../docs/images/desktop-card.png" width="572" alt="中号显示本轮剩余 18 分 42 秒，下一项是 15 点组会。小号准备开始 35 分钟的专注。"></p>

按住空白处可以拖动。点播放、暂停和停止，日程窗口不用打开。点右下角的箭头可以回到日程。关掉主窗口后，桌面卡片和菜单栏继续计时。彻底退出息间后，卡片一起关闭。

Mac 的日期、翻页和日周切换放在系统标题栏里。macOS 26 及以上使用系统玻璃材质，旧版用磨砂背景。Windows 保留系统的贴靠和窗口按钮，专注时在任务栏图标上看本轮进度。

## 今天做什么

在计划栏按住鼠标拖出一段时间，输入事项，选好项目，保存。拖动色块能改时间，拉上下边缘能改时长。周视图可以把计划拖到另一天。还没决定哪天做的事，先记在左边「待安排」里，想好再拖进日程。

点计划里的「开始这件事」，或用底部播放键开始当前计划。没有安排时会开始自由专注。底栏显示本轮剩余时间和累计用时，默认每 35 分钟进入下一轮。左下角「设置」里可以改下次专注的间隔。

忘记计时，可以在「实际」栏拖出过去的一段补记。计划和实际各自保存。实际用时按记录它的设备统计，本周目标也按本机记录计算。

右下角的小窗按钮可以把计时条置顶。关窗会释放日历页面。计时和同步照常运行，随时可以从 Mac 菜单栏或 Windows 托盘继续控制。已接力的专注在退出电脑端后仍会继续。要结束这轮，先点停止。

## 在手机和电脑之间接力

1. 先用 `StillBrief-Sync-2.21.0.zip` 和安卓 2.21.0，按说明[部署或更新同步服务](../sync-server/README.md)。已有服务保留 `data/` 和 `.env`，更新程序并重启。域名版从网页右上角「手机配对」下载。IP 版直接从服务器的数据目录取回 `StillBrief-pair.json`。文件里有访问凭据，只给自己的设备用。
2. 第一台电脑点「设置 → 导入配对文件」。之后点「设置 → 添加设备」，用手机扫码，或点「复制配对链接」发给自己的手机或另一台电脑。新设备打开链接，核对服务器地址，点「开始同步」。无法点击时，电脑在「设置」中选「粘贴配对链接」，安卓 2.19.0 及以上版本在「设置 → 日历与多端同步」里选同名入口。
3. 手机上开启通知读取，确认「监听已连接」。要让 AI 筛选消息，请在手机设置里启用分析并选好提醒方式。
4. 手机上开始一轮专注，电脑底栏会接着倒数。试试在电脑暂停，再用手机继续。电脑也能发起，看到「手机已响应」说明手机收到这次操作。

二维码和链接共用一次邀请，生成后 10 分钟内有效。复制后可以关掉窗口。点「重新生成」会让上一条立即失效。只有先拿到并使用邀请的设备才能加入，请私下传给自己的设备。

配对后默认开启 **跨端专注接力**。一轮可以跨设备暂停、继续或结束。各端按同一组起止时间记账。两端离线时都开了计时，已经在同步的那轮优先，另一轮留在本机，避免后来发出的操作覆盖前面的专注。只想在本机计时，在设置里关掉接力。

电脑每分钟检查计划更新，编辑后会立即尝试保存。离线时可以继续安排，联网后再同步。同一天两边都改了，点左下角的冲突提示，选要保留的那一天。手动补记的时间、待安排事项、下一步备注和回顾留在本机。

## 在电脑上看手机摘要

在手机 **设置 → 日历与多端同步** 打开 **发送摘要到电脑**。电脑默认接收，右下角铃铛里最多显示最近 24 小时的 40 条。新摘要会短暂弹出，点开就能看详情。关掉电脑设置里的 **新摘要弹出提醒**，只保留铃铛上的未读标记。想暂停接收，关掉 **接收手机摘要**。

比如收到「明天 15:00 组会，带上实验记录」，点 **转为日程**，核对时间，保存后手机上也能看到。没给结束时间时先预留 30 分钟。还没决定什么时候准备材料就点 **存入待安排**，想好以后再拖进日程。

在底栏点任务名，给下次继续工作留个提示。今天的安排赶不上了，点顺延建议，先核对调整后的时间。固定时间的会议和已经开始的安排都会留在原位。点「实际」旁的 **回顾** 看当天用时和最近一周反复低估的事项。

## 快捷键

| 操作 | Mac | Windows |
| --- | --- | --- |
| 新建计划 | ⌘ N | Ctrl N |
| 回到今天 | ⌘ T | Ctrl T |
| 打开设置 | ⌘ , | Ctrl , |
| 前后翻页 | ← / → | ← / → |
| 日 / 周视图 | D / W | D / W 或 Ctrl 1 / Ctrl 2 |
| 在侧栏、工具栏、时间轴和计时器之间切换 | — | F6 / Shift F6 |

从 1.3 升级时退出旧版，再替换应用即可。日程和配对沿用原来的保存位置。

## 从 1.2 及更早的桌面版升级

先结束专注，退出旧版。把下面的整个目录复制一份留作备份。新版沿用原来的 `schedule.json`，日程、实际用时、待办和偏好都会保留。

- Mac 用 `~/Library/Application Support/StillBrief`
- Windows 用 `%APPDATA%\StillBrief`

已配对的设备还需要迁移一次凭据。先把新版放好，保持两版都退出。在源码的 `desktop` 目录运行对应的命令。迁移助手用旧版的 Electron 接口读取 `pair.bin`，通过本机进程管道交给新版，原文件保留。Mac 保存到钥匙串，Windows 使用 DPAPI。

```sh
# Mac
npx --yes electron@45.8.3 migration /Applications/StillBrief.app/Contents/MacOS/StillBrief
```

```powershell
# Windows，替换为解压后息间的实际路径
npx --yes electron@45.8.3 migration "C:\StillBrief\StillBrief.exe"
```

看到「配对已迁移」后启动新版，左下角显示「计划已同步」即可。也可以从已配对的手机生成一条临时链接，在桌面端选择「粘贴配对链接」。不用同时运行两个版本。

## 从源码运行

安装稳定版 Rust 和系统对应的 [Tauri 2 构建环境](https://v2.tauri.app/start/prerequisites/)。Mac 编译还需要带 macOS 26 或更高版本 SDK 的 Xcode 或 Command Line Tools。用 `xcrun swiftc --version` 检查 Swift 编译器。从 `desktop` 目录运行。

```sh
cd src-tauri
cargo run --release --locked
```

## 测试和打包

回归测试使用临时目录和本机测试服务，需要 Node.js、Python 3.9+ 和 OpenSSL。在 `desktop` 目录运行。

```sh
node --test tests/book.test.cjs
cargo test --release --locked --manifest-path src-tauri/Cargo.toml
python3 tests/window.py
```

跨端测试在独立的模拟器上运行。将安卓版和测试包用 `.plannerqa` 应用 ID 构建安装，设置 `ANDROID_SERIAL` 指向该模拟器，再运行 `python3 -B tests/handoff.py`。脚本启动临时 HTTPS 服务，验证两个方向的计时控制、摘要读取和日程回传。

窗口测试在独立副本中启动系统 WebView，验证日程编辑、专注控制、关闭释放、组件偏好和恢复草稿。Mac 可以另外检查原生工具栏和组件的时间边界。

```sh
xcrun swiftc -parse-as-library src-tauri/macos/Surface.swift src-tauri/macos/Native.swift tests/SurfaceTests.swift -o /tmp/stillbrief-surface-tests
/tmp/stillbrief-surface-tests
```

单平台打包可以在 `src-tauri` 下执行 `cargo tauri build`（需安装 Tauri CLI 2）。在 Apple Silicon Mac 上生成仓库使用的三个便携压缩包时，先安装对应的 Rust 目标和 Windows GNU 交叉编译工具链，确保编译器、归档工具和链接器已配置。

```sh
cd src-tauri
cargo build --release --locked
cargo build --release --locked --target x86_64-apple-darwin
cargo build --release --locked --target x86_64-pc-windows-gnu
cd ..
python3 package.py dist
```

只打 Apple Silicon 包时，完成第一条构建命令，回到 `desktop` 执行 `python3 package.py dist aarch64-apple-darwin`。

### 可选的 macOS 系统小组件

上面介绍的交互卡片随应用运行。要让用户也能从系统的「编辑小组件」面板添加小号或中号日程，打包时指定本机钥匙串里的签名身份和对应的 Apple 团队 ID。

```sh
export STILLBRIEF_MAC_IDENTITY="签名证书名称"
export STILLBRIEF_MAC_TEAM="十位团队ID"
python3 package.py dist aarch64-apple-darwin
```

脚本会编译并签名 WidgetKit 扩展。主应用和扩展通过 [App Groups](https://developer.apple.com/documentation/bundleresources/entitlements/com.apple.security.application-groups) 共享当天计划标题、时段、专注状态和显示偏好。安装后先运行一次息间，再去「编辑小组件」找「今日与专注」。系统版点击打开息间，刷新时机由 macOS 管理。需要直接控制计时时，使用应用设置里的桌面卡片。
