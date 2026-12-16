# SMS permissions declaration (1.1.0, SMS mode)

Ready-to-paste answers for Play Console → App content → **Sensitive app permissions → SMS and Call Log permissions** (the Permissions Declaration Form), plus the demo video script and the common rejection causes. Drafted on 2026-12-04 from the spec, `docs/product/sms-mode.md`, and checked against the 1.1.0 build on 2026-12-05 (the owner's final copy: the button on "Make Transmit your texting app" reads "Continue with SMS", and there's no note under it). If a screen name changes again, update the review instructions, the App access text and the video.

Sources, checked 2026-12-04:

- [Use of SMS or Call Log permission groups](https://support.google.com/googleplay/android-developer/answer/9047303) (the policy)
- [Declare permissions for your app](https://support.google.com/googleplay/android-developer/answer/9214102) (the form's steps)
- [Permissions used only in default handlers](https://developer.android.com/guide/topics/permissions/default-handlers) (Android's requirements)
- [User Data policy](https://support.google.com/googleplay/android-developer/answer/10144311) (prominent disclosure)

## What the policy says, in short

- A **default SMS handler** may use READ_SMS, RECEIVE_MMS, RECEIVE_SMS, RECEIVE_WAP_PUSH, SEND_SMS and WRITE_SMS. Google's example: a user who relies on the app to send and receive texts.
- The app must be the default SMS app **before** it asks for any SMS permission, and must "immediately stop using the permission" when it no longer is.
- Access is only for "critical core functionality", and the store description should prominently say what that is.
- SMS translation by an app that **isn't** the default handler is listed as an invalid use. So translating texts is fine as long as Transmit is the default SMS app, which is the only way it reads them.
- Review "can take up to several weeks". While a bundle with SMS permissions is on **any** track (internal testing too) and not yet approved, nothing else can be published, store listing changes included.

## The form, step by step

The form appears on App content once a bundle with SMS permissions is uploaded. Its steps follow Google's page; field names in the console may differ slightly. Paste what fits.

### 1. Permissions

The form lists the SMS permissions found in the bundle. It should show exactly these five, the spec's list. If it shows a call-log permission, a library added it: stop and remove it before declaring.

The Nov 14–16 SMS build (7f94b97), which the port starts from, also had `WRITE_SMS` and `READ_PHONE_NUMBERS` in its manifest. The spec leaves both out. If the build keeps `WRITE_SMS`, that's allowed (it's on the default SMS handler's list): declare it too, as "Saves sent and received texts to the phone's message store, marks them read, and deletes chats the user deletes." `READ_PHONE_NUMBERS` was tried for the user's own number (to leave them out of group MMS recipients) and dropped on 2026-12-05: the SMS role doesn't grant it (checked on the Android 16 emulator), and the default SMS app reads its own number with `getLine1Number` without it. The 1.1.0 build doesn't have it.

| Permission | Why Transmit needs it |
| --- | --- |
| `READ_SMS` | Shows the user's conversations from the phone's SMS and MMS store, including texts from before Transmit was installed. |
| `RECEIVE_SMS` | Receives incoming texts (`SMS_DELIVER`), saves them to the phone's message store, and notifies the user. |
| `SEND_SMS` | Sends the texts the user writes, including replies from a notification and quick replies to a call (`RESPOND_VIA_MESSAGE`). |
| `RECEIVE_MMS` | Receives picture and group messages. |
| `RECEIVE_WAP_PUSH` | Receives the MMS notification (`WAP_PUSH_DELIVER`) so the MMS can be downloaded. Android requires it of a default SMS app. |

Not on this form, but in the manifest:

- `READ_PHONE_STATE`: tells SIM cards apart on dual-SIM phones (`sub_id`, the SIM label) and reads the carrier's MMS settings. It's not in the SMS or Call Log groups. The SMS role grants it. The user's own number (read on the phone, so a group text never lists them) needs no extra permission as the default SMS app.
- `READ_CONTACTS` and `POST_NOTIFICATIONS`: names, photos and notifications. The SMS role grants both too.
- **No call-log permissions.** Writing to the message store comes with the role (an app op), so the spec leaves `WRITE_SMS` out of the manifest.

### 2. Core functionality

Tick **Default SMS handler** (the form's wording is close to "Default SMS handler (and any other core functionality usage while default handler)"). Tick nothing else: no exception applies, and claiming one invites questions.

If the form asks you to describe the core functionality or the permission use, paste this (745 characters):

```text
Transmit is a texting app for language learners. As the user's default SMS app, it sends and receives their SMS and MMS texts and shows each text translated into the language they're practicing, with a tutor that checks their replies. Reading, receiving and sending texts is the app's core function.

Transmit asks to become the default SMS app with Android's role dialog during setup, and never requests SMS permissions any other way. If the user chooses another texting app later, Transmit stops reading, saving and sending texts at once and offers to ask again. Users who don't want it as their SMS app can connect Google Messages instead (for RCS); then Transmit uses no SMS permissions. Translation can be turned off; texting keeps working.
```

### 3. Instructions for app review

Paste this (1,226 characters). The key is in the App access text, not here.

```text
Use an Android 12+ phone or emulator that can receive texts. On the Android Emulator, send it a text with:
adb emu sms send 5550123 "Are we still on for dinner tonight?"

1. Open Transmit. Pick a language to practice (for example Spanish) and the one you speak (English). Tap Continue.
2. On "Make Transmit your texting app", tap Continue with SMS. Android asks to make Transmit the default SMS app: choose Transmit and tap Set as default.
3. If "Turn on translation" shows next (it can't turn on by itself on some review devices), tap "Use my own AI key", choose OpenRouter, paste the key from the App access instructions and tap Save. The inbox opens with the texts on the phone, in Spanish.
4. Send a text to the device. Transmit saves it, notifies you and shows it in Spanish. Tap it to see the original.
5. Reply in Spanish (the check icon gives feedback) and tap Send. It goes out as a normal SMS, in English.
6. To see the app when it isn't the default: Settings > Apps > Default apps > SMS app > Messages. Transmit stops reading and sending texts and shows "Connect Google Messages", with "Keep using SMS in Transmit" to ask again.

No SIM: long-press the heading in step 2 for a demo inbox with sample chats. It uses no SMS access.
```

### 4. Video

Paste the link to the demo video: **[UNLISTED YOUTUBE URL]**. Upload it to YouTube as **Unlisted** (not Private, which reviewers can't open), or to Drive with "Anyone with the link". Check the link in a signed-out window first. Script: [Demo video](#demo-video-script).

The video is `~/Downloads/transmit-1.1.0-sms-declaration.mp4` (55 s, 1920 × 1080, captioned, no audio), re-recorded on 2026-12-05 from the final 1.1.0 code ("Continue with SMS", no note). The first take, with the old button and the note, is kept as `transmit-1.1.0-sms-declaration-old.mp4`: don't upload it. Neither is in the repo. YouTube: upload it as Unlisted, title "Transmit: default SMS app demo", "No, it's not made for kids", then paste the `youtu.be` link here and in the form.

### 5. Access to restricted content

Choose **"All or some functionality is restricted"**. Texting needs no login, but translation needs AI, which may not turn on by itself on a review device. Leave username and password empty, and paste the same text as App content → App access ("Demo mode", in `content-rating-and-declarations.md`, [for 1.1.0](content-rating-and-declarations.md#for-110-sms-mode)): `~/.config/transmit/app-access-text-1.1.0.txt` has it with the review key filled in.

### 6. Confirm

Tick both boxes (the declaration is accurate; you agree to the terms for the declared permissions), then Save. The declaration goes to review with the release.

## When Transmit isn't the default SMS app

For your answers and for any reviewer question:

- **It never asks for SMS permissions at runtime.** The only way in is Android's role dialog (`RoleManager.createRequestRoleIntent(ROLE_SMS)`). Nothing reads the message store before the role is held.
- **If the user says no,** the "Make Transmit your texting app" screen stays, with a "Choose in Settings" link (Default apps). Continue with SMS asks again (if Android stops showing the dialog after repeated denials, it opens Default apps in Settings). "Use RCS with Google Messages instead" pairs with Google Messages, which uses no SMS permissions.
- **If the user chooses another texting app later** (in Google Messages or in Settings), Transmit notices at once (`ACTION_DEFAULT_SMS_PACKAGE_CHANGED`, plus `RoleManager.isRoleHeld` on every open). It stops reading and writing the message store, stops sending, and stops SMS notifications: the new app owns them. Every open then shows "Connect Google Messages", with "Keep using SMS in Transmit" to ask for the role again. There's no third option.
- **Existing users** who paired with Google Messages before 1.1.0 stay in that mode. They never see the role dialog, and the SMS permissions stay ungranted.
- Texts stay in the phone's message store, for whichever app is the default.

## Demo video script

**Goal:** show the role dialog, then texts arriving and translated, in under 60 s. Captioned, no audio needed. Recorded on the emulator only: agents never touch the phones, and no real chats or numbers may show.

Recorded on 2026-12-05 as below (57 s), from a release build of `2c64607` (versionCode 250); re-recorded the same day (55 s) from a release build of `ae5ea3b` (versionCode 264), the owner's final copy.

### Setup

1. `emulator-5554` (API 36, Google APIs image, English). Always pass `-s emulator-5554` to adb. It has 2 GB of RAM: if it's swapping, run `adb shell am kill-all` first. Before that, the keyboard took 3 s to open and each AI call 10–25 s.
2. Four made-up contacts (`content insert` into `raw_contacts` and `data` works from the shell): **Kyle** (555-0123), **Rachel** (555-0145), **Ana** (555-0177) and **Ben** (555-0142).
3. Give the phone some history before Transmit is the default. `adb shell appops set com.android.shell WRITE_SMS allow` lets the shell write the message store; then `content insert --uri content://sms/inbox` (or `/sent`) with `address`, `body`, `date` and `date_sent` in milliseconds, `read` and `seen`. Each chat's newest text is an incoming one, so every preview is translated. Work the dates out on the Mac: the device shell's arithmetic is 32-bit and turned them into 1970. Put the app op back with `appops set com.android.shell WRITE_SMS default` afterwards.
   - Between takes, don't delete the newest texts to "reset". The provider reuses their `_id`s, and Transmit then shows the deleted text's cached translation on the new text (see `docs/product/sms-mode.md`, "Demo video"). If you must, first add two older texts to another chat so new texts get fresh ids.
4. Install a release build: `./gradlew assembleRelease` without the upload-key environment variables is signed with the debug key; uninstall the debug build first. It's not from Play, so after the role dialog it shows "Turn on translation" instead of the inbox. Off camera, tap "Use my own AI key", pick OpenRouter and type the review key from `~/.config/transmit/review-key.env` with `adb shell input text` (never echo it). Wait for the keyboard first: characters typed before it's up are lost.
5. SystemUI demo mode for the status bar (`am broadcast -a com.android.systemui.demo -e command enter`, then the clock, full battery, wifi only, notification icons hidden), notifications cleared, light theme. Exit demo mode afterwards.
6. Two takes with `screenrecord --bit-rate 16000000`, pulled to the Mac. Take A: the launcher to Set as default (stop when "Turn on translation" shows). Take B: after the key is saved, from the inbox to the end. Assembled as for the foreground service video (`fgs-video/compose.py`): 1920 × 1080, the phone on the left, captions on the right, tap ripples drawn in, waits for the dialog and the AI cut out, two freeze frames on the dialog. The driver and compose scripts were session scratch files and aren't in the repo.

### Shots

| # | Time | On screen | Caption |
| --- | --- | --- | --- |
| 1 | 0–4 s | Title card | Transmit · Default SMS app: permissions demo |
| 2 | 4–8 s | Launcher → Transmit's icon → "What are you practicing?" (Español, English, Intermediate) → Continue | Open Transmit and pick a language |
| 3 | 8–12 s | "Make Transmit your texting app" (no note under the button) → Continue with SMS | The user taps Continue with SMS. Transmit never asks for SMS permissions any other way |
| 4 | 12–18 s | Android's "Set Transmit as your default SMS app?" (held), Transmit picked with Android's description of the role (held), Set as default | Continue with SMS opens Android's default SMS app dialog. The role grants the SMS permissions. |
| 5 | 18–21 s | The inbox: the RCS banner, then Rachel, Kyle, Ben, Ana, every preview in Spanish (key entry cut) | The texts already on the phone, in Spanish |
| 6 | 21–25 s | Launcher; `emu sms send 5550123 "Are we still on for dinner tonight? What time works for you?"`; the shade shows Transmit's notification in Spanish | A new SMS arrives: received, saved to the message store, notified |
| 7 | 25–33 s | Tap the notification: Kyle's chat, all in Spanish. Tap the new text (the English original), tap again | Tap a text to see the original |
| 8 | 33–42 s | Type "Si, a las ocho" in the Español box, tap the check: the tutor corrects it to "Sí, a las ocho." and fills in "Yes, at eight." Use the correction | Reply in Spanish |
| 9 | 42–45 s | Send: the bubble "Sí, a las ocho." | Sent as a normal SMS, in English |
| 10 | 45–53 s | Settings' Default SMS app page → Messages → launcher → Transmit: "Connect Google Messages" | Not the default SMS app any more: Transmit stops reading, saving and sending texts |
| 11 | 53–57 s | End card | SMS access only as the default SMS app |

What differs from the first draft of this script: no heads-up showed for the text on this emulator, so shot 6 opens the shade; Settings opens straight on the Default SMS app page; there's no second emulator. In the re-recording, about 0.3 s between shots 10 and 11's last screen was cut: reopening after the role went briefly showed the restored chat with RCS mode's Pair banner before Connect Google Messages (a cosmetic flash in the app, not fixed). The search bar's "<$0.01" pill is the spending shown to anyone using their own key, reviewers included.

### Before uploading

- No real chats, numbers, names, keys or the developer's home screen. Only the four made-up contacts.
- The dialog in shot 4 is sharp and on screen long enough to read.
- Every translation is the app's real output.
- 60 s or less. Upload as Unlisted and check the link signed out.

## Common rejection causes and how we avoid them

| Cause | How we avoid it | Status |
| --- | --- | --- |
| **"Requested permissions do not match core functionality"** (the most common SMS rejection) | Declare only Default SMS handler. The declaration's description and the video show Transmit working as the default SMS app. | Docs ready |
| **Asking for SMS permissions before being the default** | The role dialog is the only way in; no `requestPermissions` for SMS anywhere. Check the build: no SMS permission in any runtime request, and nothing touches `content://sms` or `content://mms` without the role. | Spec; check in the build |
| **Not able to do the job of a default SMS app** ("a default SMS handler must be able to send text messages") | Android only offers the role to an app with the `SMS_DELIVER` and `WAP_PUSH_DELIVER` receivers, the `RESPOND_VIA_MESSAGE` service and a `SENDTO` activity for `sms:`, `smsto:`, `mms:` and `mmsto:`. Transmit also sends multipart SMS, MMS and group MMS, downloads MMS, and handles sent and failed status (spec, "Required"). Test it all on the emulator. | Spec; test on the emulator |
| **Still using SMS access after losing the role** | Role loss is detected at once and on every open. No reads, writes, sends or SMS notifications after it. Shot 10 of the video shows it. | Spec; test on the emulator |
| **The listing doesn't describe the SMS function** (Android: "Your app must make its core functionality clear in the Play Store description") | The listing stays as it is (owner, 2026-12-05): it says "SMS/RCS text messages" but not "default SMS app". A fallback description that leads with it is in `store-listing.md`, for a resubmission if Play objects. | Accepted risk (owner) |
| **Video missing the feature, or can't be opened** | The script shows the real app, the role dialog, a text arriving translated and a reply going out. Unlisted, checked signed out. | Re-recorded 2026-12-05 with the final copy; to upload |
| **Reviewer can't reach the feature** (no SIM, free trial blocked) | The instructions give the emulator command, the review key path and a demo fallback. App access leads with the SMS path. | Docs ready |
| **No prominent disclosure before message text goes to the AI** (User Data policy: "These requirements also apply to third-party AI integrations") | No in-app note on "Make Transmit your texting app" (the owner removed it, 2026-12-05); the disclosure is in the privacy policy, linked from the store listing and Settings. A reviewer may ask for an in-app disclosure before texts are translated. | Accepted risk (owner) |
| **Privacy policy or Data safety doesn't match** | Both updated for SMS mode. The policy went live on 2026-12-05 (effective that day, Worker version `c3261d5e`); Data safety's answers don't change. | Done |
| **SMS data used for something else** (ads, profiling, selling, uploading history: Spyware and User Data policies) | Only the text of messages being translated leaves the phone, straight to the AI provider, with speakers labelled "Me" or "Them". Never to Transmit's server, no ads, and Analytics events carry no message data. | True today; keep it so |
| **Extra permissions, from libraries or the old build** | Check the merged release manifest before uploading: the five SMS permissions plus `READ_PHONE_STATE` (no `WRITE_SMS` or `READ_PHONE_NUMBERS`, see step 1), and no call-log permission. | Check in the build |
| **Emergency texts held back** | Texts to emergency numbers are never gated by the paywall or translation (spec). | Spec; test on the emulator |
| **Publishing blocked while the declaration is pending** | Upload 1.1.0 only when everything is ready (`launch-checklist.md`, 1.1.0). Don't replace a pending release; that delays review. For an urgent fix meanwhile, a build without the SMS permissions gets a normal review (it drops SMS mode). | Process |
