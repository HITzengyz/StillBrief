# StillBrief · 息间

**Let AI triage your notifications, so you can actually stay in flow.**

When we're deep in code, reading a paper, or trying to finish a draft, we rarely check our phones because something urgent actually happened. We check *just in case*. And we all know how that ends: one glance at the lock screen turns into opening an app, scrolling a feed, and losing twenty minutes of focus.

**StillBrief** acts as a quiet buffer between your phone and your attention. **Your phone keeps catching notifications during focus sessions, AI reviews them in batches at an interval you set, and you get pinged when there's something worth checking.** If it's all noise, your phone stays silent.

Published builds · [Android 2.20.0](https://github.com/HITzengyz/StillBrief/releases/tag/v2.20.0) · [Windows and macOS 1.4.0](https://github.com/HITzengyz/StillBrief/releases/tag/desktop-v1.4.0) · [Android quick start](#quick-start) · [Self-hosting](#self-hosting) · [中文](README.md)

[Standalone Android app](https://github.com/HITzengyz/StillBrief/releases/tag/v2.13.1) for focus and notifications only.

## Plan and track your day

Drag across the left column to plan a block of work. Start the timer when you actually sit down. The right column shows how it went. In [Week view](docs/images/desktop-week.png) you can drag a block to another day. The [desktop app](desktop/) and web editor currently use Chinese labels and Beijing time.

![Planned and actual time in the desktop app, using sample entries](docs/images/desktop-day.png)

On Mac, open **设置 → 桌面小组件** in desktop version 1.4 or later. Pick **小号** for the timer or **中号** to see your next appointment too. Close the calendar window and use the controls right on your desktop. On Windows, the taskbar icon shows how far you are into the round.

<p><img src="docs/images/desktop-card.png" width="572" alt="Mac desktop cards with a timer and an upcoming meeting"></p>

## Self-hosting

Both apps work locally. To share plans, run one [sync service](sync-server/) per person. Unzip `StillBrief-Sync-2.21.0.zip` and open `StillBrief-Sync/` or use `sync-server/` from this repository. With Docker Compose v2 installed, run `cp .env.example .env` once for a fresh install. Keep your data directory and configuration when upgrading.

| Setup | Edit `.env` | Start |
| --- | --- | --- |
| Domain and web editor | Point your domain to the server and set `PLAN_DOMAIN` to the hostname. Free TCP ports 80 and 443. | `docker compose up -d` |
| Public IPv4, native clients only | Set `STILLBRIEF_IP` to your public IPv4 address and allow TCP `STILLBRIEF_PORT` (default 8443). | `docker compose -f compose.ip.yaml up -d` |

Transfer `data/StillBrief-pair.json` privately to your computer. This file grants read and write access. With a domain you can also sign in at your HTTPS address using `data/token` and download the file via **手机配对**.

On the first computer, select **设置 → 导入配对文件**. Then choose **设置 → 添加设备 → 复制配对链接**. Send the link to your other device, open it, check the server address and choose **Start sync**. If your chat app treats the link as text, copy it and choose **Settings → Calendar and sync → Paste pairing link** on Android or **设置 → 粘贴配对链接** on desktop. You can also scan the QR code.

Pairing links require desktop 1.2.0+ or Android 2.19.0+, with sync server 2.19.0+. The QR code and link share one invitation. It lasts **10 minutes from creation** and works once. After copying you can close the window. Generate a fresh invitation for each additional device. Expiration does not affect existing connections.

Schedule a meeting on the computer, move it on your phone, then check the updated time on the computer. If both devices changed the same day, choose which day's plan to keep.

Plans sync in both directions. Back up the entire data directory and configuration before updating the service. Keep the same endpoint, token and certificate to preserve existing pairings. See the [deployment guide in Chinese](sync-server/README.md) for systemd, reverse proxy setup and migration.

### Pick up where you left off

For these features, update the sync service to 2.21.0 first, then install Android 2.21.0 and desktop 1.5.0. Start a 35-minute session on your phone and check the time left on your computer. You can pause on one and resume on the other. Both devices record the same intervals. Turn off **跨端专注接力** on desktop if you only want the calendar.

To get summaries on your computer, enable **Settings → Calendar and sync → Send summaries to desktop** on Android. Click the bell in the desktop footer to catch up on the past 24 hours. You can switch off **新摘要弹出提醒** to read them on your own time. Your existing phone or Feishu reminders still work.

If a message says “Lab meeting tomorrow at 3, bring the results,” use **转为日程** to check the date and save the meeting. No end time? The editor suggests 30 minutes. Keep the prep task in **待安排** until you know when to do it. It stays on that device until you schedule it.

If a task runs into the next one, preview a later start for flexible work. Fixed meetings stay put. Leave yourself a note about where to resume and check the daily review for work you tend to underestimate.

## Android calendar

Select **Choose a calendar** to mirror your plans to Android. Make edits on the phone or the web, as calendar changes do not sync back. For a one-time copy, export a single day from **Today → Day plan → •••**, or export all plans from **Calendar and sync**.

## Draw your day

On **Today → Day plan**, hold 9:00 on the left and drag to 11:00. Release to choose a project. Hold the middle of a block to move it or either edge to resize it in 15-minute steps. Pinch to zoom. Use + or Edit block for exact times.

The right column shows actual work. If you sit down at 9:20, tap Start in **Shixu · Agenda** at 9:20. Pauses leave gaps. Drag on the right to log time you missed. Each column has its own total.

To let scheduled blocks run on their own, enable **Settings → Focus and background → Start scheduled tasks automatically**. This applies to future blocks. Busy slots are skipped, even if your current timer is paused. Turning this off leaves any active timer under manual control.

Use the ••• menu to copy yesterday, save or reuse a template, or review your original plan once you start working. Switch to Budgets to allocate time without assigning it a slot.

<p><img src="docs/images/shixu-agenda.png" width="300" alt="Planned and actual work, shown in an Android emulator with sample entries"></p>

In this example, the first writing block was planned for 8:30. The actual work started at 8:45, followed by a sketching break.

## Notification checks

Tap **Start loop** once in the morning to check notifications every 35 minutes, for example. Start a project to track time spent on it. When you switch projects, your next notification check stays on schedule. If your workday has regular hours, you can set a daily schedule on the Focus tab.

To run checks only while working on a task, turn on **Settings → Focus and background → Link focus to tasks**. The next task starts a loop if Focus is idle. Pausing or resuming either timer affects both. Ending the task wraps up the current round. Tap a project name to choose a different interval or skip checks for that project. Existing manual and scheduled sessions stay independent. Turning off linking leaves both timers running separately.

- **Time budget** — Adjust the plan for the day. Choose Done when you finish work early to add unused minutes to free time. End just logs the time. Check weekly targets from Today.
- **Home screen** — Add the Shixu · Task timer widget. Pick three projects in the widget settings. The widget shows time spent on the active project that day.
- **Moving your records** — End any active tasks in both apps first. Export JSON from Shixu and use **Settings → Planner backups → Import Shixu JSON** before logging new tasks. Dates already recorded on this phone are kept. This is a one-time transfer.

<p>
  <img src="docs/images/shixu-today.png" width="236" alt="Project tracking with a separate notification schedule">
  <img src="docs/images/shixu-focus.png" width="236" alt="Focus and task timers side by side">
  <img src="docs/images/shixu-settings.png" width="236" alt="Link focus to tasks and import Shixu records">
</p>

## How it works in practice

You don't need to change how people reach you. Texts, missed calls, emails, WeChat, Slack, or whatever else lands in your Android notification shade during a focus session gets quietly collected in the background:

### One brief instead of twenty pings

Say you lock in for a 35-minute session. During that time, you get a dozen casual group chat messages, a routine system status update, and a colleague asking to confirm a meeting time. The reminder you're looking for is: *"Alex asks to confirm tomorrow afternoon's meeting time."* If nothing worth checking came in, you get nothing at all.

<p><img src="docs/images/notification-triage.jpg" width="800" alt="Illustrated example: group chatter and system status are filtered, leaving a meeting reminder; noise-only rounds stay silent"></p>

*Illustrated scenario with sample messages. Labels are in Chinese.*

**The same example in the app.** These are actual Android emulator screenshots, using demo notifications and fixed model responses.

<p>
  <img src="docs/images/runtime/collected-messages.png" width="240" alt="Original demo notifications">
  <img src="docs/images/runtime/summary-result.png" width="240" alt="Meeting summary in the app">
  <img src="docs/images/runtime/noise-only.png" width="240" alt="Noise-only round: no reminder sent">
</p>

The first screen shows the messages as they arrived. The second shows the one meeting request worth keeping. In the third, StillBrief reviewed 24 notifications and stayed quiet.

### Keep the phone out of reach

Pair StillBrief with Android's Do Not Disturb so only its summaries can break through. Or better yet, leave your phone across the room and route summaries to **Feishu** on your desktop.

<p><img src="docs/images/reminder-destinations.jpg" width="800" alt="Two alternative destinations: on-device reminders through DND, or summaries in desktop Feishu"></p>

*Choose on-device notifications or a Feishu bot to suit your workspace.*

<p>
  <img src="docs/images/runtime/local-summary.png" width="240" alt="Actual Android summary banner">
  <img src="docs/images/runtime/reminder-options.png" width="240" alt="On-device notification and Feishu bot options">
  <img src="docs/images/runtime/local-reminder-settings.png" width="240" alt="On-device reminder settings and test notification">
</p>

Here’s a summary on Android, followed by the Feishu and on-device delivery settings.

A mockup of the same summary arriving in desktop Feishu:

<p><img src="docs/images/feishu-example.jpg" width="800" alt="Mock Feishu conversation with the sample meeting summary"></p>

### Match your workflow

Run a **Single** timer when you just need to get through one paper or task, or put it on **Loop** for all-day deep work with automatic check-ins every 30 or 45 minutes.

<p>
  <img src="docs/images/runtime/mode-single.png" width="280" alt="Single mode, 35 minutes">
  <img src="docs/images/runtime/mode-loop.png" width="280" alt="Loop mode after entering the next round">
</p>

*Left: a 35-minute Single session ready to start. Right: Loop has entered its next 35-minute round.*

### Bring your own key

Plug in your own OpenAI, Anthropic, or DeepSeek API key. Requests go straight to the endpoint you configure; you choose the model and pay your provider for API usage.

<p>
  <img src="docs/images/runtime/ai-providers.png" width="280" alt="Actual provider menu: DeepSeek, OpenAI, Anthropic">
</p>

*Actual app screen: choose a provider, then enter its API key.*


## Quick start

Install `StillBrief-Shixu-2.21.0.apk` on Android 8.0 or later. [Published builds](https://github.com/HITzengyz/StillBrief/releases) are also available. The Focus screen walks you through three steps on first launch. Tap × to skip and pick up later in **Settings**.

To switch to English, look for **语言 / Language** under **通用** near the bottom of Settings. The screenshots here show the Chinese interface.

### 1. Let StillBrief read notifications

Tap **Allow notification access** and turn on StillBrief in the Android list. Leave your chat, text and email notifications enabled so they still reach the notification shade.

If you often lock your phone while working, check **Settings → Background access**. Follow the prompts for auto-start, battery use and exact alarms.

### 2. Connect your AI provider

Tap **Set up AI summaries**, pick a provider and paste in your API key. The default model and endpoint are a good starting point. Tap **Test connection** to try the key, then **Save and enable**.

Skipped setup? Save the key in **Settings → AI service**, then switch on **AI analysis** in Settings. StillBrief remembers each provider’s key, model and endpoint separately.

<p>
  <img src="docs/images/settings.png" width="270" alt="Settings overview and status check">
  <img src="docs/images/ai-settings.png" width="270" alt="AI provider, key, model and connection test">
</p>

### 3. Try a reminder

Tap **Try a reminder** or go to **Settings → Reminder destination**. Start with **On-device notification**. Grant permission, then tap **Send a test notification**. Prefer your desktop? [Set up Feishu](#getting-summaries-on-your-desktop).

Go to **Settings → Do Not Disturb** and open your phone’s Do Not Disturb settings. Allow just StillBrief through. You can also remove call and text exceptions if you’d like to check those during breaks. Leave Do Not Disturb on and send another test from StillBrief.

<p><img src="docs/images/local-reminders.png" width="270" alt="Send a test notification and open system Do Not Disturb settings"></p>

### 4. Set a timer and put your phone down

On the **Focus** tab, tap the timer, then drag the dial or tap a preset (**15, 25, 35, 45, or 60 minutes**—or tap the center digits to type a custom time).

Choose **Single** or **Auto-repeat** at the top right of the Focus tab, then hit **Start focus**. You can switch modes mid-session without resetting the remaining time:

| Mode | What happens when time's up | Best for |
| --- | --- | --- |
| **Single** | Stops the timer and summarizes the round | Reading a paper, finishing a specific ticket |
| **Loop** | Starts the next round immediately while analyzing the previous one in the background | Full-day work sessions with periodic check-ins |

Start a 35-minute loop at 9:00. At 10:10, the timer reads **Round 3 · 2 done**. Quiet rounds count, too. Pausing, changing the remaining time or checking messages early leaves the count alone. End the session and the next one starts at round 1.

Tap the mode menu and choose **Repeat until** to stop after a number of rounds (including the current one) or at a specific time. If you pick noon, the final check runs at noon even if that round is only five minutes long. Pausing the timer keeps that deadline in place.

For a regular writing slot, choose **Set a daily schedule** and save a 9 am to noon preset. Save a second one for afternoons. A scheduled start skips an active or paused session. Tap the pencil in **Presets** to change a window or switch it off.

The dial shows when the next check is due. Open **Round details** to check messages or finish early.

Under the timer, you’ll see a [little note](docs/round-notes.md). Four rounds out of five draw from 300 pickup phrases used by Starbucks in China. The fifth brings a line of poetry, a wish or a note from StillBrief. You’ll see each pickup phrase once before the set reshuffles.

<p>
  <img src="docs/images/focus.png" width="280" alt="Choose Single or Loop on the focus screen">
  <img src="docs/images/duration.png" width="280" alt="Circular duration selector and minute presets">
</p>

### How many reminders came through?

Tap **Today** under the dial to see focus time, completed rounds, notifications collected and reminders sent. Pauses are excluded. An early stop counts toward focus time only. Browse the past 30 days or share a card with the date and totals. Message text stays off the card.

<p>
  <img src="docs/images/runtime/still-daily-en.png" width="260" alt="A daily 9 am to noon preset">
  <img src="docs/images/runtime/still-review-en.png" width="260" alt="Sample review with 116 notifications and two reminders">
</p>

### Waiting for one particular message?

If a meeting might move, tap **Watch** on the Focus tab. Choose the app, enter the exact notification title (for example, “Alex”), then add keywords like “meeting, time”. Any one of them will do. You can also long-press a past notification and choose **Watch for messages like this** to fill in the app and title.

By default, matches go into the next summary. Turn on **Alert immediately** to send the original text straight to the phone or Feishu destination for that session. The timer keeps running and the message stays out of the next summary. You can watch for one thing at a time, until the round ends, until midnight or until a time you pick today. Watches run only during a focus session, including while the timer is paused.

<p><img src="docs/images/runtime/watch-en.png" width="270" alt="A watch for a meeting change in WeChat with an immediate alert"></p>

### What if a message can’t wait?

It’s 15:05 and your next check is at 15:35. Your advisor asks for a draft by 15:20. You’d want to see that one early.

Go to **Settings → Urgent alerts** and turn on **Allow early alerts**. StillBrief looks for deadlines and urgent wording on your phone. Only likely candidates get a separate AI check. If the request can’t wait, the original text goes to this round’s phone or Feishu destination. The timer keeps running and the same message stays out of the next brief.

Add a name as it appears in notifications to **Priority contacts** for a closer look at requests from that person. Casual chats can still wait. Urgent alerts are off by default and may cost extra API calls. Checks pause with the timer. If the AI is unreachable, the message stays in the regular round.

<p>
  <img src="docs/images/runtime/still-urgent-en.png" width="260" alt="Urgent alerts and priority contacts">
  <img src="docs/images/runtime/still-summary-en.png" width="260" alt="Sample chat about an urgent visit followed by a regular meeting brief">
</p>

### Why didn’t I get a summary?

Start on the Focus tab. If a check is waiting for a connection, analysis failed, delivery is uncertain or the listener disconnected, tap the status for details. A quiet round won’t clear an earlier problem.

In **Notifications → Summaries**, tap **Related** to see the originals and expand the rest of the round. Consecutive quiet checks are grouped together. If delivery is uncertain, look in the Feishu group before retrying. **Mark reviewed** removes the warning and keeps the record.

Refresh reloads the current tab and scrolls to the top without resending messages. Settings shows the latest test results separately from older summaries that still need attention. Tap **View summaries** to retry a failed batch or mark it reviewed.

In **Settings → Check status**, tap **Check again** to refresh the device checks. To try the whole route, tap **Run a full test**. Once you confirm, StillBrief sends a fictional meeting request to your chosen AI service and delivers the result to your phone or Feishu group. Your current round stays untouched. Your provider may charge for the test.

<p><img src="docs/images/diagnostics.png" width="270" alt="Sample connection failure and a shortcut to the AI service settings"></p>

### Do summaries arrive late when your phone locks?

With your phone on your desk, tap **Start dimmed**. If the timer is already running, tap **Dim screen** to keep going. StillBrief stays in the foreground at low brightness, which can help if your phone pauses network access when it sleeps.

The timer, round count and note move together once a minute to reduce screen wear. Tap the screen and choose **Go black** to hide everything. Tap again to check the time. **Exit dim view** restores your usual brightness and leaves the timer running.

In **Settings → Dim focus**, you can start with a black screen or turn off the short notes between rounds.

Your phone stays unlocked and uses more power than it would with the screen off. Locking your phone or switching apps exits this view. **Auto-repeat** keeps it across rounds. **Single** lets the screen sleep once the summary finishes, allowing up to three extra minutes.

## Control focus from your home screen

Tap **Presets** below the dial to save a duration, mode and destination together. Try 25 minutes of reading with one reminder on your phone, or 45-minute rounds of writing with updates in Feishu. Starting a preset leaves your regular timer settings alone.

Under **Presets → Home screen widgets**, you can assign a different preset to each widget or to each of the three Quick focus buttons. All widgets still control one shared session.

<p><img src="docs/images/runtime/focus-presets-en.png" width="270" alt="Reading and Writing assigned to separate widgets"></p>

On Android 2.20 or later, go to **Settings → Home screen widgets**, choose a preview size and tap **Add to home screen**. If your launcher doesn’t show a prompt, long-press an empty spot on the home screen and find **StillBrief** in the widget picker.

The **4×2 Today & focus** widget shows your current task and what’s next. Tap the schedule to open Today. Use the buttons to start, pause, resume or end focus, or analyze pending notifications.

<p>
  <img src="docs/images/widget-today-light.png" width="320" alt="Today and focus with a meeting scheduled for 15:00">
  <img src="docs/images/widget-today-indigo.png" width="320" alt="Dark blue widget with 18 minutes and 42 seconds left">
</p>

Under **Settings → Home screen widgets**, choose **Minimal**, **Progress** or **Info** to see the round number and last outcome. Preview a translucent, solid blue or clear background, or follow the app theme. Each widget can have its own look.

**2×1 Compact focus** shows the time left in the round, ticking down in seconds (for example, **34:59**). **Start** uses your saved duration and mode. While running, **End** stops the round and loop, then analyzes pending messages. When paused, the button becomes **Resume**. Tap the time to adjust the duration in the app.

<p>
  <img src="docs/images/widget-compact-light.png" width="220" alt="2×1 Compact focus in light and dark">
  <img src="docs/images/widget-compact-dark.png" width="220" alt="2×1 Compact focus in light and dark">
</p>

**2×1 Quick focus** starts with **25, 35, and 45** minute buttons that use your default mode. Assign a preset and its name replaces the number. You can pause and resume right from the widget.

The 4×2 Today & focus widget, 4×1 bar, 2×2 tile and 2×1 Compact focus show the same remaining time. The digits hold when paused and start counting down again with each new round. The 2×1 Quick focus widget shows the scheduled check time, such as **Check 11:35**.

Buttons work directly, without a confirmation dialog or opening the app:

- **Analyze** reviews pending messages from this round while the timer and loop keep going.
- **End** ends this round, analyzes the remaining messages, and stops the loop.
- When idle, tap **Start**; when paused, tap **Resume**. Tap the time to open Focus and change the duration or mode.

With a countdown or progress bar on your home screen, a silent “Focus timer running” notification stays visible during the session. It disappears when you pause or end the timer.

**Analyze** dims when there’s nothing pending or a check is already in progress. If you accidentally double-tap **Start**, the second tap won’t pause or end your session.

If you see **No access**, tap **Grant** to enable notification access in Android settings. Losing access during a session leaves the timer running. You can still pause, resume, or end it. **Auto-retry** means StillBrief will try again. Tap the status for details.

<p><img src="docs/images/widgets.png" width="360" alt="Actual 4×1 and 2×2 Android widget controls with demonstration data"></p>

*Actual controls rendered in an Android widget host with demonstration state.*

## Tweaking it to your taste

**Light, dark, or automatic**
Choose **Light**, **Dark**, or **System default** under **Settings → Appearance**. The default follows your phone, including its scheduled dark theme. Widget panels set to **App theme** follow it too. Switching appearance keeps your timer and unsaved settings intact.

### Which messages should make the cut?

In **Settings → Message filters**, choose **More** or **Less** for group chats and for email and texts. Waiting for the date of your next lab meeting? Add that as a preference and tap **Save preferences**. Identified direct messages and missed calls are kept by default.

Did the lab’s coffee order make it into your brief again? Tap **Feedback** under that round in **Notifications → Summaries**. Pick the message and choose **I don’t need this**. If a request went missing, look under **Left out** and tap **This matters to me**.

Give three different messages in the same conversation the same rating in a row and StillBrief will suggest a rule. For a chatty group, try **Group mentions only**. Enter your nickname and check the preview before saving. It keeps mentions of you and everyone that are visible in the notification. You can revisit a message to undo your rating.

<p>
  <img src="docs/images/runtime/still-pick-en.png" width="260" alt="Choose a message from the brief or one that was left out">
  <img src="docs/images/runtime/still-offer-en.png" width="260" alt="Preview a rule for group mentions before saving">
</p>

Long-press a notification to **Always include in summaries**, **Mute for today**, or **Mute in summaries** until you remove the rule. You can preview matches against up to 100 recent notifications before saving. Muted originals stay on your phone. Remove a rule under **Settings → Message filters → My reminder rules**.

For repetitive Wi-Fi alerts, tap **⋮ → Stop collecting…** next to the original notification. Exclude matching text, a channel or an entire app. Exclusions take effect immediately, before collection. Tap **Collect again** in **Message filters** to undo one.

<p><img src="docs/images/message-filters.png" width="270" alt="Always keep, AI filtering preferences and immediate exclusions"></p>

### Getting summaries on your desktop

In a private Feishu group, open **Group settings → Group bots → Add custom bot** and copy the webhook. Pick **Feishu bot** in **Settings → Reminder destination** and paste the address. If you enabled signature verification, add the signing secret on the same screen. Tap **Send test message**, check your desktop and hit **Save**.

**Need a code right away?** Once you save Feishu as your destination, **Forward codes instantly** appears in Settings. If enabled, clearly marked verification codes go straight to the group, even outside a focus session. Switching to on-device notifications pauses forwarding.

A preset that uses on-device reminders pauses code forwarding for that session. A watch cannot turn code forwarding on.

**Pausing or checking in early**

- **Pause timer:** Stepping away for coffee? Pause the clock while StillBrief keeps catching notifications for the current round.
- **End and analyze:** Wrap up early, get your summary, and stop the loop.
- **Analyze now:** Need to check if an expected message arrived without breaking your timer? Run a quick mid-round summary while the countdown keeps rolling.

If the AI request times out or loses its connection, StillBrief keeps that round and tries again when connected, up to three times. In Loop mode, the next round keeps counting down.

## Feedback & building from source

Found a case where the AI missed an urgent text or flagged spam as important? Open an [Issue](https://github.com/HITzengyz/StillBrief/issues)—real-world edge cases help a ton with tuning, and feature ideas are always welcome.

<details>
<summary>Build from source</summary>

Requires JDK 17 and Android SDK 35:

```sh
export JAVA_HOME=/path/to/jdk-17
export ANDROID_HOME=/path/to/android-sdk
./gradlew testDebugUnitTest lintDebug assembleDebug
# With a device or emulator connected
./gradlew connectedDebugAndroidTest
```

The debug APK lands in `app/build/outputs/apk/debug/app-debug.apk`. Check [release signing](docs/releasing.md) for production builds.

</details>

[Privacy](PRIVACY.en.md) · [MIT License](LICENSE) · [Third-party notices](THIRD_PARTY_NOTICES)
