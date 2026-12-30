# 息间 × 时序 Android 合并版

当前构建版本为 2.19.0，versionCode 49。使用 release 构建，签名安装包命名为 `StillBrief-Shixu-2.19.0.apk`。

## 构建与签名

```sh
./gradlew testDebugUnitTest lintDebug assembleDebug assembleRelease
./gradlew connectedDebugAndroidTest
bash scripts/sign-release.sh /path/to/StillBrief-Shixu-2.19.0.apk
```

设置 JDK17、`ANDROID_HOME`，安装 Android SDK35 与 build-tools35.0.0。签名脚本默认使用本地 `.signing/`，也可用 `STILLBRIEF_SIGNING_DIR` 指定私有备份目录。

发布者需要备份整个 `.signing/`，其中包含 `release.jks`、`release-password.txt`、`legacy.keystore` 与 `release.lineage`。这些文件不进入Git，也不作为Release附件。后续版本必须沿用同一组签名材料。

2.0通过 Android 签名轮换从早期本地调试证书迁移到 StillBrief 正式证书：Android9及以上使用新证书，Android8沿用旧证书，以保留既有安装的升级链。使用其他签名（例如 Actions 自动生成的调试证书）安装的版本不在这条升级链内。签名方式依据 [Android apksigner](https://developer.android.com/tools/apksigner)。

小组件的设备测试需要通知读取权限。请用干净的 Android 模拟器运行，测试会临时授权并在结束后恢复。真机上没有授权时会跳过需要监听的用例。

## 发布

检查 APK 版本与签名、首次引导和覆盖升级后的配置、设置分组与分项保存、运行检查和测试消息、旧版未处理记录的保留、摘要与原文、静音和排除规则、临时等待到期、方案绑定和提醒渠道、底栏点按和拖动、系统关闭动画时的切页、单次与循环模式、轮次累计和每轮短句、暗屏常亮和退出后的亮度恢复，以及桌面小组件的连点、暂停与继续、换轮、撤销授权、分析与多实例同步。另外检查每日时段与手动专注相遇、暂停跨越截止时刻、跨午夜回顾、不同小组件独立改样式和恢复默认值。

验证紧急提醒初始关闭。用演示消息检查提前提醒、同轮去重、请求失败后保留原文、验证码和「我在等」优先级。再从摘要中分别对已提醒、未提醒的消息反馈，确认不同来源单独计数，取消建议不会写规则，群聊提及规则可以移除。

验证从合并版 2.18.0 覆盖升级、日历事件增删改和重复同步、配对、离线冲突与删除传播、日程左右拖动、双指缩放、自动启停与手动计时相遇、旧日程小组件操作过期、时序 JSON 迁移、独立循环下切换任务、联动暂停与结束、桌面任务快捷键。

扫码配对发布前，用隔离的测试服务验证桌面生成、刷新和关闭二维码，手机扫码后核对地址、同步计划，以及过期、重复兑换和证书不匹配时的处理。同时验证从电脑和手机发出配对链接，复制后关窗仍能使用，10 分钟后失效。扫码和链接只能成功一次。拒绝相机授权后仍可粘贴链接或导入配对文件。
