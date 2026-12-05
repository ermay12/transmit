# SMS mode on a real phone (Transmit Test)

How to try SMS mode on the owner's phone without touching the Play copy of Transmit. Only with the owner present and their explicit OK at the time: it changes the phone's default SMS app, which the standing phone rules (`docs/launch/agent-handoff.md`) otherwise forbid.

## The build

`smstest` is the debug build as **Transmit Test** (`com.ermay12.transmit.smstest`), so it installs beside the Play copy (`com.ermay12.transmit`), which keeps its data and its Google Messages pairing.
- Debug behavior: the fake AI access (the free week starts by itself; translations come back as the original text marked "≈", and nothing leaves the phone) and the debug panels at the bottom of Settings.
- No analytics: Firebase is deactivated in its manifest and never turned on, so nothing reaches Google Analytics.
- Its own content-provider authorities (`com.ermay12.transmit.smstest.*`), notification channels and storage.

Build and install (always name the phone; `./gradlew installSmstest` installs on every connected device):

```sh
./gradlew :app:assembleSmstest
adb -s <serial> install app/build/outputs/apk/smstest/app-smstest.apk
```

- The APK is `app/build/outputs/apk/smstest/app-smstest.apk`. versionCode is the commit count: to install an older build over a newer one, uninstall Transmit Test first.
- Install with adb only. Android 15+ can block a sideloaded app (from a browser or Files) from becoming the default SMS app ("Restricted setting"); adb installs weren't blocked on the emulator.
- Real translations, optional and the owner's call: Settings → Advanced → "Use my own AI key", OpenRouter, a `transmit-*` key typed in from `~/.config/transmit/` in a subshell. The text of the chats on screen then goes to OpenRouter.

## Rules for the session

- **Never tap "Connect" (Connect Google Messages) or "Use RCS with Google Messages instead" in Transmit Test.** Google Messages allows one web session: pairing Transmit Test would sign the real Transmit out.
- **Only uninstall `com.ermay12.transmit.smstest`.** Never touch the Play copy.
- **The owner sends.** Every text, photo, reaction and reply goes to a person who agreed to the test (the owner's second phone, or someone present). No sends in other chats.
- **Transmit Test changes the phone's real message store.** Opening a chat marks it read. Don't delete, archive or block anything.
- **Reports:** counts and pass/fail only. Never message text, contact names or phone numbers. Screenshots and logs stay on the Mac and are deleted after; none go in the repo.
- **While Transmit Test is the default**, Google Messages turns RCS off and may stop relaying to its web session. Expect RCS texts to the owner to wait or come as SMS, and the real Transmit to stop getting new texts until Google Messages is the default again. Keep the session short.

## Checklist (about an hour)

Before: note who holds the role (`adb -s <serial> shell cmd role get-role-holders android.app.role.SMS`: Google Messages), and that the real Transmit is connected. Once Transmit Test is open, capture its log only: `adb -s <serial> logcat --pid=$(adb -s <serial> shell pidof com.ermay12.transmit.smstest) > <scratch file>`.

| # | Step (time) | Pass when |
|---|---|---|
| 1 | **Role** (5 min). Open Transmit Test from the launcher. Languages, then "Make Transmit your texting app" (the note "Your texts are translated · Privacy policy" under Continue). Continue → "Set Transmit Test as your default SMS app?" → pick **Transmit Test** (not Messages; if a plain "Transmit" is listed, not that either) → Set as default. | The inbox opens with no other prompts. The role holder is `com.ermay12.transmit.smstest`. |
| 2 | **Own number** (1 min). Find `Own numbers:` in the log. | It reads "1 of 1 SIMs" (or "N of N"). Record the counts only; the number is never logged. "0" means the carrier SIM doesn't report it, and it's learned from the first group MMS. |
| 3 | **Inbox and history** (10 min). Scroll the inbox; open a few 1:1 chats, including one that was RCS. | Names and photos show. Previews and visible messages translate (≈ or real). RCS history mirrored by Google Messages shows as ordinary messages; older MMS pictures show. |
| 4 | **Dual SIM** (1 min), if the phone has two. Long-press a message → Details. | The SIM row names the right SIM. |
| 5 | **Incoming SMS** (5 min). The partner sends a short text. | Notification with its translation, the chat updates, the inbox row moves up. |
| 6 | **Incoming MMS photo** (5 min). The partner sends a photo (an iPhone may need "Send as Text Message", since RCS is off). | It downloads by itself, shows in the chat and notifies. |
| 7 | **Send SMS** (3 min). The owner replies in the partner's chat. | Sent status; it arrives. |
| 8 | **Send MMS photo** (3 min). | Sent status; the picture arrives. |
| 9 | **Group MMS** (5 min), only in a group whose members agreed. Receive one, send one. | One group chat (not a chat per person). Its people don't include the owner. |
| 10 | **Notification reply** (3 min). Reply and mark read from a notification. | The reply is sent and shows in the chat; the chat is read. |
| 11 | **Tapbacks** (3 min). The partner reacts to a message (Google or iPhone reaction, sent as SMS); the owner reacts to one. | The incoming one shows as an emoji on its message with a reaction notification. The owner's goes out as a "Liked “…”" style text. |
| 12 | **Turn on RCS and back** (10 min). Tap the inbox banner → Turn on RCS (step 1 and the button read "Open Messages") → Google Messages opens and asks to be the default → yes → back to Transmit Test. | Connect Google Messages shows (also after closing and reopening the app). **Don't tap Connect.** Tap "Keep using SMS in Transmit" → role dialog → Transmit Test → the SMS inbox, including texts that came meanwhile. |
| 13 | **Cleanup** (5 min). Below. | Google Messages is the default, Transmit Test is gone, the real Transmit works. |

## Cleanup

1. Give the role back: open Google Messages and accept its prompt to be the default, or Settings → Apps → Default apps → SMS app → Messages, or `adb -s <serial> shell cmd role add-role-holder android.app.role.SMS com.google.android.apps.messaging`. Check with `cmd role get-role-holders android.app.role.SMS`.
2. Uninstall: `adb -s <serial> uninstall com.ermay12.transmit.smstest`. `adb -s <serial> shell pm list packages | grep transmit` lists only `com.ermay12.transmit`.
3. In Google Messages, RCS chats come back as Connected (Settings → RCS chats; it can take a few minutes).
4. Open the real Transmit: it's connected, and a new test text arrives.
5. Delete the session's screenshots and log captures.

Texts Transmit Test sent or received stay in the phone's message store, so Google Messages and the real Transmit show them afterwards.
