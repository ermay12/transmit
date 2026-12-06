# Submitting 1.1.0 to Google Play

Every Play Console change for 1.1.0 (SMS mode), in order. Tick as you go. No secrets here: the review key is only in `~/.config/transmit/app-access-text-1.1.0.txt`. Background and reasons: `launch-checklist.md` §12 and `sms-permissions-declaration.md`.

**Ready (2026-12-05):**

- Bundle: `~/Downloads/transmit-1.1.0-268.aab` (versionName 1.1.0, versionCode 268, signed with the upload key).
- Video: `~/Downloads/transmit-1.1.0-sms-declaration.mp4` (55 s). Not `…-old.mp4`.
- App access text with the key: `~/.config/transmit/app-access-text-1.1.0.txt` (498 of 500 characters).
- Privacy policy and terms: live since 2026-12-05 (effective that day; Worker version `c3261d5e`). **Their URLs don't change**, so Play Console's privacy policy field stays as it is: `https://transmit.ermay12.workers.dev/privacy` (terms: `/terms`).

**Not changing:** the store listing (title, short description, full description, graphics: owner, 2026-12-05), content rating, target audience, ads, financial features, the foreground service declaration. No managed publishing: with no listing change, approval publishes the release directly, as before.

**Upload only when you're ready to submit.** From the moment a bundle with SMS permissions is on any track, nothing else can be published until the SMS declaration is approved.

**Done 2026-12-06: submitted at 00:38 ET** (sections 1 to 5, except the tag). The order used: YouTube upload, App access, Data safety check, the SMS declaration (already open because 263 was on internal testing), then the bundle and all three tracks by the Play Developer API. The API commit sent the release for review together with the saved declaration and App access ("What you've told us" in Publishing overview). Notes per step below; details in `launch-checklist.md` §12, steps 9 to 12 and 18.

## 1. App content → App access

- [x] Open the **"Demo mode"** entry (Sign in details). Replace "Any other information required to access your app" with the whole of `~/.config/transmit/app-access-text-1.1.0.txt`. Username and password stay empty. Save. (2026-12-06; matches the file.)

For reference, the text without the key:

```text
No login needed. Pick your languages. On "Make Transmit your texting app" tap Continue with SMS and make Transmit the default SMS app. Texts on the phone and new ones show translated. Reviewers can't use the free week: on "Turn on translation" (or Settings > Advanced) tap "Use my own AI key", choose OpenRouter, paste the key below, tap Save. No SIM? Long-press that heading for a demo inbox.

OpenRouter key for reviewers: [REVIEW KEY]
```

## 2. App content → Data safety

- [x] Open it and change nothing. Check that it still declares exactly these six types: Messages → **SMS or MMS** and **Other in-app messages** (collected, not shared, optional, App functionality), **Device or other IDs**, **Purchase history**, **App interactions** and **Approximate location**. Data encrypted in transit: Yes. Deletion requests: Yes. (2026-12-06: the six types, encryption and deletion are as listed, nothing changed. But the live form declares Messages as **shared** (App functionality), shown only under "Data shared", unlike `data-safety.md`. That predates 1.1.0 and was left as is: see `launch-checklist.md` §12, step 9.)
- SMS mode changes where texts come from, not what leaves the phone (`data-safety.md`, checked against the build). The new Analytics events are App interactions, already declared.

## 3. Upload the bundle

- [x] **Production** → Create new release → upload `transmit-1.1.0-268.aab`. Release name: `1.1.0 (268)`. (Done by the Play Developer API, since the browser can't upload an 18 MB file; release name `268 (1.1.0)`, as the API releases before it.)
- [x] Add the same bundle to **Open testing** and **Internal testing** (as with 1.0.9). (Same edit; 268 replaced 263 on internal testing.)
- Play then asks for the SMS declaration (next step) before the release can be sent. (It was already asking, because of 263, so the declaration was filled before the upload.)

## 4. App content → Sensitive app permissions → SMS and Call Log permissions

**As filled on 2026-12-06:** the live form had only core functionalities, one "Instructions for review" field (500 characters max), an optional video link and four confirmations. No description field and no restricted-access field, so the two long texts below weren't used. The instructions field has the App access text with the key (498 characters, from `~/.config/transmit/app-access-text-1.1.0.txt`).

- [x] **Permissions:** the form should list exactly `READ_SMS`, `RECEIVE_SMS`, `SEND_SMS`, `RECEIVE_MMS` and `RECEIVE_WAP_PUSH`. If it lists a call-log permission or `WRITE_SMS`, stop: the bundle isn't the checked one. (It listed exactly these five.)
- [x] **Core functionality:** tick only **Default SMS handler** (and any other core functionality usage while default handler). No exceptions.
- [ ] **Describe the core functionality / permission use** (if asked), 745 characters. (Not asked: no such field.)

```text
Transmit is a texting app for language learners. As the user's default SMS app, it sends and receives their SMS and MMS texts and shows each text translated into the language they're practicing, with a tutor that checks their replies. Reading, receiving and sending texts is the app's core function.

Transmit asks to become the default SMS app with Android's role dialog during setup, and never requests SMS permissions any other way. If the user chooses another texting app later, Transmit stops reading, saving and sending texts at once and offers to ask again. Users who don't want it as their SMS app can connect Google Messages instead (for RCS); then Transmit uses no SMS permissions. Translation can be turned off; texting keeps working.
```

- [ ] **Instructions for app review**, 1,226 characters. (Too long for the 500-character field; the App access text went there instead.)

```text
Use an Android 12+ phone or emulator that can receive texts. On the Android Emulator, send it a text with:
adb emu sms send 5550123 "Are we still on for dinner tonight?"

1. Open Transmit. Pick a language to practice (for example Spanish) and the one you speak (English). Tap Continue.
2. On "Make Transmit your texting app", tap Continue with SMS. Android asks to make Transmit the default SMS app: choose Transmit and tap Set as default.
3. Reviewers can't use the free week, so "Turn on translation" may show next: tap "Use my own AI key", choose OpenRouter, paste the key from the App access instructions and tap Save. The inbox opens with the texts on the phone, in Spanish.
4. Send a text to the device. Transmit saves it, notifies you and shows it in Spanish. Tap it to see the original.
5. Reply in Spanish (the check icon gives feedback) and tap Send. It goes out as a normal SMS, in English.
6. To see the app when it isn't the default: Settings > Apps > Default apps > SMS app > Messages. Transmit stops reading and sending texts and shows "Connect Google Messages", with "Keep using SMS in Transmit" to ask again.

No SIM: long-press the heading in step 2 for a demo inbox with sample chats. It uses no SMS access.
```

- [x] **Video:** upload `~/Downloads/transmit-1.1.0-sms-declaration.mp4` to YouTube as **Unlisted** (not Private), marked "No, it's not made for kids". Open the link in a signed-out window to check it plays, then paste the `youtu.be` link. (Title "Transmit – SMS mode demo for Google Play review"; plays signed out.)
- [x] **Access to restricted content:** "All or some functionality is restricted". Username and password empty. Paste the same text as step 1, from `~/.config/transmit/app-access-text-1.1.0.txt`. (No separate field: the text is in "Instructions for review".)
- [x] Tick both confirmations. Save. (There were four: accurate; only approved uses; data used only for the app's functionality; clear disclosure per the Prominent Disclosure Requirement. All ticked, saved.)

## 5. Release notes and review

- [x] In the production release (and the testing ones), "What's new" for en-US:

```text
Adds an SMS/MMS only mode. Privacy policy updated.
```

- [x] Your usual rollout percentage. Save, then **Publishing overview → Send changes for review**. (Full rollout. The API commit sent it for review at 00:38 ET on 2026-12-06, with the declaration and App access included.)
- [ ] Tag the bundle's commit `play-1.1.0-268` (push only with your OK).
- During review (Google says it "can take up to several weeks"): don't replace or halt the release, which delays it. An urgent fix meanwhile needs a build without the SMS permissions and 1.0.9's App access text back (`launch-checklist.md` §12, step 14). A rejection email goes to the account owner: fix, then resubmit the form.

## 6. After approval

- [ ] Without managed publishing, 1.1.0 goes out by itself. If Publishing overview still shows changes waiting, press **Publish changes**.
- [ ] **Google Analytics** → Admin → Custom definitions → Create custom dimension, for each (names as the app sends them):

| Dimension name | Scope | Event parameter / user property |
| --- | --- | --- |
| Mode | User | `mode` (sms, rcs, connect, none) |
| Paired mode | Event | `mode` (on `paired`: sms or rcs) |
| From | Event | `from` (`sms_role_*`: onboarding or connect; `rcs_setup_opened_messages`: inbox or settings) |
| Via | Event | `via` (`sms_role_requested`: dialog or settings) |
| Opened | Event | `opened` (`rcs_setup_opened_messages`: messages, or play when Google Messages isn't installed) |
| Switched | Event | `switched` (`rcs_setup_returned`: yes or no) |

  `method` on `paired` (google, or sms_role from 1.1.0) has been sent since 1.0.3: register it too ("Paired method", Event) if it isn't already. The new events themselves (`sms_role_requested`, `sms_role_granted`, `sms_role_denied`, `sms_role_lost`, `rcs_banner_tapped`, `rcs_setup_opened_messages`, `rcs_setup_returned`) need no setup.
- **Google Ads:** the `paired` conversion keeps its name and now also counts a new user who makes Transmit their texting app and reaches the inbox (`mode` = sms), still once per install. Expect more `paired` per install than with Google pairing alone; keep that in mind before making it a primary goal.
- [ ] Record the submission and approval dates and how long review took in `launch-checklist.md` §12, step 18.
