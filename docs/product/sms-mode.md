# SMS mode and the new first run (1.1.0)

**Since 1.2.0 (2026-12-16) the free plan takes the free week's place** (50¢ of AI a week, no end date). It starts silently at the same point, and "After the free week" below no longer applies.

Agreed with the owner on 2026-12-04. Branch `sms-mode`. One release; other Play updates pause while its SMS-permission review runs.

**Goal:** a new user sees their own texts translated within seconds of opening the app. Nothing else matters as much. We accept later friction (missed RCS texts, a multi-step switch to RCS) in exchange.

## Two modes

| | SMS mode (new default for new users) | RCS mode (today's app) |
|---|---|---|
| Who is the default SMS app | Transmit (`RoleManager.ROLE_SMS`) | Google Messages |
| Data source | Android Telephony provider: `content://sms`, `content://mms` | Google Messages for Web bridge (`gm/`, `gm_*` tables) |
| Sends | `SmsManager` SMS/MMS | GM bridge |
| Sign-in | None | Google sign-in + emoji (QR fallback) |

**Every feature must work in both modes**, and in demo mode. A feature that can't exist in SMS mode (photomoji, anything RCS-only) is hidden there, never broken.

**Mode rules, in order:**
1. Transmit holds the SMS role → SMS mode.
2. Else a Google Messages session is paired → RCS mode. Leaving SMS mode (stored SMS), the session must actually connect first: a stored pairing that turns out to have expired leaves the user on Connect Google Messages, never in RCS mode's Disconnected inbox (owner, 2026-12-05). The stored mode becomes RCS only once the link is connected.
3. Else the stored mode is SMS (the user gave the role away) → show **Connect Google Messages** (see "Switching to RCS" below).
4. Else the stored mode is RCS, though no longer paired (logged out, unpaired, or the session ended) → stay in RCS mode: today's inbox with its Pair banner, exactly as before SMS mode existed. Existing users are unaffected; they never see onboarding or Connect Google Messages.
5. Else (nothing stored: a new install, or one that never got past pairing) → onboarding.

Persist the mode (`NONE` / `SMS` / `RCS`). The UI switches at runtime without a restart, no stale view models, and the GM foreground service and boot receiver run only in RCS mode.

**Existing users are unaffected.** Anyone who has paired before (an existing GM session, or onboarding finished in an earlier version) stays in RCS mode: no new screens, banners, prompts or behavior changes. Installs that never got past pairing get the new onboarding on their next open (their languages are kept).

## New first run

1. **Languages.** Unchanged.
2. **Make Transmit your texting app** (copy in `copy-review.md`; the button and the note owner-approved 2026-12-05):
   - Heading: "Make Transmit your texting app"
   - One line: "See your texts in {practice language} right away."
   - Primary button "Continue with SMS": opens the system role dialog (`createRequestRoleIntent(ROLE_SMS)`). If Android stops showing the dialog after repeated denials, open the default-apps settings instead.
   - No note under the button (owner, 2026-12-05): the privacy policy, linked from the store listing and Settings, has the disclosure. Onboarding copy never mentions AI. After a refusal, a "Choose in Settings" link opens Default apps.
   - Secondary text button "Use RCS with Google Messages instead": the existing Pair step (Google sign-in → emoji). Back from it returns here.
   - Warm Play Integrity on this screen, as the Pair step does today.
   - Keep the demo long-press on the heading.
3. **Role granted → straight to the inbox.** The free week starts silently (same as today after pairing). Only a failure shows the existing failure step. Nothing else in between: no contacts or notification prompts (the SMS role grants both automatically).

**Analytics:**
- `paired` fires when an SMS-mode user reaches the inbox, with param `mode=sms`. RCS pairing keeps `paired` with `mode=rcs`. It's a Google Ads conversion, so keep the name.
- Add user property `mode`.
- New events: `sms_role_requested`, `sms_role_granted`, `sms_role_denied`, `sms_role_lost`, `rcs_banner_tapped`, `rcs_setup_opened_messages`, `rcs_setup_returned`.

## Inbox in SMS mode

- **Banner at the top:** "You will miss RCS group chats until you set up RCS" (owner, 2026-12-05; also Settings' Turn on RCS subtitle). Tapping it opens **Turn on RCS**. Keep it simple: one sentence, tappable; it may wrap to two lines (owner, 2026-12-05).
- **History:** Google Messages mirrors 1:1 RCS history into `content://mms` as `ct_t=text/plain` rows (verified on a Pixel, Android 17). Show those as ordinary messages, so the inbox isn't empty. On Android 17 the role holder can read restricted (E2EE) rows.

## Switching to RCS

**Turn on RCS** (from the banner or Settings). Draft copy:
- Heading "Turn on RCS"
- Steps: "1. Open Messages" / "2. Set Messages as your default SMS app" / "3. Come back to Transmit"
- Button "Open Messages" launches Google Messages, which asks to become the default.
- "Not now" returns to the inbox.
- If Google Messages isn't installed, the button reads "Get Google Messages" and opens its Play listing.

An app can't hand the role back itself. The user does it in Google Messages or in Settings.

**Resilience:** detect role loss with a manifest receiver for `Telephony.Sms.Intents.ACTION_DEFAULT_SMS_PACKAGE_CHANGED`, and check `RoleManager.isRoleHeld` on every resume and cold start. The user may switch and come back minutes or days later, or switch by accident (Google Messages nags whenever it's opened). Whenever the stored mode is SMS and the role is gone, every app open shows **Connect Google Messages**:
- The current Pair layout with its own body, "Connect Transmit to Google Messages to get all your texts, including RCS." (RCS mode's Pair screen keeps its copy), then "Sign in to the Google account that Google Messages uses" (owner, 2026-12-05; onboarding's Pair step shares the string) / "Tap the matching emoji in Google Messages" / "Come back to Transmit", with button "Connect" opening the existing Google sign-in pairing. If an old GM session is still valid, reconnect without asking ("Connecting to Google Messages…" shows meanwhile).
- Secondary: "Keep using SMS in Transmit" requests the role again (back to SMS mode).
- No third option: without the role or a pairing there is no data source.

**On pairing:**
- The mode becomes RCS, the banner disappears, and the inbox comes from GM.
- Per-chat settings, drafts and chat names carry over by matching participants' phone numbers (best effort). Translations are reused by text hash already.

SMS mode stops cleanly when the role is lost: no provider writes, and no notifications for SMS (Google Messages owns them now).

## After the free week (SMS mode)

Texting keeps working with translation off: reading, sending, notifications, everything. Plans prompts and banners may appear, but they never block the inbox or a chat. RCS mode keeps today's behavior.

## Translation (both modes, demo too)

- **Chat:** translate **all visible messages, bottom (newest) first**, and keep going as the user scrolls back. This replaces the newest-4 rule (`backfillCount`): remove the setting, and the shimmer ("expected") follows the same visibility rule.
- **Inbox:** translate the previews of visible chats in list order, top first, continuing as the user scrolls. In RCS mode, avoid making the phone refresh every thread just for a preview where possible.
- **One scheduler in `TranslationManager`:**
  - a priority queue: open chat's visible messages > inbox's visible previews > anything else
  - dedupe by `msgKey|lang`
  - re-prioritize when visibility changes, and drop queued (not in-flight) items when a screen leaves
  - 2–3 concurrent workers
- Cost is not a concern; showing value is.
- Keep existing rules (e.g. verification codes are skipped automatically).

## SMS mode: default-SMS-app duties

**Start from the Nov 14–16 build** (`git show 7f94b97:app/src/main/java/app/transmit/telephony/…`, about 2.2k lines): receivers, the PDU codec, MmsStore/Downloader, Subscriptions and Sender, reshaped as `Inbox`/`Outbox`/`Link` implementations beside `gm/`.

**Required:**
- **Receiving and sending:**
  - `SMS_DELIVER` receiver writes to the provider first, always, before any translation or UI work.
  - `WAP_PUSH_DELIVER` + MMS download/acknowledge, via `SmsManager.downloadMultimediaMessage` / `sendMultimediaMessage` with carrier config limits.
  - SMS send (multipart), MMS send (images), group MMS.
  - Sent status, plus recovery of messages stuck in outbox/failed (retry UI). No delivery reports and no setting for them (owner, 2026-12-05).
- **Intents the role requires:** `RESPOND_VIA_MESSAGE` service; `SENDTO`/`VIEW` `sms:`/`smsto:`/`mms:` intents open the right chat.
- **Dual SIM:** `sub_id` and the SIM label.
- **Contacts:** names and photos via PhoneLookup (the role grants contacts).
- **Blocked numbers:** honor `BlockedNumberContract` (the platform drops blocked SMS; also hide blocked threads).
- **Emergency:** texts to emergency numbers are never gated by the paywall, translation or anything else.
- **Notifications:** the existing Notifier (MessagingStyle, inline reply, mark read) and reaction notifications.
- **Reactions:** iPhone/Google tapback texts ("Loved “…”", "👍 to “…”") show as reactions; reacting sends tapback text (see `messaging/Reactions` and the old build).
- **Everything else in parity:** inbox, chat, media viewing, new chat, share sheet, Direct Share shortcuts, delete chat, archive (Transmit-local where SMS has none), drafts, search, per-chat settings, chat names, verification-code handling.

## Play and compliance

**Manifest:**
- Add SEND_SMS, RECEIVE_SMS, READ_SMS, RECEIVE_MMS, RECEIVE_WAP_PUSH and READ_PHONE_STATE (dual SIM). READ_CONTACTS and POST_NOTIFICATIONS are already there or added.
- No READ_PHONE_NUMBERS: the owner asked for it (2026-12-05) to read the user's own number, but the SMS role doesn't grant it (checked on the emulator), so it was dropped. The default SMS app reads its own number with `getLine1Number` without it.
- **No call-log permissions.**
- Never request any SMS permission at runtime: the role grants them.

**Docs to update:**
- Permissions Declaration Form text plus a demo video (the role prompt, then translated texts).
- Data safety ("Messages > SMS or MMS").
- Privacy policy (the Worker).
- Store listing (must describe the SMS function).
- App access text (reviewers can now use the SMS path).
- `launch-checklist.md`.

## Testing

**No spare phone.** Build and test on the emulator (`emulator-5554`):
- `adb emu sms send <number> "<text>"` for incoming texts.
- A second emulator for two-way SMS.
- Role switching through Settings → Default apps.

A real-phone session uses the `smstest` build ("Transmit Test"), which installs beside the Play copy: `docs/product/sms-phone-test.md`.

Agents **never** touch the physical phones. Always set `ANDROID_SERIAL=emulator-5554` or `adb -s emulator-5554` (a bare `installDebug` installs on every device). A final real-phone check of SMS mode needs the owner's explicit OK at that time, because it changes their default SMS app.

## Progress

Agents append short notes here: what's done, what's next, gotchas.

### Phase 1 (seam), 2026-12-04

Done, with no visible change in RCS mode or the demo (commits `e411f5a`..`d5c8beb`):
- **Interfaces** (`messaging/Inbox.kt`, `messaging/Transport.kt`): `Transport` = `Inbox` + `Outbox` + `Link` + `capabilities`.
  - `Inbox` gained `threadIdFor`, `unreadIncoming`, `unreadThreadIds`, `download` (MMS) and `simLabel`.
  - `Outbox` returns `SendResult`, and `replyTo` is a message key.
  - `Link.connection` is a neutral `LinkState`. `Capabilities` flags what differs (native reactions, photomoji, replies, the phone's archive, MMS download, new chats, double alerts).
  - Errors: `TransportException`, plus the `TransportUnavailable` marker (shown as is).
  - `TransportEvents` (incoming, reacted, read elsewhere, send failed) is implemented once in `AppContainer`. Every transport calls it.
- **Google Messages**: `gm/GmInbox.kt`, `GmSender.kt` (moved from `messaging/`) and `GmTransport.kt`. The "g" key prefix lives only in `GmMapping.key`/`messageId`. `BridgeState` stays GM-internal: the pairing screen, `BridgeService`, onboarding's Pair step and Settings' Google Messages row.
- **Modes** (`transport/Modes.kt`, `ModeResolver.kt`):
  - `TransportMode` is stored in SharedPreferences (`transport`/`mode`).
  - `container.modes.state` is an `AppMode`: SMS, RCS, CONNECT_GOOGLE_MESSAGES or ONBOARDING.
  - It's re-decided on resume, at cold start, on pairing changes and by `DefaultSmsAppReceiver`.
  - Migration runs once: paired or onboarded means RCS, else NONE. Tests: `transport/ModeResolverTest`.
- **Live workspace** (`transport/LiveWorkspace.kt`): read `container.live.current` or `.workspace`, and never keep one. The notifier, share targets, notification actions, the incoming worker, New chat, Share and MainActivity go through it.
  - Each transport has its own `Workspace` (policy, translations) on the app database.
  - On a switch, notifications are cleared, MainActivity restarts at the inbox (only if the inbox is on the back stack), and `GmBridge.disconnect()` runs in SMS mode. `BridgeService` never runs in SMS mode.
- **SMS slot**: `sms/SmsTransport.kt` is a documented stub. `AppContainer.live`'s `makeSms` builds it lazily. Replace the stub with `SmsInbox`/`SmsSender` bundled like `GmTransport`, and pass `events`.

Gotchas for the next agents:
- **Rules:** a stored RCS mode without a pairing stays RCS (the inbox offers pairing, as today), so existing users are unaffected. "Else onboarding" (now rule 5; rule 4 spells out the RCS case) applies only to NONE.
- **Routing:** MainActivity's start route still uses `settings.onboarded`. The new first run should route on `container.modes.state`. CONNECT_GOOGLE_MESSAGES falls back to the RCS inbox with its Pair banner for now. Granting the role switches the workspace mid-onboarding, so onboarding has to handle that.
- **Analytics:** no `sms_role_*` events fire yet. `ModeResolver` only decides.
- **Settings in SMS mode:** after `disconnect()`, `BridgeState` reads Connecting (there's no idle state), so Settings' Google Messages row would say "Connecting…": hide it. Pairing there would connect GM while the role keeps SMS mode: don't offer it.
- **SMS → RCS:** the GM catch-up after reconnecting may notify texts from the SMS stretch that the phone still has as unread.
- **Ids and keys:** thread ids don't collide (GM's are ≥ 10^10). SMS keys must not start with "g": `deleteOrphanPlaceholderTranslations` is GM-only. Per-chat settings and drafts are keyed by thread id, so carrying them over by phone number is still to do.
- **Role:** `SmsRole.held` stays false until the manifest declares what the role requires.
- **Tests:** `./gradlew :app:testDebugUnitTest`.

### Play compliance drafts, 2026-12-04

Docs only, nothing deployed or sent to Play: `docs/launch/sms-permissions-declaration.md` (form answers, demo video script, rejection causes); privacy policy, terms, Data safety, store listing and App access text updated as "proposed for 1.1.0"; submission steps in `launch-checklist.md` §12. For the build:
- Keep the manifest to this spec's list. The 7f94b97 manifest also had `WRITE_SMS` and `READ_PHONE_NUMBERS`; if either stays, tell the docs.
- Recommended: the AI note and Privacy policy link (`PrivacyNote(managedAiDisclosure())`) under Continue on "Make Transmit your texting app". Since 1.0.8 it shows only when the free week fails, and SMS text going to an AI is what the User Data policy's prominent disclosure covers.
- The App access text and the review instructions name "Make Transmit your texting app" and "Turn on translation", and the demo long-press on that heading. If any changes, update them.

### Translation scheduler, 2026-12-04

**Done** (both modes and demo; nothing here depends on the data source):
- `ai/TranslationScheduler.kt`: one priority queue for all automatic work. Tiers CHAT > NOTIFICATION > INBOX > OTHER, then each source's own order. Dedupe by `msgKey|lang` (`|r` romanization, `|c` characters). Each source replaces its whole wish list on every call: what it no longer names is dropped unless it has started (started work always finishes and is cached). 3 workers. A worker takes the best task plus the next queued ones of the same kind/thread/language (8 per translation, 12 per romanization or characters request).
- `TranslationManager` feeds it. `autoTranslate(threadId, messages, onScreen, retryFailed)` covers the chat. `translateInbox(previews)` / `leaveInbox()` cover the inbox. `translateInBackground` is the demo's pre-translation (OTHER tier). Notifications (`translateIncoming`, `translateReactedTo`) `await` at NOTIFICATION, after the open chat's messages on screen and before the inbox's previews (a notification is posted once and is time-sensitive), so one for a message already on its way waits for that run.
- Chat: every auto-translatable message on screen, newest first. Then `MARGIN` (10) older, then 10 newer, so the next ones are ready as you scroll; work further away is dropped. Before the list lays out, the newest `FIRST_SCREEN` (20) stand in. The shimmer (`expected`), the characters pass and the romanization pass use the same window (`TranslationManager.inView`). `backfillCount` / "Translate on open" is gone from settings, AiAccess, strings and copy-review.
- Inbox: rows on screen top first, then 5 below and 5 above (`previewsOnScreen` in HomeViewModel.kt). Before layout, the first 10 rows stand in.
- Previews and notifications read their prompt context with `Inbox.messages(..., beforeMs = …)`. That call now means "only what's on the device, fetch nothing": `GmInbox` skips `refreshThread` when `beforeMs` is set, so a preview no longer makes the phone send its thread. Message keys are unchanged, so the chat reuses a preview's translation.

**How screens feed visibility:** ChatScreen and HomeScreen `snapshotFlow` the LazyColumn's `visibleItemsInfo` keys (chat: message keys, newest first, because the list is reversed; inbox: thread ids, which are the row keys). They send them to `vm.onScreen(...)` (debounced 150 ms in the chat VM, 200 ms in Home). They call `vm.offScreen()` on dispose, which drops queued work. ChatViewModel.onCleared calls `leaveChat` too.

**Gotchas:**
- The SMS `Inbox` must keep `Conversation.snippetKey == Message.key` of that message, and must never fetch anything for `messages(beforeMs != null)`. Both are documented on the `Inbox` interface (`messaging/Inbox.kt`).
- Each live `Workspace` has its own `TranslationManager` and scheduler, reading its own transport (`Workspace.live`, on the app's scope). Callers outside screens go through `container.live.current.translations` (IncomingWorker, Notifier), so after a transport switch new work reads the new transport. Screens' view models are rebuilt on a switch, and leaving a screen drops its queued work on the old one.
- Failed translations are retried only by calls with `retryFailed` (a reload, a settings or access change), never by scrolling.
- The chat's queued (not started) work shows the shimmer only inside the window. A fast fling past the margin can briefly show originals before the shimmer.
- Tests: `TranslationSchedulerTest`, `AutoTranslateSelectionTest` (window rules), `PreviewsOnScreenTest`. They need `runCurrent()`, not `advanceUntilIdle()`, because the scheduler runs in `backgroundScope`.

**Needs a device check:** no flicker when opening or returning to a chat; previews fill in while scrolling the inbox; in GM mode, no per-preview thread fetches (bridge logs); demo chats translate in the background; notifications still get their translation while a long chat is translating.

### Releasing 1.1.0, 2026-12-04 (owner decision)

- Uploading 1.1.0 to **any** Play track (internal, closed or production) puts it under the SMS permissions review, and Play publishes nothing else for the app until that review passes. So everything before submission is tested on sideloaded builds only (the emulator, or a phone with the owner's OK): no internal-track testing of 1.1.0. Ship any pending 1.0.x fix before 1.1.0 is uploaded (during the review, the only way out is a build without the SMS permissions: `launch-checklist.md` §12, step 14).
- Mode rule 4 is explicit now: a stored RCS mode without a pairing stays RCS with today's Pair banner (`ModeRules.resolve` already does this).

### Phase 2 (SMS transport), 2026-12-05

Done (commits `163fb94`..`acc34d0`). SMS mode reads, sends and receives as the default SMS app.

**Architecture** (`sms/`, beside `gm/`):
- `SmsTransport` is the `Transport`: `Inbox` from `SmsInbox`, `Outbox` from `SmsSender`, an always-up `Link`, and `CAPABILITIES` (no replies, photomoji or phone-side archive; tapback text for reactions; Transmit downloads MMS). It's made once as `AppContainer.sms`, declared before `live` (starting in SMS mode reads it at once). Everything checks `SmsTransport.active()`, the role, cached half a second only while held.
- Keys: `s<id>` for SMS, `m<id>` for MMS and for RCS that Google Messages mirrors into `content://mms` (ct_t text/plain), shown as plain text. Thread ids are the provider's.
- `SmsMapping` holds the pure rules: rows to `Message`s, statuses, seconds-vs-ms dates, tapbacks into `Message.reactions` (`withTapbacks`), group-MMS people without the user (`others`, learning the user's number), and `SendPlan` (SMS / MMS / an SMS to each, within `MmsLimits`; emergency texts are always SMS).
- Receiving (`SmsReceivers.kt`): `SmsDeliverReceiver` stores the SMS in `onReceive` itself, then alerts through `TransportEvents.incoming`, entering SMS mode first if the role came a moment ago. `MmsWapPushReceiver` stores the notification, downloads it (`MmsDownloads`, PDU files in `cacheDir/mms` via the `files` FileProvider), then stores the MMS, acknowledges it (NotifyResp + Acknowledge) and alerts. A failed download retries at 30 s, 2 min and 10 min (`MmsDownloadWorker`).
- Sending: an outbox row first (so it shows and `prepare(key)` stores the translation), then `sendMultipartTextMessage` per SIM. `SmsStatusReceiver` and `MmsStatusReceiver` mark sent, delivered or failed. A failed SMS retries in place; a failed MMS is sent again as a copy keeping its translation. Delivery reports only with `settings.deliveryReports` (no UI yet).
- At start in SMS mode (`SmsTransport.start`): rows left sending over 3 min are marked failed (with retry), pending MMS downloads resume, and old PDU files are swept.
- Role loss: Android revokes the permissions and kills the process. Nothing writes, sends or notifies without the role, and the provider observer is released with the workspace.
- Carry-over (`transport/ChatCarryOver.kt`, wired in `AppContainer.init`): the people of each chat with settings or a draft are noted while its transport can read them. Arriving in the other mode copies settings and names (the mode just left wins) and moves drafts, matched by `PhoneNumbers.matchKey`. Chats Google Messages hasn't listed yet are retried for 15 min.
- Emergency (`messaging/EmergencyNumbers.kt`): `ChatViewModel.send` skips the AI step, and `SendPlan` sends SMS only.
- `DefaultSmsAppReceiver` is exported now: the phone process only finds exported receivers, so before this the mode changed only on resume.

**Verified on emulator-5554:**
- The role grants all six permissions, and `WRITE_SMS` is allowed as an app op.
- The inbox lists threads with names (PhoneLookup), unread dots and translated previews. A chat shows its history, and opening it marks it read.
- An incoming SMS gives a provider row, a notification and a translation, including from a cold start after `am kill`.
- Sending an SMS goes through. In airplane mode it shows "Not sent · Retry", and retrying after turning the radio back on worked.
- An incoming `Loved “…”` shows as ❤️ on its target, with a reaction notification. Reacting sends `Liked “…”`, shown as mine.
- `SENDTO smsto:a,b` opens a group chat. A blocked number's SMS is dropped and its chat hidden. Delete chat works.
- Giving the role to Google Messages leaves Transmit with no crash and the Pair banner. Getting it back switches to SMS mode live.

**Not verified:**
- No MMS at all: the emulator's carrier config says MMS is off, so a group text went as one SMS each. MMS send, download, acknowledge and retry, group MMS, mirrored-RCS rows and pictures are covered only by unit tests. They need a real phone (with the owner's OK).
- Not run: RespondViaMessage, the start-up recovery of stuck rows, the inline reply from a notification, an emergency send, and the second half of carry-over (it needs a pairing).

**Known gaps:**
- With no group MMS, an SMS to each shows one bubble per person.
- The user's own number comes from the SIM or is learned from MMS. Until then, a group MMS from an unknown group lists everyone, the user included.
- Settings' Google Messages row still says "Connecting…" in SMS mode.
- No `sms_role_*` analytics.
- MainActivity still routes on `settings.onboarded`.

**Gotchas:**
- Android doesn't deliver SMS to a force-stopped app, and a crash in `Application.onCreate` loses the SMS (the platform deletes it from the raw table). Keep start-up crash-free, and test cold starts with `am kill`, not `force-stop`.
- The shell's `content query` doesn't show failed rows.
- Debug builds' fake AI translates by prefixing "≈".
- To reach the inbox on the emulator without pairing, write `onboarded=true` into `files/datastore/settings.preferences_pb` (run-as).

### Phase 3 (first run + RCS switch), 2026-12-05

Done (commits `3cb12fb`..`d5354a1`), on a debug-faked role (this branch's manifest can't hold the role yet):
- **Routing** (`transport/AppRoots.kt`, MainActivity): `Roots.of(mode, onboarded)` picks the root on every open: onboarding, the inbox, or **Connect Google Messages** (stored SMS, role gone). The root and the workspace (`LiveWorkspace.forMode`, now public) come from the same `modes.state` in the same frame. `shownRoot` is saveable, so a change while the process was dead is still seen. Existing RCS users (paired or not) land on today's inbox. An onboarded install with nothing stored (pre-migration) goes to the inbox, not onboarding. The old start rule (`settings.onboarded`) is gone.
- **Onboarding** (`ui/onboarding/OnboardingScreen.kt`, `OnboardingSteps.kt`): Languages → "Make Transmit your texting app" → Continue → `rememberSmsRoleRequest` (`ui/modes/SmsRoleRequest.kt`). Once the role is held, `setUp()` starts the free week silently and the inbox opens; a failure shows the existing step 3. "Use RCS with Google Messages instead" is the old PairStep (step `PAIR`, sharing step 2's dot), and Back returns. An install that already holds the role but never finished opens at step 2 and carries on. Play Integrity warms on step 2, and the demo long-press is on its heading. The AI note's slot is under Continue, behind `SHOW_AI_NOTE = false`.
- **Role request:** Android's dialog. An answer within 700 ms without the role means Android skipped the dialog (after repeated denials), so Settings' Default apps opens. Either way, the result re-reads the mode (`modes.refresh()`).
- **SMS inbox:** `RcsBanner` (one sentence, wraps to two lines on narrow phones) is the first list item → **Turn on RCS** (`ui/modes/ModeScreens.kt`). "Open Messages" launches Google Messages (its Play listing if it isn't installed); "Not now" goes back. Returning after a switch shows Connect Google Messages by itself.
- **Connect Google Messages:** the pairing-step layout; "Connect" → `pair?signIn=true`, then pairing makes it RCS and the root moves to the inbox. The Pair screen now pops only itself (`entry.id` check), since the root change may have replaced it. "Keep using SMS in Transmit" asks for the role again. A still-stored GM pairing never reaches this screen: rule 2 makes it RCS and the bridge reconnects.
- **Settings in SMS mode:** the Google Messages row becomes "Turn on RCS" (same screen). The double-alerts row is hidden.
- **After the free week:** `Roots.plansOpenOnEnd(mode)`. In SMS mode, `pendingEnd` is acknowledged without opening Plans, and the inbox's access banner offers them. RCS mode is unchanged (checked on the emulator: Plans opens there). Chats only show prompts on a tap (and the dismissible used-up dialog once per period), so nothing blocks texting.
- **Analytics:** `paired` now has `method` + `mode` (`google`/`rcs` from PairingScreen; `sms_role`/`sms` when an SMS-mode onboarding finishes) and sets the user property `mode` first. `ModeAnalytics` (in AppContainer) sets `mode` (sms/rcs/connect/none) on every change. It logs `sms_role_lost` from a persisted last mode, so a loss while closed still counts. It tracks the Turn on RCS trip: `rcs_setup_opened_messages` {from, opened}, then `rcs_setup_returned` {switched} on the next resume. `sms_role_requested` {from: onboarding|connect, via: dialog|settings}, `sms_role_granted`/`sms_role_denied` {from}, `rcs_banner_tapped`. Unit tests see events through `Analytics.sink`.
- **Debug only** (`app/src/debug/.../transport/ModeBuild.kt`, release stub beside it): fake `SmsRole.held` (Real/Held/Not held), fake the dialog's answer (Grants/Denies), "Start over as a new user", from Settings' bottom or `adb shell am broadcast -n com.ermay12.transmit/app.transmit.transport.DebugModeReceiver --es role HELD --es answer GRANT [--ez newUser true] [--es stored RCS]`.
- **Tests:** `transport/RootsTest` (every mode × role × paired × onboarded combination, Connect resilience across reopens and new processes, the post-trial rule), `ModeAnalyticsTest`, `ui/onboarding/OnboardingStepsTest`, `ui/modes/SmsRoleIntentsTest`, `AnalyticsTest.smsModeEvents`.

Gotchas:
- Once SMS components are in the manifest, the real dialog replaces the fake. Turn the fakes back to Real/System dialog in Settings (they're stored in `debug_mode` prefs).
- Connect Google Messages' "Connect" needs a real Google Messages pairing to check end to end (not done: the emulator has none).
- A stored GM pairing that turns out to be expired after the role is lost lands in RCS mode's inbox with the "Disconnected" Pair banner (rule 4), not on Connect Google Messages, so "Keep using SMS" isn't offered there.
- New GA custom dimensions to register: event-scoped `mode`, `from`, `via`, `opened`, `switched`; user-scoped `mode`.

### Phase 4 (integration + QA), 2026-12-05

Phase 3 is merged (`adfb935`; only these Progress notes conflicted, both kept), and its worktree and branch are gone. Phase 2's leftovers are closed: Settings shows "Turn on RCS" in SMS mode instead of a "Connecting…" Google Messages row, the `sms_role_*` events fire, and MainActivity roots through `Roots.of(modes.state, onboarded)`.

**Owner decisions applied** (`391c095`..`e816d7f`):
- **Banner:** may wrap to two lines; text unchanged.
- **Connect Google Messages:** its own body copy ("Connect Transmit to Google Messages to get all your texts, including RCS."). RCS mode's Pair screen keeps `onboarding_pair_body`.
- **Expired session:** `ModeRules.resolve` takes `gmConnected` (`GmBridge.isLinked`: the phone answered on the current connection). With SMS stored, a pairing counts only once connected: an expired one leaves the user on Connect Google Messages with "Keep using SMS", and SMS stays stored until the link is up. "Connecting to Google Messages…" shows while a kept pairing is tried, and its logout notifies only in RCS mode. Tests: `ModeResolverTest` (`anExpiredPairingAfterTheRoleWentStillAsksToConnect`, `aWorkingPairingAfterTheRoleWentIsRcsOnceConnected`) and `RootsTest`. This replaces phase 3's last gotcha above.
- **"Get Google Messages":** Turn on RCS's button reads this when Google Messages can't be launched, re-checked on every resume.
- **Delivery reports:** none are asked for, and the old `deliveryReports` setting is gone.
- **Own number:** READ_PHONE_NUMBERS was added, then dropped. On the API 36 emulator the role grants READ_PHONE_STATE (`GRANTED_BY_ROLE`) but not READ_PHONE_NUMBERS, and `SubscriptionManager.getPhoneNumber` throws SecurityException without it. `getLine1Number` answers the default SMS app ("Own numbers: 1 of 1 SIMs (line1)" in logcat; the number itself is never logged). It's read when SMS mode starts. Compliance docs updated; the permission list is unchanged.
- **Debug fake role:** off unless set. The SMS transport and RespondViaMessage check `SmsRole.heldByAndroid`, never the fake.

**QA on emulator-5554, real role, debug build** (screenshots kept outside the repo):

| Step | Result |
|---|---|
| 1. Fresh install → languages → texting app → real role dialog → inbox | Pass. No other prompts. Role grants contacts, notifications, phone state and the five SMS permissions. Free week started silently. Events: `sms_role_requested`, `sms_role_granted`, `trial_started`, `onboarding_finished`, `paired {method=sms_role, mode=sms}`; user property `mode=sms`. |
| 2. Inbox: names, previews top-first, banner | Pass. Rows 1–3 translate together (3 workers), then rows 4–5. |
| 3. Chat: visible messages, then scroll back | Pass. A 30-message thread: all visible translate within about 2 s. Scrolling back shows the shimmer, then translations. Three batches land in the same frame, so "bottom first" is covered by unit tests only. |
| 4. Incoming: foreground, background, after `am kill`; reply and mark read from the notification | Pass. Each is stored, notified with its translation and in the chat. Reply sent and the chat marked read. |
| 5. Send, New chat to a new number, tapback in and out | Pass. Incoming `Loved “…”` shows ❤️; reacting sends `Liked “…”`. |
| 6. Banner → Turn on RCS → Google Messages takes the role → back | Pass. Connect Google Messages with the new copy, also after `am kill` and reopening. Transmit posts nothing while Google Messages has the role, and no bridge runs. "Keep using SMS" → role dialog → SMS inbox with history, including the text that arrived meanwhile. Events: `rcs_banner_tapped`, `rcs_setup_opened_messages`, `sms_role_lost`, `rcs_setup_returned {switched=yes}`, `mode=connect`. With Google Messages disabled, the button reads "Get Google Messages". No real pairing on the emulator. |
| 7. Free week over (clock +8 days) | Pass. Plans banner, no blocking screen. Inbox, chats, sending, incoming and notifications work untranslated. Clock restored. |
| 8. Existing unpaired RCS user (settings with `onboarded`, no stored mode) | Pass. Today's inbox with the Pair banner, no onboarding flash and no SMS banner. The stored mode migrated to RCS. |
| 9. Demo (long-press the texting-app heading) | Pass. Leaving it returns to step 2. "Use RCS with Google Messages instead" → Pair step → Back works. |
| 10. Release build (R8) | Pass for 1 and 4, including reply and mark read. Its manifest has exactly the five SMS permissions + READ_PHONE_STATE and no debug receivers. A sideloaded release can't start the free week (it needs Play), so the failure step shows and translation wasn't checked in release. |

**Not fixed (for the owner):**
- ~~Turn on RCS's step 1 still says "Open Messages" when the button says "Get Google Messages".~~ Fixed below.
- Opening a chat that needs translating shows the originals for about a frame before the shimmer (known).

**Still needs a real phone (owner's OK):**
- MMS: send, download, group, own-number exclusion, mirrored RCS rows, pictures.
- A real Google Messages pairing from Connect Google Messages: a kept session reconnecting, and an expired one.
- The second half of carry-over.
- Dual SIM.
- The Play-installed free week in SMS mode.
- Doze and OEM notification behavior.
- Whether real carrier SIMs report their number (else it's learned from MMS).

**Gotchas:**
- versionCode is the commit count, so an APK built before a commit won't install over a newer one (INSTALL_FAILED_VERSION_DOWNGRADE): rebuild.
- `cmd alarm set-time` leaves texts sent meanwhile future-dated in the store; on this emulator they sort first.
- `pm clear` keeps the SMS role. Give it to Google Messages first, or onboarding resumes straight into setup.

### Real-phone build and small fixes, 2026-12-05

- **`smstest` build type** (`app/build.gradle.kts`): debug's code, resources and manifest (`sourceSets`), as "Transmit Test", `com.ermay12.transmit.smstest`, versionName `…-smstest`. Analytics off three ways: `firebase_analytics_collection_deactivated=true` (a placeholder in the debug manifest, false for debug), `BuildConfig.ANALYTICS=false` (TransmitApp never enables collection) and so no Firebase instance in `Analytics`. `app/src/smstest/google-services.json` is the Play app's with the package name changed, only for the plugin. Provider authorities all use `${applicationId}` / `packageName`. How to use it on a phone: `sms-phone-test.md`.
- **Verified on emulator-5554** beside the debug `com.ermay12.transmit`: both installed; the real role dialog lists "Transmit" and "Transmit Test" separately and Transmit Test took the role; the inbox with history and translations; an incoming SMS stored, notified and translated; the role back to Google Messages shows Connect Google Messages. Logcat: "App measurement deactivated via the manifest", "Event not sent since app measurement is disabled", no uploads. Then uninstalled; Google Messages is the default.
- **Turn on RCS:** step 1 follows the button (`GoogleMessages.openLabel`): "Get Google Messages" when Google Messages can't be opened. Checked on the emulator with it disabled, and back to "Open Messages" on resume once enabled.
- **Onboarding step 2's note is on** (removed later that day by the owner: see "Owner's final copy" below) (`SHOW_TRANSLATION_NOTE`, string `onboarding_translation_note`): "Your texts are translated · Privacy policy" under Continue. Owner's rule: onboarding copy never mentions AI. The compliance docs quote it, and note it no longer says AI.

### Demo video, 2026-12-05

The SMS-permissions video (`docs/launch/sms-permissions-declaration.md`, "Demo video script") was recorded on emulator-5554 with a release build of `2c64607` and the review key. The release build did everything in the script: role dialog, translated inbox and notification, tutor check, send, and Connect Google Messages after Settings gave the role to Messages. Two app issues turned up between takes (not fixed, no code changed):
- **Stale translation on a reused id.** The SMS provider has no AUTOINCREMENT: deleting the newest rows makes the next text reuse their `_id`. A new incoming text with a deleted text's id showed the deleted text's cached translation (keyed `s<id>`), without its second sentence. On a phone this follows deleting the newest texts or a chat. Translations cached by message key should check the text (or its hash) too.
- **A send stuck at "Sending".** Send was tapped while the reply was still being prepared (slow AI), and the role went to Messages a few seconds later. Nothing reached the message store. Once the role came back, the chat and the inbox showed the reply as "Sending" indefinitely, until it was deleted by hand.

### Real-phone test, 2026-12-05

On the owner's Pixel (dual SIM) with the `smstest` build, per `sms-phone-test.md`.

**First session**, before the fixes below:
- **Passed:** role and permissions; history, including the RCS mirror; SMS in and out in about 3 s; MMS in and out; notifications with inline reply; tapbacks both ways; own number via line1; the dual SIM label; the switch flow.
- **RCS fallback:** RCS 1:1 chats fell back to SMS within about 2–3 minutes of the role change.
- **Google Messages' RCS status:** "Disconnected" while it wasn't the default; "Connected" 26 s after the role came back.
- **Found:** raw RCS stand-in addresses as chat titles, with one RCS group listed as two threads; "Received (error -1)" in Details; two MMS acknowledgements per download, one answered 404 by the MMSC; "Open Messages" resuming Google Messages on whatever screen it was left.
- **Untested:** group MMS; retry.

**Fixes** (`2858433`, `6ee4716`), with unit tests:
- **RCS stand-ins** (`RcsAddresses`): never shown raw. An RCS group shows its people, read from its newest messages' MMS addresses (Google Messages writes received ones TO the user, CC the group). A business shows its name from the RBM agent id, else "Business chat"; otherwise "RCS group".
- **Duplicate threads:** threads with the identical stand-in are one conversation, under the lowest thread id.
- **No sending to stand-ins:** the chat shows "RCS chats can't be answered by SMS · Turn on RCS" in place of the compose bar. Share targets leave such chats out, and SmsSender refuses any send there.
- **Details:** an error code shows only for a failed message; our inserts write `error_code` 0.
- **MMS acknowledgement:** exactly one per download, M-NotifyResp.ind (Retrieved) with the notification's transaction id, as AOSP does.
- **"Open Messages"** launches Google Messages with NEW_TASK | CLEAR_TASK.
- **MMS notification picture:** shown in SMS mode only (MessagingStyle `setData`, read granted to System UI).
- **Reused ids** (demo video): keys are `s<id>-<date>` / `m<id>-<seconds>`, and a retried SMS moves its translation along.
- **Stuck "Sending"** (demo video): outbox recovery runs on every entry into SMS mode. Back from another texting app, every earlier send is marked failed with Retry.

**Re-verification** with `6ee4716` (role held 15½ minutes):
- **Inbox:**
  - Searching "rcs.google" or "rbm.goog" finds nothing, and no title on the first three screens has an "@".
  - The group that was two threads shows once, titled with its people.
  - One business chat shows as "Business chat". No group fell back to "RCS group".
- **Details** on a received SMS: "Received", no error.
- **Turn on RCS:**
  - With Google Messages left on its settings, Open Messages opened its main screen with "Set default SMS app".
  - Accepted there. Back in Transmit Test: Connect Google Messages → Keep using SMS in Transmit → role dialog → SMS mode.
- **Not verified on a phone:**
  - **MMS acknowledgement and notification picture.** An SMS and a photo MMS to the phone's own number were sent (MMSC answered OK), but neither came back within 10 minutes, so the self-thread loopback doesn't work on this line. Recheck with an MMS from another phone. Expect, under tag `MmsDownloads`: "MMS acknowledgement sent: notifyresp", then "MMS acknowledgement notifyresp: result=-1 http=200".
  - **Read-only notice in an RCS group chat.** Not opened, to leave its unread state alone.
- **Cleanup:**
  - The two test messages were deleted in Transmit Test.
  - The role went back to Google Messages (verified).
  - Transmit Test was uninstalled and the test image deleted.

### Pre-release review fixes, 2026-12-05

From a review before building 1.1.0 (commits `c780ca9`..`ec5d734`), each with unit tests:
- **One MMS, once** (`sms/MmsArrivals.kt`, `MmsStore`, `SmsIncoming`). A repeated M-Notification.ind used to download, store and notify a second copy: the downloaded MMS didn't keep its content location and the notice row is deleted. Now the downloaded row keeps `ct_l` (as AOSP's RetrieveTransaction does), the check and insert run one arrival at a time (a `Mutex`), and a download whose MMS is already stored (same `m_id` or `ct_l`) only deletes its notice and acknowledges. Test: `MmsArrivalsTest`.
- **Stale notifications after the role went** (`notify/PostedUnder.kt`, `Notifier`). Losing the role kills the process, so the in-process `transportChanged()` never ran. Notifier now keeps the transport it posted under (prefs `notifications`/`posted_under`); at process start (`checkTransportAtStart`, in `AppContainer.init`) a different transport clears the conversation and "Message not sent" notifications. Reply, Mark as read, copy code and the tap carry the transport (`EXTRA_TRANSPORT`, `MainActivity.threadIntent(postedUnder)`); from the other transport they're ignored and the notification goes. Test: `PostedUnderTest`.
- **`paired` once per install** (`Analytics.paired`, a persisted flag). Connect Google Messages after SMS mode, or pairing again from Settings, no longer counts a second conversion. An install that paired or finished onboarding in 1.0.x is marked at start (`pairedBefore`), since it counted then.
- **Existing paired users skip the texting-app step** (`OnboardingSteps`). A 1.0.9 install that paired but never finished onboarding (the free week failed, or a GitHub APK) is RCS mode and not onboarded, so `Roots` sends it to onboarding. In RCS mode onboarding now opens at pairing and carries on by itself once Google Messages is connected (the free week, or Turn on translation), as 1.0.9 did; Back from pairing goes to the languages, and the texting-app step is never shown (`shown`). So it can't fire `paired` with mode=sms either.
- **"Choose in Settings"** (`SmsRoleRequest.denied`, string `sms_role_choose_in_settings`, in `copy-review.md`). After any answer without the role, onboarding's texting-app step and Connect Google Messages show a small link to Default apps. The 700 ms "dialog skipped" shortcut stays; on a slow phone a skip can take longer and Continue looked dead.
- **Own number** (`sms/OwnNumbers.kt`, `SimCards`, `SmsMapping.others`). A number is learned only if it isn't a contact or the one other person of a 1:1 conversation (a BCC or broadcast MMS to a friend goes to the sender's chat and teaches nothing). A SIM's line1 wins; a learned number stands in only for a SIM that reports none, one per SIM, replaced by the next learned. It's dropped once it's a contact, a 1:1 chat's person, or the sender of an SMS or MMS. Earlier test builds' learned set (`learned_own_numbers`) is ignored.
- **Logs** (older bug): `GmBridge` logged a failed event whole (the message protobuf, with text and numbers); now its class only. From a grep of every `Log` call: `SmsInbox`'s failed query logs the URI's authority only, and Pblite's parse error names the JSON type, not the value.
- **Share on Android 12/12L** (older bug, lint NewApi): `MainActivity` reads `EXTRA_STREAM` with `IntentCompat`. `lintRelease` has no NewApi errors left (its remaining errors are older MissingPermission and RestrictedApi ones).

**Not checked on a device:** all of the above is unit-tested only. Worth a look on the emulator: a role loss with SMS notifications up, then reopening (they go); a refusal of the role dialog (the link shows and opens Default apps).

### Owner's final copy and submission prep, 2026-12-05

- **Copy** (`ae5ea3b`, owner-approved in `copy-review.md`): "Make Transmit your texting app" has "Continue with SMS" (new `onboarding_sms_continue`) and no note under it (`onboarding_translation_note` and `SHOW_TRANSLATION_NOTE` deleted); the banner and Settings' Turn on RCS subtitle read "You will miss RCS group chats until you set up RCS"; sign-in step 1 reads "Sign in to the Google account that Google Messages uses" on Connect Google Messages and onboarding's Pair step (one string). The Pairing screen's own `pair_step_sign_in` ("Sign in with the Google account Google Messages uses") wasn't changed.
- **Privacy policy and terms** live, effective December 5, 2026 (Worker version `c3261d5e`; only the pages changed since `4c5e3fc5`). Release notes and the unchanged listing: `store-listing.md`. Submission steps: `docs/launch/submission-1.1.0.md`.
- **Video** re-recorded from a release build of `ae5ea3b` on emulator-5554 (`sms-permissions-declaration.md`). The release build did the whole script: role dialog, translated inbox with the new banner, notification, tutor check, send, and Connect Google Messages after the role went to Messages.
- **Seen while recording** (not fixed, cosmetic): reopening after the role went shows, for about 0.3 s, the restored chat with RCS mode's "Pair with Google Messages" banner before Connect Google Messages. And the own-key dialog's Save is hidden behind the keyboard while it's up (Back closes the keyboard; a tap where Save is drawn lands on a key instead). Both predate this change.

### Own-key dialog fix, 2026-12-06

- **Save above the keyboard** (`c3ae2ef`, `SettingsScreen.kt`, `OwnKeyDialog`, the one dialog behind "Use my own AI key" in onboarding, Plans and Settings). The note above: the system panned the dialog's window only far enough to show the key field, so Save sat under the keyboard and a reviewer pasting the key might not find it. The dialog now takes the insets (`decorFitsSystemWindows = false`, `Modifier.aboveKeyboard`) and sits in the room the system bars and the keyboard leave: it shrinks to fit with its text scrolling, down to 280 dp, and with less room than that (landscape on a phone) the whole dialog scrolls. Without the keyboard it looks as before (same 320 dp width and position); taps above, below or beside it still dismiss it. The keyboard's Done saves once a key is typed. Checked on emulator-5554 (release build): portrait in both themes, a 360x640 dp screen, landscape, long-press paste, Done, and taps outside. Settings' dialog for changing a key already in use (`KeyDialog`, titled "<provider> key") isn't changed.
