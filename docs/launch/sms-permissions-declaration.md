# SMS permissions declaration (1.1.0, SMS mode)

Ready-to-paste answers for Play Console → App content → **Sensitive app permissions → SMS and Call Log permissions** (the Permissions Declaration Form), plus the demo video script and the common rejection causes. Drafted on 2026-12-04 from the spec, `docs/product/sms-mode.md`, before SMS mode was built. **Check every claim and screen name against the build you upload:** the onboarding headings are draft copy (`docs/product/copy-review.md`).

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

Paste this (1,200 characters). The key is in the App access text, not here.

```text
Use an Android 12+ phone or emulator that can receive texts. On the Android Emulator, send it a text with:
adb emu sms send 5550123 "Are we still on for dinner tonight?"

1. Open Transmit. Pick a language to practice (for example Spanish) and the one you speak (English). Tap Continue.
2. On "Make Transmit your texting app", tap Continue. Android asks to make Transmit the default SMS app: choose Transmit and tap Set as default.
3. The inbox opens with the texts on the phone. Reviewers can't use the free week, so if "Turn on translation" shows, tap "Use my own AI key", choose OpenRouter, paste the key from the App access instructions and tap Save.
4. Send a text to the device. Transmit saves it, notifies you and shows it in Spanish. Tap it to see the original.
5. Reply in Spanish (the check icon gives feedback) and tap Send. It goes out as a normal SMS, in English.
6. To see the app when it isn't the default: Settings > Apps > Default apps > SMS app > Messages. Transmit stops reading and sending texts and shows "Connect Google Messages", with "Keep using SMS in Transmit" to ask again.

No SIM: long-press the heading in step 2 for a demo inbox with sample chats. It uses no SMS access.
```

### 4. Video

Paste the link to the demo video: **[UNLISTED YOUTUBE URL]**. Upload it to YouTube as **Unlisted** (not Private, which reviewers can't open), or to Drive with "Anyone with the link". Check the link in a signed-out window first. Script: [Demo video](#demo-video-script).

### 5. Access to restricted content

Choose **"All or some functionality is restricted"**. Texting needs no login, but translation needs AI, and reviewers can't use free trials. Leave username and password empty, and paste the same text as App content → App access ("Demo mode", in `content-rating-and-declarations.md`, [proposed for 1.1.0](content-rating-and-declarations.md#proposed-for-110-sms-mode)), with the review key filled in from `~/.config/transmit/review-key.env`.

### 6. Confirm

Tick both boxes (the declaration is accurate; you agree to the terms for the declared permissions), then Save. The declaration goes to review with the release.

## When Transmit isn't the default SMS app

For your answers and for any reviewer question:

- **It never asks for SMS permissions at runtime.** The only way in is Android's role dialog (`RoleManager.createRequestRoleIntent(ROLE_SMS)`). Nothing reads the message store before the role is held.
- **If the user says no,** the "Make Transmit your texting app" screen stays. Continue asks again (if Android stops showing the dialog after repeated denials, it opens Default apps in Settings). "Use RCS with Google Messages instead" pairs with Google Messages, which uses no SMS permissions.
- **If the user chooses another texting app later** (in Google Messages or in Settings), Transmit notices at once (`ACTION_DEFAULT_SMS_PACKAGE_CHANGED`, plus `RoleManager.isRoleHeld` on every open). It stops reading and writing the message store, stops sending, and stops SMS notifications: the new app owns them. Every open then shows "Connect Google Messages", with "Keep using SMS in Transmit" to ask for the role again. There's no third option.
- **Existing users** who paired with Google Messages before 1.1.0 stay in that mode. They never see the role dialog, and the SMS permissions stay ungranted.
- Texts stay in the phone's message store, for whichever app is the default.

## Demo video script

**Goal:** show the role dialog, then texts arriving and translated, in about 55 s. Captioned, no audio needed. Recorded on the emulator only: agents never touch the phones, and no real chats or numbers may show.

### Setup

1. `emulator-5554` (API 36, Google APIs image, English). Always pass `-s emulator-5554` to adb.
2. Add two made-up contacts in the emulator's Contacts app, the names the store screenshots use: **Kyle** (555-0123) and **Rachel** (555-0145).
3. Give the phone some history before installing Transmit. Google Messages is still the default, so these land in the message store:
   ```sh
   adb -s emulator-5554 emu sms send 5550123 "Did you see the game last night?"
   adb -s emulator-5554 emu sms send 5550145 "Can you send me the address for Saturday?"
   ```
4. Install the 1.1.0 release APK (upload-key build). It's not from Play, so the free week won't start: you'll add an AI key off camera (a `transmit-*` key; never show it).
5. Record with `adb -s emulator-5554 shell screenrecord /sdcard/take1.mp4` (3 minutes at most per file), and pull the files. Assemble and caption them as for the foreground service video (`fgs-video/README.md`, `compose.py`): 1920 × 1080, the phone in the middle, captions beside it in large type.

### Shots

| # | Time | On screen | Action | Caption |
| --- | --- | --- | --- | --- |
| 1 | 0–4 s | Title card | | Transmit: a texting app that translates your texts for language practice. Default SMS app demo. |
| 2 | 4–9 s | Launcher, then onboarding | Tap Transmit's icon. Pick Spanish to practice and English as yours. Continue. | Pick the language you practice |
| 3 | 9–18 s | "Make Transmit your texting app", then Android's dialog | Tap Continue. Hold on the dialog for 2 s so it can be read. Choose Transmit, tap Set as default. | Transmit asks Android to make it the default SMS app. It asks for SMS permissions no other way. |
| 4 | 18–24 s | The inbox | Cut the key entry (the "Turn on translation" step). The inbox shows Kyle and Rachel, previews turning Spanish. | Translation on (key entry cut). The texts on the phone, in Spanish. |
| 5 | 24–33 s | The inbox | Run `adb -s emulator-5554 emu sms send 5550123 "Are we still on for dinner tonight?"`. Transmit's notification drops down, in Spanish. Tap it. | A new SMS arrives. Transmit saves it and shows it in Spanish. |
| 6 | 33–37 s | Kyle's chat | Tap the new bubble to show the original. | Tap to see the original |
| 7 | 37–46 s | Kyle's chat, composer | Type "Sí, a las ocho" in the Spanish box, tap the check icon, then Send. The sent bubble shows. | Reply in Spanish. Kyle gets a normal SMS in English. |
| 8 | 46–55 s | Settings → Apps → Default apps → SMS app | Pick Messages. Go back to Transmit: "Connect Google Messages". | Not the default SMS app any more: Transmit stops reading and sending texts. |
| 9 | 55–58 s | End card | | Transmit (com.ermay12.transmit) |

Optional, if it fits in 60 s: in shot 7, a second emulator (`emulator-5556`) beside the first, receiving the English SMS.

### Before uploading

- No real chats, numbers, names, keys or the developer's home screen. Only Kyle and Rachel.
- The dialog in shot 3 is sharp and on screen long enough to read.
- Every translation is the app's real output.
- 60 s or less. Upload as Unlisted and check the link signed out.

## Common rejection causes and how we avoid them

| Cause | How we avoid it | Status |
| --- | --- | --- |
| **"Requested permissions do not match core functionality"** (the most common SMS rejection) | Declare only Default SMS handler. The listing's first lines say Transmit is a default SMS app (`store-listing.md`, proposed for 1.1.0), and the video shows it working as one. | Docs ready; listing to update |
| **Asking for SMS permissions before being the default** | The role dialog is the only way in; no `requestPermissions` for SMS anywhere. Check the build: no SMS permission in any runtime request, and nothing touches `content://sms` or `content://mms` without the role. | Spec; check in the build |
| **Not able to do the job of a default SMS app** ("a default SMS handler must be able to send text messages") | Android only offers the role to an app with the `SMS_DELIVER` and `WAP_PUSH_DELIVER` receivers, the `RESPOND_VIA_MESSAGE` service and a `SENDTO` activity for `sms:`, `smsto:`, `mms:` and `mmsto:`. Transmit also sends multipart SMS, MMS and group MMS, downloads MMS, and handles sent and failed status (spec, "Required"). Test it all on the emulator. | Spec; test on the emulator |
| **Still using SMS access after losing the role** | Role loss is detected at once and on every open. No reads, writes, sends or SMS notifications after it. Shot 8 of the video shows it. | Spec; test on the emulator |
| **The listing doesn't describe the SMS function** | The proposed description leads with it. Android's own requirement: "Your app must make its core functionality clear in the Play Store description." | Proposed in `store-listing.md` |
| **Video missing the feature, or can't be opened** | The script shows the real app, the role dialog, a text arriving translated and a reply going out. Unlisted, checked signed out. | Script ready; to record |
| **Reviewer can't reach the feature** (no SIM, free trial blocked) | The instructions give the emulator command, the review key path and a demo fallback. App access leads with the SMS path. | Docs ready |
| **No prominent disclosure before message text goes to the AI** (User Data policy: "These requirements also apply to third-party AI integrations") | Since 1.0.8 the free week starts on its own once set up. Right under Continue on "Make Transmit your texting app", the app shows "Your texts are translated · Privacy policy" (the policy linked); tapping Continue is the consent. It doesn't say AI: the owner's rule is that onboarding copy never mentions AI, so the linked privacy policy names the AI provider. The full note (`ai_disclosure_managed`) shows on the free week's failure step and on Plans. The Pair step ("Use RCS with Google Messages instead") has no note. A reviewer could still ask for the disclosure to say where texts go. | Built 2026-12-05 (owner's wording) |
| **Privacy policy or Data safety doesn't match** | Both updated for SMS mode in the same commit as this file. Deploy the Worker before submitting. | Drafted; not deployed |
| **SMS data used for something else** (ads, profiling, selling, uploading history: Spyware and User Data policies) | Only the text of messages being translated leaves the phone, straight to the AI provider, with speakers labelled "Me" or "Them". Never to Transmit's server, no ads, and Analytics events carry no message data. | True today; keep it so |
| **Extra permissions, from libraries or the old build** | Check the merged release manifest before uploading: the five SMS permissions plus `READ_PHONE_STATE` (no `WRITE_SMS` or `READ_PHONE_NUMBERS`, see step 1), and no call-log permission. | Check in the build |
| **Emergency texts held back** | Texts to emergency numbers are never gated by the paywall or translation (spec). | Spec; test on the emulator |
| **Publishing blocked while the declaration is pending** | Upload 1.1.0 only when everything is ready (`launch-checklist.md`, 1.1.0). Don't replace a pending release; that delays review. For an urgent fix meanwhile, a build without the SMS permissions gets a normal review (it drops SMS mode). | Process |
