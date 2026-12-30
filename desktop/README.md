# 息间桌面版 1.2

早上先排个大概。到了工位，点计划里的「开始这件事」。左边留着原来的安排，右边记下你真正花掉的时间。中途接了个电话，暂停一下，回来再继续。

## 安装

[Windows x64](https://github.com/HITzengyz/StillBrief/releases/download/desktop-v1.2.0/StillBrief-1.2.0-Windows-x64.zip) · [Mac M 系列](https://github.com/HITzengyz/StillBrief/releases/download/desktop-v1.2.0/StillBrief-1.2.0-macOS-AppleSilicon.zip) · [Mac Intel](https://github.com/HITzengyz/StillBrief/releases/download/desktop-v1.2.0/StillBrief-1.2.0-macOS-Intel.zip)

- Windows x64 请解压整个压缩包，打开文件夹里的 `StillBrief.exe`。把它固定到任务栏，其他文件留在原位。
- Mac 在「关于本机」里看芯片类型，M 系列用 AppleSilicon，Intel 用 Intel。解压后把 `StillBrief.app` 拖到「应用程序」。

Mac 包使用本地签名，未做 Apple 公证。Windows 包未附发行商签名。

打开就能用。默认按北京时间显示，右上角「日 / 周」切换视图。

![计划与实际双栏视图](../docs/images/desktop-day.png)

## 今天做什么

在计划栏按住鼠标拖出一段时间，输入事项，选好项目，保存。拖动色块能改时间，拉上下边缘能改时长。周视图可以把计划拖到另一天。还没决定哪天做的事，先记在左边「待安排」里，想好再拖进日程。

点计划里的「开始这件事」，或用底部播放键开始当前计划。没有安排时会开始自由专注。底栏显示本轮剩余时间和累计用时，默认每 35 分钟进入下一轮。左下角「设置」里可以改下次专注的间隔。

忘记计时，可以在「实际」栏拖出过去的一段补记。计划和实际各自保存。实际用时按记录它的设备统计，本周目标也按本机记录计算。

右下角的小窗按钮可以把计时条置顶。关闭窗口后仍能从 Mac 菜单栏或 Windows 托盘继续控制。选择「退出」会结束当前记录。

## 让手机跟着电脑专注

1. 下载[同步服务 2.19.0](https://github.com/HITzengyz/StillBrief/releases/download/desktop-v1.2.0/StillBrief-Sync-2.19.0.zip)，按说明[部署或更新同步服务](../sync-server/README.md)。已有服务保留 `data/` 和 `.env`，更新程序并重启。域名版从网页右上角「手机配对」下载。IP 版直接从服务器的数据目录取回 `StillBrief-pair.json`。文件里有访问凭据，只给自己的设备用。
2. 第一台电脑点「设置 → 导入配对文件」。之后点「设置 → 添加设备」，用手机扫码，或点「复制配对链接」发给自己的手机或另一台电脑。新设备打开链接，核对服务器地址，点「开始同步」。无法点击时，电脑在「设置」中选「粘贴配对链接」，安卓 2.19.0 在「设置 → 日历与多端同步」里选同名入口。
3. 手机上开启通知读取，确认「监听已连接」。要让 AI 筛选消息，请在手机设置里启用分析并选好提醒方式。
4. 在电脑开始一项计划，底栏显示「手机已响应」就说明手机收到了这次操作。暂停、继续、结束也会传给手机。手机按原有规则分析这一轮的通知。

二维码和链接共用一次邀请，生成后 10 分钟内有效。复制后可以关掉窗口。点「重新生成」会让上一条立即失效。只有先拿到并使用邀请的设备才能加入，请私下传给自己的设备。

两端配对后默认联动。同一时间只允许一台电脑发起联动。手机已有独立专注时优先保留手机上的计时。联动方向为电脑控制手机，手机单独开始不会在电脑生成实际记录。

只想同步计划，在电脑设置里关闭「专注联动」。若正在联动，手机会结束这轮专注，电脑继续计时。在手机上关闭「跟随电脑专注」则保留手机当前计时，之后由手机单独控制。

电脑每分钟检查计划更新，编辑后会立即尝试保存。离线时可继续安排，连接恢复后再同步。同一天两边都改了，点左下角的冲突提示，核对后选择保留哪一整天。待安排事项、实际记录和通知原文都留在各自设备。

如果一直显示「等待手机响应」，检查手机的通知读取权限、后台网络和服务器版本。电脑连续五分钟没有续上连接，服务会在下次读取时结束旧的联动，手机重新联网后才能收到。电脑休眠期间，本机计时仍按经过的时间计算。

## 快捷键

| 操作 | Mac | Windows |
| --- | --- | --- |
| 新建计划 | ⌘ N | Ctrl N |
| 回到今天 | ⌘ T | Ctrl T |
| 打开设置 | ⌘ , | Ctrl , |
| 前后翻页 | ← / → | ← / → |
| 日 / 周视图 | D / W | D / W |

## 从源码运行

桌面端基于 Electron 45.8.3，运行时无需额外 npm 模块。在本目录运行以下命令，使用 Node.js 22 和 npm。首次运行 npx 会下载对应的 Electron。

```sh
node --test tests/book.test.cjs
npx --yes electron@45.8.3 app
npx --yes electron@45.8.3 tests/window.cjs
```

联调时，在本目录运行 `node --test tests/sync.test.cjs`，需安装 Python 3.9+ 和 OpenSSL。Windows 上可设置 `PYTHON` 指向 Python 可执行文件。

界面测试使用独立临时目录。设置 `TEST_PAIR` 时仅接受回环测试服务，需要同时运行 Android QA 版的 `LinkedDesktopTest`。不要使用日常账号的配对文件。

在 macOS 通过命令行工具交叉打包。先将 [Electron 45.8.3 的官方发布文件](https://github.com/electron/electron/releases/tag/v45.8.3) 中的 darwin-arm64、darwin-x64 和 win32-x64 三个运行包放进空的 `cache` 目录，保留原文件名，校验清单 `SHASUMS256.txt` 存为 `cache/sums`。安装的 resedit 仅用于写入 Windows 图标与版本。

```sh
mkdir -p cache
cp package.json package-lock.json cache/
npm ci --prefix cache --ignore-scripts
python3 package.py cache dist
```
