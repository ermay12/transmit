# Launch checklist: from now to production

Ordered steps to get Transmit 1.0 onto Google Play production. Updated 2026-11-21:

- Branch `play-launch` is 143 commits ahead of `main`, at versionName `1.0.0-beta15` and versionCode 166. beta15 (`~/Downloads/transmit-1.0.0-beta15-166.aab`) is uploaded.
- beta15 is on the internal testing track, installed from Play on your Pixel and paired (Nov 21). It has beta12's fix for step 2.11, the double-notifications tip (step 2.12), the pairing fix (step 2.13) and the quick reconnect (step 2.14). The Worker is deployed, and both subscriptions are active.
- Every subscription flow has passed on a real Play install (beta3, beta5 and beta6 device tests, Nov 19–20). Notifications passed on two phones on Nov 21, except catch-up after being offline (step 2.11, fixed in beta12, to retest). The reviewer demo passed on a fresh install from Play on Nov 21 (beta13). What is left to test is in the remaining-work doc and in step 6 below.

The companion drafts are in this folder: `privacy-policy.md`, `data-safety.md`, `store-listing.md`, and `content-rating-and-declarations.md`. A new agent should start with `agent-handoff.md`: the rules for the phones, how to build and test, and the next tasks.

Items marked **(you)** need your decision or your account. Items marked **(code)** are app or Worker changes; the ones done are ticked.

## 1. Decisions only you can make (you)

- [x] **Legal name, contact email, postal address and country** for the privacy policy, and the store listing's public email. Decided 2026-11-19, and approved by the developer for publishing on the privacy page and the listing:
  - The legal name and postal address are in `privacy-policy.md` (Contact) and on the Play developer account.
  - Public email: ermay12@gmail.com (the existing address, not a dedicated one). It also takes data deletion requests.
  - Filled into `privacy-policy.md`, `store-listing.md` and `content-rating-and-declarations.md` (step 3).
- [x] **Developer name** on the listing: Transmit goes on the existing Play developer account, shared with LinguaRead, under its current developer name (2026-11-19). It mustn't suggest a tie to Google ([Impersonation policy](https://support.google.com/googleplay/android-developer/answer/9888374)).
- [x] **Trader status** ([Trader status declaration](https://support.google.com/googleplay/android-developer/answer/17594752)). Decided 2026-11-19: the account declares as a **trader**, with the address above shown publicly. No LLC.
  - Existing accounts must declare by **February 1, 2027**, at Manage account → Account details → About you. Declaring falsely can get the account removed. Submitting it is step 4.
  - Traders on personal accounts get their **phone number and address shown publicly**, everywhere from **March 1, 2027**. Both apply account-wide, so LinguaRead's listing shows them too.
  - Separately, once a personal account sells, Google Play already shows its address publicly.
- [x] **Public phone number:** chosen by the developer, 2026-11-20, and set on the Play developer account. Play publishes it account-wide for traders.
- [x] **Terms of service page** for Transmit, since traders give a terms link for each app: live since 2026-11-20 at `https://transmit.ermay12.workers.dev/terms`, rendered from `terms-of-service.md` like the privacy page (Worker version `43eccc92`). It links to the privacy policy, and the privacy policy links back.
  - **Review it before you submit the trader form (you).** It's a plain-language draft, not legal advice. Look hardest at the free week (§4), subscriptions and refunds (§5), the promise to cancel renewals if the service stops (§12), and the disclaimer and liability cap (§13, §14). A lawyer's read is worth it before production.
- [x] **Target audience:** 18+ (`docs/product/release-1.0.md`, Play compliance; `content-rating-and-declarations.md` §2).
- [x] **Retention period** for the Worker's subscription rows: 90 days after the subscription ends or is refunded (`docs/product/release-1.0.md`, Play compliance). Built and deployed on 2026-11-19 (step 2.9).
- [x] **Deletion turnaround:** 30 days, as the privacy policy promises (developer, 2026-11-22).
- [x] **App name:** the Play title is **"Transmit: Learn by Texting"** (2026-11-19). The in-app name stays "Transmit" (`app_name`). The trademark and Play search was done on 2026-11-22: fine to launch, with Panic's TRANSMIT (file transfer) the one mark to know about (`store-listing.md`).
- [x] **Short description:** "Practice any language while texting your friends" (48 characters, 2026-11-20; `store-listing.md`).
- [x] **App copy:** everything in `docs/product/copy-review.md` was approved by the developer on 2026-11-19.
- [x] **Sender names in AI context:** replaced with neutral labels (`docs/product/release-1.0.md`). `data-safety.md` and the privacy policy assume that app change (step 2.5).

## 2. App and Worker changes before the closed test (code)

The closed track is reviewed against the same policies as production, so fix these first.

1. [x] **A privacy policy link in the app** (beta4). Add it to the Settings footer next to Source code, and to onboarding step 3. The User Data policy requires one "within the app itself".
2. [x] **AI disclosure + consent** (beta4). One line on onboarding step 3 and on the Turn on translation sheet, above the buttons. Copy is in `content-rating-and-declarations.md` §8.
3. [x] **Auto-renewal line on the Plans screen** (beta4): "Renews automatically every month until you cancel." (Subscriptions policy).
4. [x] **Recommended:** a **demo mode** (beta4; long-press the step 2 heading), so reviewers and curious users can try it without pairing. App access is otherwise a likely rejection (§4 of the declarations file).
5. [x] **Recommended:** neutral speaker labels (beta4; Me / Them / Person N) in AI context (`ai/TranslationManager.kt:303`, `ui/chat/ChatViewModel.kt:960`). This removes Contacts from Data safety.
6. [ ] **Optional:** a "Report translation" action in the long-press sheet (AI-Generated Content policy).
7. [x] **Optional:** clear the WebView's Google cookies on unpair (beta11, 42587f2). They're also cleared once a Google pairing finishes, so they're only kept in the encrypted pairing, as the privacy policy says.
8. [x] **Worker logs.** Invocation logs stored each request's `cf-connecting-ip`, headers and location (city, postal code, coordinates) for 3 days. They're off since 2026-11-19 (`observability.logs.invocation_logs: false`). The Worker's own log lines stay, and never contain IP addresses. The rate limits count by a keyed hash of the network and the day. See `backend/README.md`, "Privacy".
9. [x] **Worker retention:** the job deletes subscription rows and their OpenRouter keys 90 days after they end (2026-11-19, migration `0004`).
10. [x] **Docs** (641a460):
    - Fix `README.md`. It still says "Unknown numbers aren't auto-translated", but since 13d9dc4 they are, by default.
    - Its BYOK-only intro ("Translation and tutoring use your own AI API key") also predates the free week and plans.
11. [x] **(code)** A text that arrives while Transmit is offline gets no notification (found Nov 21 on beta11; fixed in beta12, 7397268). With Wi-Fi and data off, a text from the second test phone showed in the chat after reconnecting, but nothing was posted in more than 5 minutes. Cause: `GmBridge` only notified live messages. The phone's replays after a reconnect (`isOld`) and messages found by the sync waited for the next live one, and a reconnect after an outage never synced (`Ready` only fires on a client's first connect). Now `ConnectionRestored` runs the sync. Replays new to the cache and still unread, and synced messages newer than anything cached before the outage, alert once per conversation after the sync has the phone's read state. Ones read on the phone meanwhile, older than a day, or in the open chat stay quiet. 5 new unit tests. Retested on your Pixel (Nov 21, beta14 from Play), with texts from another phone: (a) with Wi-Fi and data off, an RCS text waited on the server and reached the phone 36 s after reconnecting, and Transmit alerted 11 s after that; (b) with only Transmit's network blocked (`cmd connectivity set-package-networking-enabled false`), a text reached Google Messages at once, Transmit stayed quiet, and it alerted once, with sound, 32 s after it was unblocked. So the catch-up works, but slowly: see step 2.14.
12. [x] **(code)** Every text alerts twice, once from Transmit and once from Google Messages (asked for Nov 21; beta13, 17ccc46). After Transmit's first visible message notification, Home shows a sheet once: a looping clip of the switch (`res/raw/gm_notifications_off.webp`, recorded on the emulator) and a button straight to Google Messages' "Incoming messages" notifications (channel `bugle_default_channel`), which leaves its other notifications on. If Settings comes straight back because that channel was renamed, the button opens Google Messages' notification settings instead (both checked on the emulator). Settings → Messages → **Double notifications** opens the sheet any time. It isn't offered while Transmit's own alerts are off, before pairing, in the demo, or without Google Messages. 4 new unit tests. Tested on a phone by the developer (Nov 21), who found it **buggy**: see step 2.15.
13. [x] **(code)** Pairing could alert to the unread texts of the last day (found Nov 21 reading beta12's code; fixed in beta14, 92107f5). Right after pairing nothing is cached, so the phone's replays are history. But the first replay of a conversation fetches it, and if it was unread, its later replays counted as missed and alerted after the catch-up. That would also show the double-notifications tip at once. A replay now counts as missed only when it's newer than what was cached before the connection, as the sync already required. 2 new unit tests. Passed on your Pixel (Nov 21, beta14 from Play): paired again with two unread texts from today, and Transmit posted no message notification (none active, none in Android's archive of removed ones) and showed no tip. Not airtight: onboarding asks for notifications as pairing finishes, and the prompt overlapped the sync, so a blocked alert can't be fully ruled out. The offline retest exercises the same replay code.
14. [x] **(code)** Back online after an outage, Transmit took up to a minute to reconnect (found Nov 21 in the step 2.11 retest; fixed in beta15, fbb941d). The long poll retried on a timer that grows by 5 s a failure up to 60 s, and nothing told it the network was back: 32 s in the retest. Android's default-network callback now ends the wait. 5 new unit tests (`RetryWaitTest`). Passed on your Pixel (Nov 21, beta15 from Play): with only Transmit's network blocked, a text reached Google Messages; then the whole phone was offline for 3 minutes, so the retry wait had grown to 45 s. With the network back, Transmit retried 1 s later instead of 29 s later, and alerted 23 s after reconnecting. The rest was the phone's own Google services: Google Messages was silent for 9 s after the network returned, and Transmit's requests reached it by Google's push service at 16 s and 21 s. Without the fix, the same outage would have alerted after about 50 s.
15. [x] **(code)** The double-notifications tip (step 2.12) seemed buggy to the developer on Nov 21. What they saw: the tip sheet flashed up and vanished by itself, then showed again on Back; and after following the button they couldn't tell whether they had turned off all of Google Messages' notifications or only Incoming messages. Found Nov 21 on your Pixel (beta15, read-only checks: `dumpsys notification`, the events log, dropbox) and on the emulator:
    - **The flash** (fixed in beta16, 216d983): Home showed the sheet the moment it was on screen. Opening a chat from a notification on a fresh start draws Home first for about half a second, and a text that alerts while Home is open is about to be tapped. Either way the sheet opened over Home, went away with it, and came back when Back returned to Home. Now the sheet waits for a visit to Home that began after the first alert and has lasted a second (`SETTLE_MS`; Home's own lifecycle is resumed only while it's the screen on show), and it doesn't open during a selection or over another dialog. 2 new unit tests. On the emulator, with the conditions forced on in a temporary debug build: a fresh start from the chat intent showed Home for 0.45 s with no sheet; Back to Home showed the sheet once, about a second later; its button opened Incoming messages, Back returned to Transmit, and the sheet didn't come back, even after a restart.
    - **What was switched off:** neither. Before the retest below (Nov 21), Google Messages' notifications were allowed and Incoming messages (`bugle_default_channel`) was on at high importance, marked as changed by the user. So the switch-off didn't stick, and texts still alerted twice.
    - **Android 17's Settings crashed** (20:08:50, Nov 21) 6 s after the button opened Incoming messages, as the switch was flipped: `IllegalStateException: Cannot call this method while RecyclerView is computing a layout` from `BlockPreferenceController.onCheckedChanged`, called while the main switch was being rebound. The crash probably undid the change. It's a bug in Settings (build CP3A.261005.005) and comes and goes: the developer's second try (20:13) didn't crash, and neither did a retest at 20:46, which switched Incoming messages off, as the developer allowed. It stayed off (importance 0) with Google Messages' other notifications on. The emulator (Android 16) doesn't crash.
    - On Android 16 and 17 the button opens `ChannelPanelActivity`, which hands straight over to the full Incoming messages page in Transmit's task, so Back returns to Transmit. That page names the category ("Incoming messages", "Default settings") but not the app, and its switch just says "Show notifications"; once off, it says Android is blocking "this category".
    - Passed on your Pixel (Nov 21, beta16 from Play, after clearing Transmit's data and pairing again). A recorder on the phone logged Transmit's windows about 7 times a second, without screenshots. A text arrived while Home was open: no tip. Tapping its notification opened the chat with no flash. Back to Home: the tip, once. Its button opened Incoming messages (already off), Back returned to Transmit with no tip, and Settings → Messages → Double notifications reopened it; Not now closed it. No crashes. A half-second second window that came when a later notification brought Transmit back was Android's splash screen (`APPLICATION_STARTING`), not the tip.
    - Not changed: it shows again after a reinstall even if the switch is already off (apps can't read another app's channels), and the Settings row shows while unpaired and in the demo.
16. [x] Set `versionName` to `1.0.0` for the production build (2026-11-22, versionCode 187, after beta18 was approved). The app code is the same as beta18's (fd65efc); only the version changed. Tagged `play-1.0.0-187`.
17. [x] **(code)** Japanese, Chinese or Korean text with an emoji (for example "住所送るね📍") showed as a big, bubble-less emoji with no romaji, because `Reactions.isEmoji` only counted letters below U+2000 as text. Found while retaking the store screenshots (Nov 21) and fixed in 67e41bf, with a test (351 tests pass). It's in beta18 (versionCode 181, built Nov 21, upload-key signed, 351 tests pass, launches on the emulator), uploaded to internal testing by the developer on Nov 21; your Pixel updated from Play at 23:30.
18. [ ] **(watch)** On your Pixel, beta16's connection notification said "Connecting…" from at least 23:21 to 23:30 on Nov 21, while Transmit was open and the phone was online. Home showed no banner. The beta18 update restarted it, and the new process reached "Receiving messages" in seconds. The phone's log only went back to 23:21, so the cause is unknown. One possible path: if `setActiveSession` fails in `GmClient.postConnect`, the bridge gets `ConnectionTrouble`, which `GmBridge` ignores unless it's already Connected. Nothing retries, so the state stays Connecting until a ping timeout makes the client reconnect. Messages may still arrive meanwhile. If it shows again, read `adb logcat -s GmClient GmBridge` straight away, before restarting anything.
    - **Seen again, cause found** (Nov 27, 1.0.3 from Play, after a reinstall and a fresh Google pairing). The inbox loaded, but every send said "Not connected to Google Messages", and the notification stayed "Connecting…" until a restart. Transmit's own log was already gone, but Android's records showed why. The event log (`logcat -b events`): the emoji was confirmed one second after Google Messages opened, and Transmit sat in the background for 8 s with no foreground service, which only started once pairing was done. `dumpsys netpolicy`: Transmit's uid is `blocked=APP_BACKGROUND`. Android 15+ cuts a background app's network about 5 s after it leaves the screen unless a foreground service runs. Inferred from the timing: `setActiveSession` ran about 3 s after the phone accepted, inside that block, and failed as described above, so `Ready` never came. The catch-up after the network returned loaded the messages anyway, and `requireClient()` refuses unless the state is Connected. It depends on timing, so it's only sometimes. A slower user can also miss the phone's answer itself.
    - **Fix (not yet built for Play):** `BridgeService` now runs from the moment pairing starts (Google or QR), not just once paired. It stops when a first pairing fails or is abandoned. It needs no notification permission: without it the notification just isn't shown. `postConnect` retries `setActiveSession` (2, 5, 10, 30, then every 60 s) until it works. A Google pairing is saved only once the phone confirmed it (`GmAuth.isComplete`), and one saved earlier without confirmation is dropped. 9 new unit tests, and all 371 pass. On the emulator (QR pairing, notifications denied): the service starts with pairing. 40 s in the background, Transmit is `procState=FGS … effective=NONE` while other background apps are `effective=APP_BACKGROUND`. Backing out and a failed attempt both stop it, and "Try again" starts it again. Still to test: a fresh Google pairing on a phone, from a Play build.
19. [x] **(code)** Own keys from providers other than OpenRouter had stale defaults (found reading the code, Nov 22; fixed in 1.0.1).
    - **Gemini:** the defaults, `gemini-2.5-flash` and `gemini-2.5-pro`, are only served to accounts that used them before, and shut down on Dec 1, 2026. A new key failed on its first translation. Now `gemini-3.1-flash-lite` translates and `gemini-3.8-flash` tutors. Gemini 3 and later get their real thinking levels (minimal, low, medium, high), and a level a model rejects is retried at the model's default, as OpenAI already was.
    - **OpenAI:** `gpt-5-mini` and `gpt-5` shut down on Dec 11, 2026. Now `gpt-6-luna` translates and `gpt-6.2-sol` tutors, with GPT-6 effort levels. `-pro` models (Responses API only) and `cyber` models (trusted access only) are left out of the list.
    - **Anthropic:** translation moved from Opus 5.5 (thinking can't be turned off) to Haiku 5.5. Measured on Nov 22 with three test messages: Haiku 0.7 s, Sonnet 5.5 1.7 s, Opus 5.5 2.1 s, all correct. Opus 5.5 still tutors. Fable 5.2 joined the refusal fallback.
    - **After a key is saved,** a slot without a chosen model whose default the key can't see takes the first starting model the key can see (`StartingModels` in `SettingsRepository.kt`). Models the user chose never change. Users who never picked a model move to the new defaults on update.
    - **Prices** for Gemini 3.x, GPT-5.1 to GPT-6.2 and Fable 5.2 (list prices on Nov 22, shown as ≈ except Anthropic's). Unpriced models counted $0, so budgets never stopped them. The model picker now says "No price" on those rows and warns when the chosen model has none. 3.8 and 3.6 Flash prices rise on Jan 1, 2027.
    - **Tested:** `LiveProviderSmokeTest` makes real calls with the app's clients and prompts when a `TRANSMIT_LIVE_*_KEY` is set (skipped otherwise). It passed for Anthropic on Nov 22: model list, translation, Explain and feedback. The release build passed on the emulator in the reviewer demo with an Anthropic key: the key check, all four chats translated, Explain on Opus 5.5, no crashes. So the Anthropic SDK survives R8. OpenAI and Gemini are untested with real keys.

## 3. Host the privacy policy (you + code)

Play needs "an active, publicly accessible and non-geofenced URL (no PDFs)" ([User Data policy](https://support.google.com/googleplay/android-developer/answer/10144311)). Pick one:

- **A route on the existing Worker** (chosen, live since 2026-11-19): `https://transmit.ermay12.workers.dev/privacy`.
  - It works now while the repo is private, uses the domain the policy already names, and its URL won't change if the repo moves.
  - The page is rendered from `privacy-policy.md` whenever the Worker is deployed. To update it, edit the Markdown and redeploy (`backend/README.md`, "Policy pages").
- **GitHub Pages**, once the repo is public, serving `main` / `docs`: `https://ermay12.github.io/transmit/launch/privacy-policy.html`.
  - No code, and edits are versioned.
  - Pages on a private repo needs a paid GitHub plan. The URL changes if you rename the repo.
  - The drafting notes in HTML comments don't show when rendered.
- A Cloudflare Pages site, or a Google Sites page, if you want it separate from both.

Either way:

- [x] Fill the placeholders and the effective date in `privacy-policy.md`, redeploy the Worker, and check the URL. Done 2026-11-19: effective date November 19, 2026, deployed as version `e6b36645`. The live page shows the name, address and email, with no placeholders left.
- [ ] Put the URL in Play Console (App content → Privacy policy) and in the app (step 2.1).

## 4. Account and service checks (you)

- [x] **OpenRouter** (account and the Transmit Customers workspace):
  - [x] Input & Output Logging is **off**, and "OpenRouter use of inputs/outputs" is **off**. Confirmed by the developer on 2026-11-19. The privacy policy says so (section 3).
  - The workspace guardrail still enforces ZDR on every model group, with safety retention off and only Gemma 4 31B allowed.
  - The $100/day workspace budget stays (developer, 2026-11-22).
  - The account-wide management key stays: the developer uses OpenRouter only for Transmit, so a workspace-scoped key adds nothing (2026-11-22).
- [x] **Back up the Worker's `DATA_SECRET`** (done 2026-11-19). Without it, every hashed record is useless (`backend/README.md`).
- [ ] **Payments profile** linked and verified. The subscriptions are active, so it probably is; confirm in Play Console → Setup → Payments profile.
- [x] **Trader declaration** submitted (developer, by 2026-11-22). Give `https://transmit.ermay12.workers.dev/terms` as Transmit's terms link.

## 5. Play Console: App content and store listing (you)

You can do this alongside step 6. It must all be done before the closed-test release goes to review.

- [x] Privacy policy URL (2026-11-20).
- [x] App access (2026-11-20): the instructions, the review OpenRouter key (`transmit-review`, $3 limit, in the Transmit Customers workspace) — the key itself was created 2026-11-21; re-paste the text from `~/.config/transmit/app-access-text.txt`, which adds it, and the video link (`content-rating-and-declarations.md` §4).
- [x] Ads: No. Advertising ID: No. (2026-11-20)
- [x] Content rating (IARC questionnaire, §1). Done by the developer (2026-11-21).
- [x] Target audience and content (§2). Done by the developer (2026-11-21).
- [x] Data safety (`data-safety.md`). Keep it consistent with the privacy policy. Done by the developer (2026-11-21).
- [x] Financial features: "My app doesn't provide any financial features." Done by the developer (2026-11-21).
- [x] Health (if shown), Government, News: no. Done by the developer (2026-11-21).
- [x] Foreground service declaration: done by the developer (2026-11-22). Remote messaging, with a video (§7). Record it during the internal test. Required: Google's page says apps targeting Android 14+ "need to declare any foreground service types that you use in a new declaration on the App content page", and remote messaging is one of the listed types. The developer hadn't seen the form on App content as of 2026-11-21. **Video made (Nov 21):** `~/Downloads/transmit-fgs-remote-messaging.mp4`, 47 s, captioned, private content blurred (`fgs-video/README.md`). Still to do: upload it to YouTube as Unlisted (or to Drive, anyone with the link), paste the link into the form with the §7 description, impact and use case, and submit.
- [x] Store listing (`store-listing.md`): name, short and full description, the 512 px icon, the 1024 × 500 feature graphic, 2–8 phone screenshots, category Communication, tags, contact email. Updated by the developer on 2026-11-21 with the graphics remade that day (51e1580, `store-assets/README.md`).
- [ ] Countries and regions. Match the 174 regions the subscriptions are on, or start smaller.

## 6. Internal test (you + me)

1. [x] Build the bundle with the upload key (beta15 = versionCode 166):
   ```sh
   set -a; . ~/.config/transmit/upload-key.env; set +a; ./gradlew :app:bundleRelease
   ```
   Its versionCode must be higher than any bundle uploaded so far. It's the commit count, so committing is enough.
2. [x] Upload it to **Internal testing**. Add yourself and your license testers.
3. [ ] Install it from the Play opt-in link on a Pixel, and test everything that isn't proven yet. Passed on one Pixel (Nov 19–21): a real free week with Integrity, purchases, the test renewals, the allowance bar and the 80%/100% warnings, upgrade (CHARGE_FULL_PRICE), switch to Transmit (DEFERRED; Keep Plus was removed since Play can't revert it), restore without rotation, cancel and lapse (the ended banner while Home is open, with no false "in use on another device"), a refund by revoke, and own-key mode. Passed on the emulator (Nov 21): the not-from-Play paths and the reviewer demo. Passed on two Pixels (Nov 21, beta11): 3 texts stack into one notification; reading the chat in Google Messages clears it (about 2 s), and so does opening it in Transmit (about 3 s); inline reply from the notification; no crashes. Failed: catch-up after being offline (step 2.11, fixed in beta12). Passed on your Pixel after clearing Transmit's data (Nov 21, beta13 from Play): the reviewer demo by the App access text. Long-pressing "Connect your messages" opens it; "Start your free week" answers "This device has already used its free week" (`trial_already_used`); the `transmit-review` key saves under Settings → Advanced → Use my own AI key, and all four chats translate to Spanish; Explain shows plain → arrows; a correct reply gets a green check with your own words and its meaning in the English box; sending in the demo adds the bubble and the sample reply; removing the key goes back to "Translation is off"; Exit demo returns to onboarding step 2; no crashes. Tested by the developer (Nov 21, beta13): the double-notifications tip (step 2.12), found buggy (step 2.15). Passed on your Pixel (Nov 21, beta16 from Play, freshly paired): the tip after its fixes (step 2.15). Still open:
   - a group notification showing member names, which needs a group chat;
   - a second device on the same Play account ("Use it here?"). The second test phone uses a different Play account, so it can't test this;
   - the free week on a device that hasn't used one: **the start passed** on the second test phone (Nov 21, 11:07 PM ET, beta16 from Play). Its own key was removed with the developer's OK (Settings → Advanced → API key → Remove), and Home then showed "Start your free week". The free week started at once: Integrity passed, Settings showed "Free week · 7 days left" and 0% used, and Explain worked on the new key. Nothing was sent. Still to check: the "Your free week ends tomorrow" reminder (scheduled a day before the end, so about Nov 27, 11:07 PM ET) and the ended notification if Transmit isn't open at the end (about Nov 28, 11:07 PM ET). Its owner will need to paste the key again afterwards to go back to own-key mode. The original list (`backend/README.md` "Not done yet"; `docs/product/phase2b-notes.md` §3):
   - a real free week (Integrity passes; `restored: true` after a reinstall; `trial_already_used` the second time);
   - a license-tester purchase of Transmit; the 5-minute test renewals; the allowance bar;
   - upgrade to Plus (CHARGE_FULL_PRICE); switch to Transmit (DEFERRED) and Keep Plus, noting which replacement mode Play accepts;
   - restore on a second device; "in use on another device";
   - a refund in Play Console → the key turns off within a day;
   - BYOK; and the not-from-Play paths with a sideloaded build.
4. [ ] Read the **pre-launch report** for crashes and accessibility problems. Its robot can't pair, which is expected.
5. [ ] Record the foreground service video, and the reviewer video if you have no demo mode.

## 7. Merge `play-launch` into `main` (you approve)

- [x] Merged on 2026-11-22, with the developer's OK, after the repo went public. **Every push to `main` runs `.github/workflows/release.yml`.** It runs the unit tests and builds an APK signed with the shared debug key. Since 2026-11-22 it publishes a GitHub release `v<versionName>` only when `versionName` is new, so bump it to publish; the 0.3.0 releases are marked pre-release.
  - That APK can't start the free week or subscribe (not Play-recognized). It works with your own key only, and can't update a Play install, or the reverse.
  - Decided 2026-11-22: keep them, one per version, with notes that point most people to Google Play (`.github/release-footer.md`).
- [x] Tag the commit of each Play release (for example `play-1.0.0-<versionCode>`). The source of every build you distribute is then easy to point to, as the AGPL requires. Started 2026-11-22: `play-1.0.0-beta18-181` is fd65efc, the beta18 bundle submitted for production. Tag each later Play upload the same way.

## 8. Make the repo public (done 2026-11-22)

Do this before anyone outside your own accounts gets a build: before the closed test.

- The app's Settings → Source code link (`https://github.com/ermay12/transmit`) must work for testers.
- Transmit includes a port of AGPL-licensed libgm, so you must offer the source to everyone you distribute to.

Before flipping:

- [x] Re-run a secret scan over commits since 2026-11-18 (2026-11-22, every commit on every branch: none found). The last clean scan was 2c13272. Look at `backend/`, `docs/` and the workflow.
- [x] Remember that the full history becomes public, with your personal email as the commit author (you said that's fine), along with every existing GitHub release and its APK.
- [x] Check the docs you'd be publishing (2026-11-22: a tester's name, device serials, home paths, and the phone number and address outside the policy pages were redacted in a new commit; older commits still have them): `docs/product/*` (internal notes) and `docs/launch/*` (this folder).
  - They hold nothing secret, but they do show the Worker URL, the GCP project number and the OpenRouter workspace ID.
  - None of those are credentials. Remove or rewrite anything you'd rather not publish.
- [x] GitHub → Settings → General → Danger zone → Change visibility → Public (the developer, 2026-11-22).

## 9. Closed test: 14 days, at least 12 testers (you)

[Google's rule](https://support.google.com/googleplay/android-developer/answer/14151465): personal accounts created after November 13, 2023 "must run a closed test for their app with a minimum of 12 testers who have been opted in continuously for at least 14 days".

- If your account predates that, Play Console won't show the requirement and you can skip to step 10.
- Check the app's Dashboard.
- **Not required for this account** (the developer, Nov 21): it predates the rule, so a closed test is optional. Its use is the first full review before production. License testers get the same 5-minute test renewals on any track, so moving off internal testing doesn't affect subscription tests.

- [ ] Create a **Closed testing** track. Add testers through a Google Group or an email list, and send them the opt-in link.
- [ ] Recruit more than 12 (aim for 15–20). Anyone who opts out before 14 consecutive days doesn't count. Testers need an Android phone with Google Messages.
- [ ] Tell testers:
  - to stay opted in for 14 days and actually use it (Google asks about engagement);
  - that the free week works for them because they install from Play;
  - that **testers who aren't license testers pay real prices** if they subscribe.
- [ ] Push fixes to the closed track as needed. Updating the build is normal during the test; testers just need to stay opted in.
- [ ] Keep notes of the feedback and what you fixed, for the production application.

## 10. Apply for production, then release (you)

- [ ] Dashboard → **Apply for production**. Answer the three sections: about your closed test, about your app, and about your production readiness. "Review usually takes seven days or less."
- [x] 1.0.0-beta18 (181) was approved for production on 2026-11-22. 1.0.0 (187, the same code relabelled) was uploaded to production the same day and is in review.
- [x] 1.0.1 (191) is 1.0.0 plus the own-key fixes (step 2.19), built for upload on 2026-11-22 and tagged `play-1.0.1-191`.
- [x] 1.0.2 (194) is 1.0.1 plus Google-account pairing on accounts with more than one phone (e5066f1): "Ask a different phone", and pairing again asks the phone paired last time first. Built for upload on 2026-11-25 and tagged `play-1.0.2-194`. Not yet tried on an account with two phones.
- [x] 1.0.3 (197) is 1.0.2 plus Google Analytics for Firebase: the setup funnel and the `trial_started` Google Ads conversion (aab2f3e). Built for upload on 2026-11-26 and tagged `play-1.0.3-197`. Before it goes out: the privacy policy with section 5's Google Analytics part is deployed, and the Data safety form and store listing are updated (`data-safety.md`, `store-listing.md`). Release notes must mention the change (privacy policy section 12).
- [x] 1.0.4 (199) is 1.0.3 plus the pairing fix (c167049, step 2.18): the connection service runs from the start of pairing, so Android doesn't cut Transmit's network while the user confirms the emoji in Google Messages, and the step that marks the connection ready retries until it works. Built for upload on 2026-11-27 and tagged `play-1.0.4-199`. Still to test: a fresh Google pairing from Play, with Transmit's log recorded.
- [x] 1.0.5 (201) is 1.0.4 plus Listen (77f75a0): a tile in the long-press sheet reads the message aloud, in Gemini 3.8 Flash Lite TTS through OpenRouter, or in the phone's own voice without AI or when that fails. Built for upload on 2026-11-27 and tagged `play-1.0.5-201`. Before free-week and plan users get the AI voice: allow `google/gemini-3.8-flash-lite-tts` and Safety Retention for Google models (only) in the account's privacy settings and the Transmit Customers guardrail, and redeploy the Worker for the privacy policy's Listen wording. Still to test: Listen on a phone, in both voices.
- [x] 1.0.6 (204) is 1.0.5 without the QR code option (8504482: new users picked it and got stuck, since Transmit runs on the phone that would scan it) and with the languages and level in `languages_chosen` (a38613f; custom dimensions practice_language, native_language and level registered in GA on 2026-11-29). Built for upload on 2026-11-29 and tagged `play-1.0.6-204`. The privacy policy went live with effective date November 29, 2026 (Worker version 0787ea0e, deployed 2026-11-29; it also carries 1.0.5's Listen wording). Mention the analytics change in the release notes.
- [x] 1.0.7 (208) is 1.0.6 plus what the 2026-11-30 funnel read showed was missing (of 12 Analytics users, about 2 were real outsiders; the rest were the developer's and family's phones, existing installs updating, and what look like Google's review devices): `pairing_failed` with a reason word and stage (`PairingException` in `gm/GmClient.kt`, `pairingFailureReason` in `gm/GmBridge.kt`), `demo_opened`, the once-per-install milestones `first_chat_opened`, `first_translation_seen` and `first_message_sent` (translated yes/no), and the `tester` user property: "yes" in debug builds and from a hidden switch (long-press the version line in Settings). Custom dimensions reason, step, page, stage, translated (event) and tester (user) were registered in GA on 2026-11-30. Unit tests pass; checked on the emulator in a debug build (`tester` set, `demo_opened` logged, a demo chat logs no milestone, the switch's toast). Built for upload on 2026-11-30 as 1.0.7 (208) and tagged `play-1.0.7-208`. The privacy policy went live first with effective date November 30, 2026 (Worker version 85f14840, deployed 2026-11-30); the release notes mention the analytics change. The Data safety answers don't change. After installing it, mark the developer's and family's phones as testers.
- [x] 1.0.8 (211) is 1.0.7 with the simplified onboarding (7f8e8da): two steps, what you practice and "Pair with Google Messages" (Connect opens Google's sign-in directly, no "Do this later"); once paired the free week starts on its own and Home opens, and the turn-on-translation step shows only if it can't start. No permission prompts during setup: New chat asks for contacts, Home's banner for notifications. The inbox translates the newest message of its first ten chats. From the free week's second day Home shows "Free week: N days left". Unit tests pass; checked on the emulator (the Pair screen, Connect to sign-in and back, the demo long-press, demo previews translating, the free-week failure step and success with pairing faked, the contacts prompt). Built for upload on 2026-12-02 and tagged `play-1.0.8-210`, but before it was uploaded the developer found, on a phone, that a chat whose last message is a reaction kept its preview in English right after pairing (the reaction's target was looked for before its messages had downloaded, and "not found" was kept). 211 looks again as messages arrive; it's the build uploaded, tagged `play-1.0.8-211`. GitHub's v1.0.8 release is 210. The privacy policy went live first with effective date December 2, 2026 (inbox previews, the free week starting on its own; Worker version 36dc64f2, deployed 2026-12-02), and the App access text was updated (next line). The release notes say the free week now starts once you pair. Still to test: a real Google pairing from the Play build.
- [x] For 1.0.8 (step 2 renamed "Pair with Google Messages", no free-week screen), the App access text was updated in Play Console on 2026-12-02 (App content → Sign in details → "Demo mode"; 499 of its 500 characters, key unchanged). It names both headings. The filled-in copy is `~/.config/transmit/app-access-text.txt`, and `content-rating-and-declarations.md` has it without the key. (`agent-handoff.md`, the README and the promo-video script already name the new heading.)
- [x] 1.0.9 (214) is 1.0.8 (211) plus reaction notifications (8c60422: someone reacting to your message alerts in the chat's notification, quoting it in the practice language; Google Messages sends a reaction as the reacted-to message again, which the bridge never notified) and "Use my own AI key" wherever subscribing is offered (18f3359: the free-week banners, the ended banner, Plans, the Settings plan card, the blocked-translation prompt and the turn-on sheet; "Subscribe or use your own AI key to keep translating"). Unit tests pass; checked on the emulator by moving its clock (the day-2, last-day and ended banners, Plans, the Settings card, the link opening the key setup). Built for upload on 2026-12-02 and tagged `play-1.0.9-214`. The privacy policy's section 3 now says a message someone reacts to is translated (effective date unchanged, December 2, 2026); it went live with the Worker deploy on 2026-12-02 (version 4c5e3fc5). The release notes mention it. On internal testing during 1.0.8's review (an internal-only edit commits then); submitted to production and open testing on 2026-12-02 after 1.0.8 was approved. Still to test: a reaction from another phone (does a tapback Google Messages recognized also arrive as text?), and the prompt and sheet, which need a paired chat.
- [ ] After approval, create the production release from the tested bundle. Use a **staged rollout** (for example 10–20%), and add release notes.
- [ ] The production release goes through app review. App access (step 5) and Device and Network Abuse are the likely sticking points.

## 11. After launch

- [x] **Email alerts** (2026-11-22, Worker version `1860c6b7`): an hourly job emails ermay12@gmail.com through Resend about low OpenRouter credits, high daily spend, the model losing its zero-data-retention hosts, the free-week cap, Play Integrity use, unacknowledged purchases, a stopped job and backend errors. A GitHub Actions watchdog (`.github/workflows/watchdog.yml`) checks from outside that the Worker and both jobs run. Details: `backend/README.md`, "Alerts".
- [x] **Customer emails** (2026-11-23): the same hourly job emails customer news, in its own email: free weeks started, converted or ended, and new subscribers, plan changes and scheduled switches, renewals, auto-renew off and on, payment problems, refunds and endings. Test purchases are marked `[test]`. No order numbers or device IDs. Details: `backend/README.md`, "Customer emails".
- [ ] Turn on Play Console's own email notifications (Settings → Notifications) for Android vitals and policy, and check that GitHub emails failed Actions runs (GitHub → Settings → Notifications → Actions).
- [ ] Watch:
  - `exceededCpu` in the Worker's Metrics (the alerts don't cover CPU limits);
  - Play vitals, reviews and the subscription numbers.
- [ ] Handle data deletion requests as the privacy policy promises: find the row by order ID, delete it, and delete the key.
- [ ] Keep `data-safety.md` and the privacy policy in step with the code. Update them when anything sent off the device changes.
- [x] Trial daily budget (`TRIAL_DAILY_BUDGET_USD`): turned off on 2026-11-25 (set to the maximum, 100000; Worker version `8c7216d6`), before the Google Ads campaign. Real trial use is about a penny a day per user. Spend is capped by the Transmit Customers workspace's $100/day budget on OpenRouter, which also stops paying subscribers' keys if it's reached, so watch the $70 spend alert.

## 12. 1.1.0 (SMS mode)

Drafted on 2026-12-04 on branch `sms-mode` (spec: `docs/product/sms-mode.md`). The privacy policy and terms for 1.1.0 are **live** since 2026-12-05 (effective that day, Worker version `c3261d5e`). **Nothing is changed in Play Console yet.** The submission, step by step with paste-ready text: `submission-1.1.0.md`. The docs:

- `sms-permissions-declaration.md`: the SMS and Call Log declaration, the demo video script, and the rejection causes.
- `privacy-policy.md` and `terms-of-service.md` (SMS mode, live), `data-safety.md` (the answers don't change), `store-listing.md` (release notes; the listing itself doesn't change) and `content-rating-and-declarations.md` (App access, "For 1.1.0").

- [x] 1.1.0 (268) is 1.0.9 (214) plus SMS mode (branch `sms-mode`, spec and progress notes in `docs/product/sms-mode.md`): Transmit as the default SMS app, the new first run (languages, then "Make Transmit your texting app"), the RCS banner, Turn on RCS and Connect Google Messages, and the one translation scheduler (every visible message, newest first). It also has the pre-release review fixes (c780ca9..ec5d734): each MMS stored once, notifications from the transport just left cleared at start, `paired` sent once per install, paired-but-unfinished 1.0.x installs never shown the texting-app step, "Choose in Settings" after a refused role request, the own number never learned from a friend's, no message content in logs, and sharing into Transmit on Android 12. 266 adds the owner's final copy (ae5ea3b, 2026-12-05): "Continue with SMS" on "Make Transmit your texting app", no note under it, the banner "You will miss RCS group chats until you set up RCS", and "Sign in to the Google account that Google Messages uses". 267 fixes the own-key dialog (c3ae2ef, 2026-12-06): with the keyboard up, Save stays above it (it was hidden behind it), and the keyboard's Done saves; the rest of 264..268 is docs. Unit tests pass; `lintRelease` has no NewApi errors. Built for upload on 2026-12-06 (`~/Downloads/transmit-1.1.0-268.aab`, signed with the upload key; it replaces 266, which hid Save behind the keyboard, and 263, which had the old copy; both deleted; the bundle's manifest has exactly the five SMS permissions plus `READ_PHONE_STATE` beside 1.0.9's, no call-log permission, no `WRITE_SMS` or `READ_PHONE_NUMBERS`). Not uploaded and not tagged: upload on submission day (step 10), then tag `play-1.1.0-268` (step 13). Release notes in `store-listing.md` (1.1.0).

Do the steps in this order. Until step 10, nothing reaches Play.

### Before submission day

1. [ ] **(code)** Check the build against `sms-permissions-declaration.md`, "Common rejection causes", on `emulator-5554`:
   - the merged release manifest has exactly the five SMS permissions plus `READ_PHONE_STATE`, no call-log permission, and no `WRITE_SMS` or `READ_PHONE_NUMBERS` (if either comes back, update the declaration and Data safety);
   - no runtime request for any SMS permission;
   - the role dialog lists Transmit; sending, receiving, MMS and quick replies work;
   - role loss stops all SMS reads, writes, sends and notifications;
   - emergency numbers are never held back.
2. [x] **(code)** "Make Transmit your texting app": the button reads "Continue with SMS", and there's no note under it (owner, 2026-12-05; the short note that was built is removed). The disclosure is in the privacy policy, linked from the listing and Settings: an accepted risk (`sms-permissions-declaration.md`, rejection causes). No mention of AI in onboarding copy (owner's rule).
3. [x] **(you)** Decided 2026-12-05: the onboarding copy (`docs/product/copy-review.md`), the privacy policy and terms ("make any changes you need", deployed with your OK), the release notes ("Adds an SMS/MMS only mode. Privacy policy updated."), and **no listing change** (the fallback description in `store-listing.md` stays unused). The App access text and the declaration answers match the build ("Continue with SMS"); they're in `submission-1.1.0.md`.
4. [x] **(you + me)** Demo video re-recorded on 2026-12-05 with the final copy: `~/Downloads/transmit-1.1.0-sms-declaration.mp4` (55 s; the first take is kept as `…-old.mp4`, don't use it). Still to do: upload it to YouTube as **Unlisted** and open the link signed out.
5. [x] **(you)** The 1.1.0 App access text with the review key is `~/.config/transmit/app-access-text-1.1.0.txt` (498 of 500 characters). The `transmit-review` key had $2.98 of its $3 left on 2026-12-05.

### Submission day

6. [x] **(Worker)** Done 2026-12-05: effective date December 5, 2026, `npm test` passed (105), deployed as version `c3261d5e` (only the pages changed since `4c5e3fc5`), and `/privacy` and `/terms` show SMS mode and the new date. The step as written: set the effective date in `privacy-policy.md` and `terms-of-service.md` to today. In `backend/`, run `npm test`, then `npm run deploy` from a checkout whose Worker code matches the live one, so only the pages change. Check that `/privacy` and `/terms` both show "SMS mode". Note the Worker version here. The pages go live before the app does, which is fine: they say "if you make Transmit your texting app", and reviewers read them during the review. The privacy policy URL in Play Console stays the same.
7. [x] ~~Managed publishing~~: not used (owner, 2026-12-05). With no listing change, approval publishes 1.1.0 directly, as before.
8. [x] Main store listing: **no change** (owner, 2026-12-05).
9. [ ] **(Play)** App content:
   - **App access** ("Demo mode" entry): paste the 1.1.0 text with the key (500 characters max).
   - **Data safety:** no answers change. Open it and check that Messages → SMS or MMS is still collected and not shared.
   - Foreground service, content rating, target audience, ads, financial features: no changes.
10. [ ] **(Play)** Upload the 1.1.0 bundle to production (and to open and internal testing, as with 1.0.9). **From this moment nothing else can be published until the SMS declaration is approved,** on any track, store listing included. So upload only on submission day.
11. [ ] **(Play)** App content → Sensitive app permissions → **SMS and Call Log permissions**: fill the form from `sms-permissions-declaration.md`: the permissions, Default SMS handler, the description, the review instructions, the video link, restricted access (the App access text with the key), and both confirmations. Save.
12. [ ] **(Play)** Release notes: "Adds an SMS/MMS only mode. Privacy policy updated." (`store-listing.md`, 1.1.0; the second sentence keeps the policy's section 12 promise), the rollout percentage, then Publishing overview → **Send changes for review**.
13. [ ] Tag the bundle's commit `play-1.1.0-<versionCode>` (push only with your OK).

### During and after review

14. [ ] **Don't replace or halt the release while it's in review**: that delays it. Google says the SMS review "can take up to several weeks". An urgent fix meanwhile needs a build without the SMS permissions (it gets a normal review, but has no SMS mode) and 1.0.9's App access text back.
15. [ ] If it's rejected: the email goes to the account owner and contact address. Fix, then resubmit the form. Resubmit it whenever the app's SMS use changes.
16. [ ] Once approved: without managed publishing, the release goes out by itself. If Publishing overview still shows changes waiting, press **Publish changes**.
17. [ ] Google Analytics: register the new custom dimensions: user-scoped `mode`; event-scoped `mode` (on `paired`), `from`, `via`, `opened` and `switched` (names and display names in `submission-1.1.0.md`). The Google Ads conversion `paired` keeps its name; it now counts SMS-mode users reaching the inbox too, once per install.
18. [ ] Record here: submission and approval dates, versionCode, the Worker version, and how long review took.
