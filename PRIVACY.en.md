# Privacy ([中文](PRIVACY.md))

**The developers do not receive your plans, notifications or keys.** Planning data stays on the device by default. Timer linking does not send plans to AI providers.

Optional sync sends scheduled blocks for all dates, including project names, titles, identifiers and times, to your own server. It stores plans in SQLite. Running the optional OSS backup script also copies plan snapshots to your chosen bucket. The pairing file grants read and write access. The app encrypts the imported credentials. Disconnecting keeps both copies.

The app requests camera access only when scanning a pairing code. Frames are decoded locally and are never saved or uploaded. Copying a link puts the server address, one-time code and optional certificate fingerprint on your clipboard. Pairing reads the clipboard only when you select Paste pairing link. After you confirm the address, the new device exchanges the code for credentials with your server. The QR code and link share one invitation valid for 10 minutes.

**Focus handoff** is on by default after pairing. Your server stores the current session, project and slot identifiers, timer status, interval, time boundaries and acknowledgements. Each device builds its own time log from the shared intervals. It can retrieve the 120 most recent sessions closed in the last 30 days. You can turn handoff off in Settings. Desktop credentials use system encryption.

**Send summaries to desktop** is off by default on Android. If enabled, your server receives new summaries, timestamps and optional scheduling suggestions. Anyone with the pairing credentials can read them. A summary can include names, phone numbers or meeting details. This channel excludes raw notification fields, instant forwards and urgent alerts. StillBrief skips a summary if it detects a verification code in the summary or in any notification selected for it. Desktop clients retrieve up to 40 summaries from the past 24 hours. The server clears expired records on access. The desktop holds summary text in memory and saves read and alert markers locally. Turning off sharing on Android stops new uploads. Existing summaries expire on their original schedule.

Saving an item for later keeps it on that device. Once you confirm a plan, its title and times follow your schedule sync and calendar settings.

Calendar access lets StillBrief list writable calendars and update its own events. Event titles and times may be shared by the calendar account you select. Disconnecting leaves existing events in place. An .ics export is a separate copy.

Manual time logs, unscheduled tasks, next-step notes, reviews, priorities, baseline plans, budgets, templates and auto-start settings stay local. Manual JSON and CSV exports exclude API keys and notification text.

Here is where your data goes when using the app:

1. **On your device:**
   Your phone stores notification history, API keys, presets, widget assignments, reminder rules and watches. Rule previews run on your device.
2. **When AI analysis runs:**
   With AI analysis enabled, a round ending, ending focus early, a manual analysis, or retrying a failed analysis sends pending notification titles, text, source apps, timestamps and related metadata, along with the preferences you enter for AI filtering, directly from your phone to the AI provider you configured (e.g., OpenAI, Anthropic, DeepSeek, or your custom endpoint).
   Muted messages stay on the phone and are skipped during analysis. Collection exclusions keep matching new notifications out of the app.
3. **Where summaries go:**
   When you start a preset, it sets the destination for that session.
   - **On-device notifications:** The summary is displayed locally as a standard Android system notification.
   - **Feishu bot:** The summary is sent via Webhook to your configured Feishu group. **Keep in mind that anyone in that Feishu group will be able to read the summary**, so make sure you point the bot to a private, solo group.

4. **Instant verification codes:**
   When enabled with Feishu bot selected, verification codes and their notification source and text are sent directly to your configured Feishu group, without calling an AI provider. This also works outside focus sessions.

5. **Watches and original messages**
   Matches normally go into your summary. With **Alert immediately** on, the app name, title and matching notification text go straight to the destination for that session, without an AI request. In Feishu, everyone in the group can read the original text. Recognized verification codes use the separate setting above.

6. **What gets sent during a test?**
   Checking device status runs locally. Once you confirm a connection or full test, StillBrief sends a fictional meeting request to your selected AI service. Your notifications and filtering preferences stay out of the test. A full test sends the result to your selected destination. A Feishu-only test posts a test message to that group. StillBrief stores test times and results on your phone and keeps the latest Feishu test texts to recognize notifications from its own bot.

7. **Daily schedules and review cards**
   A saved daily window uses its own destination when it starts. Focus times and the review history are kept on the phone. Sharing creates a PNG with dates, hours and counts in the app cache. You choose the receiving app in Android’s share sheet.

8. **Urgent alerts**
   This is off by default. When enabled, a local check flags potentially urgent notifications during the countdown. Only those get a separate request to your chosen AI provider, with the notification, current time, next check time and a flag indicating a priority contact. The contact list stays on your phone. Confirmed alerts send the original app name, title and text to the phone or Feishu group chosen for the round. Everyone in the group can see that text.

9. **Message feedback**
   Your ratings stay on your phone and are deleted with the corresponding notifications. Suggestions are calculated locally. Only rules you save take effect. To remove a saved rule, go to **Settings → Message filters → My reminder rules**. Undoing a rating leaves saved rules in place.

**A quick heads-up:** Always use a trusted AI provider, and double-check the URL if you are routing requests through a custom or third-party proxy endpoint.
