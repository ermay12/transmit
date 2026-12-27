**Approved by the developer on 2026-11-19: all copy in this file, as it stands at 1.0.0-beta6 (3e29e19).** Copy changed after that needs a new review.

## Next version: RCS turned off (2026-12-26)

**Not yet reviewed.**

| Where | String resource | English text |
| --- | --- | --- |
| RCS mode: an RCS group or business chat while RCS is off, in place of the compose bar | `rcs_off_read_only` | You can't message this RCS chat while RCS is off in Google Messages |
| Under that, and under SMS mode's `rcs_chat_read_only`: the button | `rcs_chat_text_instead` | Text this group by SMS/MMS |
| When Google Messages opens the RCS group again instead (`GmBridge.threadFor`) | | Google Messages opened the RCS chat instead. Start the SMS/MMS group there, and it will show up here. |

## 1.2.0: the free plan (2026-12-16)

The free week's strings are gone; rows below that still name it (`access_start_trial`, `trial_failed_*`, `banner_trial_*`, `banner_free_week_*`, `allowance_trial*`, `ended_free_week`…) are history. The owner's rule: **no app copy says "free" or mentions cost**, except the one-time notification (`CopyTest.onlyTheNewsSaysFree`). The notification is the owner's wording. The owner saw the rest in screenshots on 2026-12-16, but hasn't approved it line by line.

| Where | String resource | English text |
| --- | --- | --- |
| Home banner, chat sheet, chat strip: the button that turns translation on | `access_turn_on` | Turn on |
| Home banner, Plans and the used-up dialog | `access_week_used` | You've used this week's translations |
| A copy not installed from Google Play | `play_needed_translate` | Translation needs Transmit installed from Google Play. |
| Turning translation on failed | `turn_on_failed_title` | Couldn't turn on translation |
| Turning translation on failed: the device isn't supported | `turn_on_failed_device` | Translation on this device needs a subscription. |
| Turning translation on failed: too many attempts | `turn_on_failed_rate_limited` | Too many attempts from this network. Try again later. |
| Turning translation on failed: already running | `turn_on_failed_busy` | Still working on it. Try again in a moment. |
| Turning translation on failed: anything else | `turn_on_failed_other` | Translation couldn't be turned on right now. Try again later. |
| On a message or draft that couldn't be translated | `ai_week_used` | You've used this week's translations. |
| Sheet when translation is off | `block_off_body` | Turn it on to read your messages in the language you're practicing and get help with your replies. |
| Sheet when the week is used up (%1$s: "Sunday", or the time on the day itself) | `block_week_resets` | You can translate again from %1$s. A plan gives you more translations each month. |
| Chat strip while it turns on | `strip_starting` | Turning on translation… |
| Home banner while it turns on | `banner_starting` | Turning on… |
| Home banner when translation is off | `banner_off_body` | Read your texts in the language you're practicing. |
| Home banner when the week is used up | `banner_week_resets` | You can translate again from %1$s. |
| Settings, for everyone without a plan | `settings_plans` | Transmit plans |
| Settings, under "Transmit plans" | `settings_plans_summary` | For people who translate a lot |
| Settings, under "Transmit plans" when the week is used up | `settings_week_used` | You've used this week's translations. You can translate again from %1$s. |
| Settings → Advanced, with an own key | `settings_switch_to_managed` | Stop using my own key |
| Settings → Advanced, with an own key | `settings_switch_to_managed_summary` | Transmit can translate without one |
| Plans, without a subscription | `plans_headline_free` | Get more translations |
| Plans, without a subscription | `plans_free_compared` | You have around 300 translations a week now. A plan gives you more. |
| Android's notification settings | `notify_plan_channel_description` | News about your plan |
| One-time notification (owner's wording) | `notify_free_title` | Transmit is now free for everyone |
| One-time notification (owner's wording) | `notify_free_body` | No subscription or trial needed anymore |

## 1.1.0: SMS mode

**Not yet reviewed (SMS mode, 1.1.0, 2026-12-05, branch `sms-mode`):** the new first run, the SMS inbox's banner, Turn on RCS and Connect Google Messages. Draft copy from `docs/product/sms-mode.md`. Connect Google Messages reuses the approved pairing-step lines (`onboarding_pair_sign_in`, `onboarding_pair_emoji`, `onboarding_pair_return`, `onboarding_pair_connect`), and Turn on RCS reuses `onboarding_pair_return` and `action_not_now`; only the strings below are new. Owner's rule: no onboarding copy mentions AI.

**Owner-approved 2026-12-05** (marked below): step 2's button reads "Continue with SMS" (`onboarding_sms_continue`; the other steps keep `onboarding_continue`, "Continue"); the note under it (`onboarding_translation_note`, "Your texts are translated · Privacy policy") is removed, string and all; the banner and Settings' Turn on RCS subtitle read "You will miss RCS group chats until you set up RCS"; and the sign-in step reads "Sign in to the Google account that Google Messages uses" on Connect Google Messages and on onboarding's Pair step, which share the string. The Pairing screen's own line (`pair_step_sign_in`) is a separate string; the owner had it match on 2026-12-06, after 1.1.0 (268) was submitted, so it ships in the release after 1.1.0.

| Screen | String resource | English text |
| --- | --- | --- |
| Onboarding step 2: texting app (long-press the heading for the demo) | `onboarding_sms_title` | Make Transmit your texting app |
| Onboarding step 2: texting app (%1$s is the practice language in English, e.g. "Spanish") | `onboarding_sms_body` | See your texts in %1$s right away. |
| Onboarding step 2: texting app (opens Android's default-SMS-app dialog; owner-approved 2026-12-05) | `onboarding_sms_continue` | Continue with SMS |
| Onboarding step 2: texting app (leads to the pairing step) | `onboarding_sms_rcs_instead` | Use RCS with Google Messages instead |
| Onboarding step 2: texting app, while the free week starts | `onboarding_setting_up` | Turning on translation… |
| SMS inbox banner (tappable, one sentence; may wrap to two lines; owner-approved 2026-12-05) | `rcs_banner` | You will miss RCS group chats until you set up RCS |
| Settings in SMS mode (replaces the Google Messages row) | `rcs_title` | Turn on RCS |
| Settings in SMS mode (the row's subtitle; owner-approved 2026-12-05) | `rcs_banner` | You will miss RCS group chats until you set up RCS |
| Turn on RCS | `rcs_title` | Turn on RCS |
| Turn on RCS (step 1, and the button, which opens Google Messages) | `rcs_open_messages` | Open Messages |
| Turn on RCS (step 1, and the button, when Google Messages can't be opened; the button opens its Play listing) | `rcs_get_messages` | Get Google Messages |
| Turn on RCS (step 2) | `rcs_step_default` | Set Messages as your default SMS app |
| Turn on RCS (step 3) | `onboarding_pair_return` | Come back to Transmit |
| Turn on RCS | `action_not_now` | Not now |
| Connect Google Messages (SMS mode after another app became the default SMS app) | `connect_gm_title` | Connect Google Messages |
| Connect Google Messages (new body; RCS mode's Pair screen keeps `onboarding_pair_body`) | `connect_gm_body` | Connect Transmit to Google Messages to get all your texts, including RCS. |
| Connect Google Messages (owner-approved 2026-12-05) | `onboarding_pair_sign_in` | Sign in to the Google account that Google Messages uses |
| Connect Google Messages | `onboarding_pair_emoji` | Tap the matching emoji in Google Messages |
| Connect Google Messages | `onboarding_pair_return` | Come back to Transmit |
| Connect Google Messages | `onboarding_pair_connect` | Connect |
| Connect Google Messages (asks for the default-SMS-app role again) | `connect_gm_keep_sms` | Keep using SMS in Transmit |
| Onboarding step 2 and Connect Google Messages, a small link under the buttons once the user came back without making Transmit the default SMS app (Android's dialog refused, or not shown); opens Settings' Default apps | `sms_role_choose_in_settings` | Choose in Settings |
| Connect Google Messages (under the buttons while a pairing kept from before is tried; the inbox opens if it works) | `connect_gm_reconnecting` | Connecting to Google Messages… |
| Chat, in place of the compose bar, in an RCS group or business chat in SMS mode (Google Messages kept it in the phone's store; SMS can't reach it). "Turn on RCS" (`rcs_title`) follows as the link: "RCS chats can't be answered by SMS · Turn on RCS". Also the error if a share or notification reply tries | `rcs_chat_read_only` | RCS chats can't be answered by SMS |
| Inbox, chat title and sender name in SMS mode for a business chat whose agent id gives no readable name (in code, `RcsAddresses.BUSINESS_LABEL`; a readable one shows as the name, e.g. "Acme Bank") | (code) | Business chat |
| Same, for an RCS group whose people can't be read from its messages (in code, `RcsAddresses.GROUP_LABEL`; otherwise its people's names show, as for any group) | (code) | RCS group |

**Needs review (1.0.0-beta7, 2026-11-20):** three new strings, each marked "(new in beta7)" below, and one removed:
- `purchase_play_updating`: when Google Play says a plan is already owned, the app now restores; this shows only if nothing active is found. It replaces `purchase_already_owned` ("You already have this plan. Manage it in Google Play."), which an ended subscriber saw while Play's list was out of date. Wording from product.
- `onboarding_connect_unchanged` and `onboarding_connect_private`: two lines on onboarding step 2, which looked half empty. They repeat claims already made in `pair_intro`, the store description and the privacy policy; nothing new is claimed.

**Needs review (simplified onboarding, 2026-12-02):** step 2 is now "Pair with Google Messages", and the free-week screen shows only when the free week can't start. The pairing step's copy was approved in chat on 2026-12-01 (`onboarding_pair_*`). New and not yet reviewed, each marked "(new in 1.0.8)" below: `onboarding_setting_up`, the free-week notice (`banner_free_week_days`, `banner_free_week_last`, `banner_see_plans`), the notifications banner (`banner_alerts_off`, `banner_alerts_off_body`, `banner_alerts_turn_on`; it was hardcoded as "Notifications are off" / "You won't be alerted to new messages" / "Turn on") and New chat's contacts row (`new_chat_contacts`, `new_chat_contacts_allow`). Removed: `onboarding_connect_title`, `onboarding_connect_body`, `onboarding_connect_unchanged`, `onboarding_connect_private`, `onboarding_connect`, `onboarding_later` and `onboarding_permissions`.

Reflects commit 246e412, plus the strings for switching Plus to Transmit (added on top of ff86e3f), and the Play compliance strings: the privacy policy link, the AI disclosures, the auto-renew line and the reviewer demo (added on top of fa4eeb4), the 1.0.0-beta5 plan changes: no Keep Plus, one calm message for any Google Play error, and plans whose renewal is off (added on top of 5a55df4), and the 1.0.0-beta6 changes: Google Play's refusal of a new subscription says nothing was charged, and a chat's strip for a used-up month carries the next step (added on top of 59bc079).

The privacy policy link (`privacy_policy`) opens https://transmit.ermay12.workers.dev/privacy. Where it follows a disclosure, the two read as one paragraph, the link last. The demo's sample messages are in `app/src/main/java/app/transmit/demo/DemoChats.kt`, not in strings.xml, since they're content rather than copy.

| Screen | String resource | English text |
| --- | --- | --- |
| App | `app_name` | Transmit |
| Onboarding: what you practice | `onboarding_practice_title` | What are you practicing? |
| Onboarding: what you practice | `onboarding_practice_body` | Texts from friends arrive in the language you're practicing. Your replies reach them in the language you speak. |
| Onboarding: what you practice | `onboarding_practicing` | I'm practicing |
| Onboarding: what you practice | `onboarding_speak` | I speak |
| Onboarding: what you practice | `onboarding_level` | Your level |
| Onboarding: what you practice | `onboarding_change` | Change |
| Onboarding: what you practice | `onboarding_continue` | Continue |
| Onboarding: pair | `pair_title` | Pair with Google Messages |
| Onboarding: pair (approved 2026-12-01) | `onboarding_pair_body` | You must connect Transmit to Google Messages to send and receive texts. |
| Onboarding: pair (approved 2026-12-01; this wording owner-approved 2026-12-05) | `onboarding_pair_sign_in` | Sign in to the Google account that Google Messages uses |
| Onboarding: pair (approved 2026-12-01) | `onboarding_pair_emoji` | Tap the matching emoji in Google Messages |
| Onboarding: pair (approved 2026-12-01) | `onboarding_pair_return` | Come back to Transmit |
| Onboarding: pair (approved 2026-12-01) | `onboarding_pair_connect` | Connect |
| Onboarding: pair, back from pairing | `onboarding_connected` | Connected to Google Messages |
| Onboarding: pair, while the free week starts (new in 1.0.8) | `onboarding_setting_up` | Turning on translation… |
| Onboarding: pair, already paired | `onboarding_continue` | Continue |
| Onboarding: pair (accessibility action on the heading, which opens the demo when long-pressed) | `demo_open` | Open the demo |
| Demo inbox | `demo_label` | Demo (shown as DEMO) |
| Demo inbox | `demo_title` | Sample chats |
| Demo inbox | `demo_exit` | Exit demo |
| Demo inbox | `demo_banner_title` | You're in the demo |
| Demo inbox | `demo_banner_body` | These chats are samples, so nothing you send here reaches anyone. Translation and the tutor work as they do in your own chats. |
| Demo chat (top bar, under the name) | `demo_label` | Demo (shown as DEMO) |
| Onboarding: turn on translation (only when the free week can't start) | `turn_on_title` | Turn on translation |
| Onboarding: turn on translation (only when the free week can't start) | `onboarding_translation_body` | Read every message in the language you're practicing, and reply with confidence. |
| Onboarding: turn on translation (only when the free week can't start) | `onboarding_benefit_translate` | Translations as you chat |
| Onboarding: turn on translation (only when the free week can't start) | `onboarding_benefit_tutor` | A tutor that checks your replies |
| Onboarding: turn on translation (only when the free week can't start) | `onboarding_benefit_explain` | Words and grammar explained |
| Onboarding: turn on translation (only when the free week can't start) | `access_start_trial` | Start your free week |
| Onboarding: turn on translation (only when the free week can't start) | `access_trial_subtext` | 7 days free. No card needed. |
| Onboarding: turn on translation (only when the free week can't start) | `ai_disclosure_managed` | Messages you translate, listen to or ask the tutor about are sent to our AI provider to process them. They aren't stored or used for training. |
| Onboarding: turn on translation (only when the free week can't start) | `privacy_policy` | Privacy policy |
| Onboarding: turn on translation (only when the free week can't start) | `access_own_key` | Use my own AI key |
| Onboarding: turn on translation (only when the free week can't start) | `action_not_now` | Not now |
| Onboarding: turn on translation, not from Play | `play_get` | Get Transmit on Google Play |
| Onboarding: turn on translation, not from Play | `play_needed_free_week` | The free week needs Transmit installed from Google Play. |
| Onboarding: turn on translation, not from Play | `access_own_key` | Use my own AI key |
| Onboarding: turn on translation, not from Play | `action_not_now` | Not now |
| Onboarding: turn on translation, not from Play | `privacy_policy` | Privacy policy |
| Pairing | `pair_title` | Pair with Google Messages |
| Pairing | `pair_intro` | Transmit sends and receives through Google Messages on this phone, the same way Messages for Web does. Nothing changes for the people you text. |
| Pairing | `pair_step_sign_in` | Sign in to the Google account that Google Messages uses (owner, 2026-12-06; after 1.1.0) |
| Pairing | `pair_step_confirm` | Google Messages asks you to confirm: tap the emoji Transmit shows |
| Pairing | `pair_sign_in` | Sign in with Google |
| Pairing | `pair_finding_phone` | Finding your phone… |
| Pairing | `pair_tap_emoji` | Open Google Messages and tap |
| Pairing | `pair_emoji_explained` | Google Messages shows a pairing request with a few emoji. Pick this one to link Transmit. |
| Pairing | `pair_open_messages` | Open Google Messages |
| Pairing | `pair_waiting` | Waiting for you to confirm… |
| Pairing | `pair_use_qr` | Pair with a QR code instead |
| Pairing | `pair_use_qr_note` | Needs a second screen to show the code on |
| Pairing | `action_try_again` | Try again |
| Pairing | `pair_sign_in_again` | Sign in again |
| Pairing: sign-in left incomplete (new in 1.2.0, not reviewed) | `pair_sign_in_incomplete` | The Google sign-in didn't finish. Sign in again. |
| Pairing: Google's bot check didn't pass (new in 1.2.0, reworded for the bot check Transmit now runs, not reviewed) | `pairingFailure` in `GmBridge.kt` | Google's extra security check didn't pass. Try again, or try again later. |
| Pairing: refused, account not allowed (new in 1.2.0, not reviewed) | `pairingFailure` in `GmBridge.kt` | Google doesn't let this account connect to Google Messages. This happens with work, school and supervised accounts. |
| Pairing: QR code | `pair_qr_intro` | Show this code on another screen if you're using Transmit on the same phone as Google Messages. |
| Pairing: QR code | `pair_qr_step_open` | Open Google Messages on your phone |
| Pairing: QR code | `pair_qr_step_device_pairing` | Tap your profile picture, then Device pairing |
| Pairing: QR code | `pair_qr_step_scan` | Tap QR code scanner and point it at this code |
| Pairing: QR code | `pair_qr_share` | Share code |
| Pairing: QR code | `pair_qr_share_chooser` | Show the pairing code on another screen |
| Pairing: QR code | `pair_use_google` | Sign in with Google instead |
| Connection banner (Home, chat) | `pair_title` | Pair with Google Messages |
| Connection banner (Home, chat) | `bridge_unpaired_body` | Needed to send and receive |
| Connection banner (Home, chat) | `bridge_pair` | Pair |
| Connection banner (Home, chat) | `bridge_logged_out_title` | Disconnected from Google Messages |
| Connection banner (Home, chat) | `bridge_inactive_title` | Messages for Web is open elsewhere |
| Connection banner (Home, chat) | `bridge_inactive_body` | Google Messages talks to one at a time |
| Connection banner (Home, chat) | `bridge_use_here` | Use here |
| Connection banner (Home, chat) | `bridge_phone_title` | Your phone isn't responding |
| Connection banner (Home, chat) | `bridge_phone_body` | Check that it's on and online |
| Free week couldn't start (onboarding, plan card, chat sheet, dialog) | `trial_failed_title` | Couldn't start your free week |
| Free week couldn't start (onboarding, plan card, chat sheet, dialog) | `trial_failed_already_used` | This device has already used its free week. |
| Free week couldn't start (onboarding, plan card, chat sheet, dialog) | `trial_failed_device` | This device isn't supported for the free week. |
| Free week couldn't start (onboarding, plan card, chat sheet, dialog) | `play_needed_free_week` | The free week needs Transmit installed from Google Play. |
| Free week couldn't start (onboarding, plan card, chat sheet, dialog) | `trial_failed_full` | Today's free weeks are all taken. Try again tomorrow. |
| Free week couldn't start (onboarding, plan card, chat sheet, dialog) | `trial_failed_rate_limited` | Too many attempts from this network. Try again later. |
| Free week couldn't start (onboarding, plan card, chat sheet, dialog) | `ai_no_connection` | No connection. Check your internet and try again. |
| Free week couldn't start (onboarding, plan card, chat sheet, dialog) | `trial_failed_busy` | Still working on it. Try again in a moment. |
| Free week couldn't start (onboarding, plan card, chat sheet, dialog) | `trial_failed_other` | Your free week couldn't start right now. Try again later. |
| Free week couldn't start (onboarding, plan card, chat sheet, dialog) | `plan_subscribe` | Subscribe |
| Free week couldn't start (onboarding, plan card, chat sheet, dialog) | `play_get` | Get Transmit on Google Play |
| Free week couldn't start (onboarding, plan card, chat sheet, dialog) | `action_try_again` | Try again |
| Free week couldn't start (onboarding, plan card, chat sheet, dialog) | `access_own_key` | Use my own AI key |
| Settings plan card: no AI | `translation_off` | Translation is off |
| Settings plan card: no AI | `plans_benefits` | Translations as you chat, and a tutor for your replies. |
| Settings plan card: no AI | `access_start_trial` | Start your free week |
| Settings plan card: no AI | `access_trial_subtext` | 7 days free. No card needed. |
| Settings plan card: no AI | `access_own_key` | Use my own AI key |
| Settings plan card: no AI, not from Play | `translation_off` | Translation is off |
| Settings plan card: no AI, not from Play | `plans_benefits` | Translations as you chat, and a tutor for your replies. |
| Settings plan card: no AI, not from Play | `play_get` | Get Transmit on Google Play |
| Settings plan card: no AI, not from Play | `play_needed_free_week` | The free week needs Transmit installed from Google Play. |
| Settings plan card: no AI, not from Play | `access_own_key` | Use my own AI key |
| Settings plan card: free week | `settings_plan_trial_days (one)` | Free week · %d day left |
| Settings plan card: free week | `settings_plan_trial_days (other)` | Free week · %d days left |
| Settings plan card: free week | `allowance_trial` | Your free week's AI |
| Settings plan card: free week | `allowance_trial_used` | %1$d%% of your free week's AI used |
| Settings plan card: free week | `allowance_resets` | Resets %1$s |
| Settings plan card: free week | `plan_subscribe` | Subscribe |
| Settings plan card: ended | `ended_free_week` | Your free week has ended |
| Settings plan card: ended | `ended_subscription` | Your subscription has ended |
| Settings plan card: ended | `access_keep_going` | Subscribe to keep translating and getting help with your replies. |
| Settings plan card: ended | `plan_subscribe` | Subscribe |
| Settings plan card: ended, not from Play | `ended_free_week` | Your free week has ended |
| Settings plan card: ended, not from Play | `ended_subscription` | Your subscription has ended |
| Settings plan card: ended, not from Play | `access_keep_going` | Subscribe to keep translating and getting help with your replies. |
| Settings plan card: ended, not from Play | `play_get` | Get Transmit on Google Play |
| Settings plan card: ended, not from Play | `play_needed_subscribe` | Subscriptions need Transmit installed from Google Play. |
| Settings plan card: ended, not from Play | `access_own_key` | Use my own AI key |
| Settings plan card: no AI, free week, ended (from Play) | `plan_restore` | Restore purchase |
| Settings plan card: no AI, free week, ended (from Play) | `plan_restoring` | Restoring… |
| Settings plan card: own key | `settings_plan_byok` | Using your own AI key |
| Settings plan card: own key | `settings_plan_byok_detail` | %1$s · models, budgets and usage are under Advanced |
| Settings plan card: own key | `settings_plan_byok_advanced` | Advanced settings |
| Settings: Translation | `settings_translation` | Translation |
| Settings: Translation | `settings_translation_off_caption` | These apply once translation is on. |
| Settings: Translation | `settings_auto_translate_contacts` | Auto-translate contacts |
| Settings: Translation | `settings_auto_translate_contacts_summary` | Chats with people in your contacts |
| Settings: Translation | `settings_auto_translate_unknown` | Auto-translate unknown numbers |
| Settings: Translation | `settings_auto_translate_unknown_summary` | Chats with numbers not in your contacts |
| Settings: Translation | `settings_translate_sent` | Translate my sent messages |
| Settings: Subscription (subscribers) | `settings_subscription` | Subscription |
| Settings: Subscription (subscribers) | `plan_standard_name` | Transmit |
| Settings: Subscription (subscribers) | `plan_plus_name` | Transmit Plus |
| Settings: Subscription (subscribers) | `plan_renews` | Renews %1$s |
| Settings: Subscription (subscribers) | `settings_subscription_in_use` | In use on another device |
| Settings: Subscription (subscribers) | `settings_subscription_ai_used` | %1$d%% AI used |
| Settings: Subscription, Plus switching to Transmit | `plan_plus_name` | Transmit Plus |
| Settings: Subscription, Plus switching to Transmit | `plan_switches_on` | Switches to Transmit on %1$s |
| Settings: Subscription, Plus switching to Transmit | `settings_subscription_ai_used` | %1$d%% AI used |
| Settings: Subscription, renewal turned off in Google Play (under "Transmit Plus" or "Transmit") | `plan_ends` | Ends %1$s |
| Settings: Advanced | `settings_advanced` | Advanced |
| Settings: Advanced | `access_own_key` | Use my own AI key |
| Settings: Advanced | `settings_own_key_summary` | Pay an AI provider such as OpenAI or Google yourself |
| Settings: Advanced, own key | `settings_ai_provider` | AI provider |
| Settings: Advanced, own key | `settings_base_url` | Base URL |
| Settings: Advanced, own key | `settings_api_key` | API key |
| Settings: Advanced, own key | `settings_api_key_not_set` | Not set |
| Settings: Advanced, own key | `settings_translation_model` | Translation model |
| Settings: Advanced, own key | `settings_tutor_model` | Tutor model |
| Settings: Advanced, own key | `settings_choose_model` | Choose a model |
| Settings: Advanced, own key | `settings_budget_contacts` | Contacts |
| Settings: Advanced, own key | `settings_budget_unknown` | Unknown numbers |
| Settings: Advanced, own key | `settings_budget_spent` | %1$s of %2$s this month |
| Settings: Advanced, own key | `settings_budget_per_chat` | Per chat, monthly |
| Settings: Advanced, own key | `settings_context_messages` | Context messages |
| Settings: Advanced, own key | `settings_context_messages_summary` | Earlier messages sent with each request |
| Settings: Advanced, own key | `settings_usage` | Usage |
| Settings: Advanced, own key | `settings_usage_summary` | What your key spent this month, by feature and chat |
| Settings: Advanced, own key | `settings_switch_to_managed` | Switch to a Transmit subscription |
| Settings: Advanced, own key | `settings_switch_to_managed_summary` | No key or AI settings to look after |
| Settings: footer (next to Source code) | `privacy_policy` | Privacy policy |
| Own-key dialog (onboarding, plan card, Advanced) | `access_own_key` | Use my own AI key |
| Own-key dialog (onboarding, plan card, Advanced) | `own_key_body` | Pay your AI provider directly. Pick one and paste a key from it. |
| Own-key dialog (onboarding, plan card, Advanced) | `settings_base_url` | Base URL |
| Own-key dialog (onboarding, plan card, Advanced) | `own_key_label` | %1$s key |
| Own-key dialog (onboarding, plan card, Advanced) | `own_key_checking` | Checking… |
| Own-key dialog (onboarding, plan card, Advanced) | `own_key_saved` | Key %1$s is saved. Paste another to replace it. |
| Own-key dialog (onboarding, plan card, Advanced) | `own_key_stored` | Stored encrypted on this device only. |
| Own-key dialog (onboarding, plan card, Advanced) | `own_key_get` | Get a key |
| Own-key dialog (onboarding, plan card, Advanced) | `own_key_use_saved` | Use saved key |
| Own-key dialog (onboarding, plan card, Advanced), %1$s is the provider's name | `ai_disclosure_own_key` | Messages you translate, listen to or ask the tutor about are sent to %1$s to process them. Its terms say whether they're stored or used for training. |
| Own-key dialog (onboarding, plan card, Advanced), OpenAI-compatible provider | `ai_disclosure_own_key_custom` | Messages you translate, listen to or ask the tutor about are sent to the provider you choose to process them. Its terms say whether they're stored or used for training. |
| Own-key dialog (onboarding, plan card, Advanced) | `privacy_policy` | Privacy policy |
| Own-key dialog (onboarding, plan card, Advanced) | `action_save` | Save |
| Own-key dialog (onboarding, plan card, Advanced) | `action_cancel` | Cancel |
| Own-key dialog (onboarding, plan card, Advanced) | `own_key_done` | Using your own AI key |
| API key dialog (Advanced, own key) | `own_key_label` | %1$s key |
| API key dialog (Advanced, own key) | `own_key_checking` | Checking… |
| API key dialog (Advanced, own key) | `own_key_models` | ✓ %1$d models available |
| API key dialog (Advanced, own key) | `own_key_stored` | Stored encrypted on this device only. |
| API key dialog (Advanced, own key) | `own_key_get` | Get a key |
| API key dialog (Advanced, own key), %1$s is the provider's name | `ai_disclosure_own_key` | Messages you translate, listen to or ask the tutor about are sent to %1$s to process them. Its terms say whether they're stored or used for training. |
| API key dialog (Advanced, own key), OpenAI-compatible provider | `ai_disclosure_own_key_custom` | Messages you translate, listen to or ask the tutor about are sent to the provider you choose to process them. Its terms say whether they're stored or used for training. |
| API key dialog (Advanced, own key) | `privacy_policy` | Privacy policy |
| API key dialog (Advanced, own key) | `action_save` | Save |
| API key dialog (Advanced, own key) | `action_remove` | Remove |
| API key dialog (Advanced, own key) | `action_cancel` | Cancel |
| Plans | `plans_title` | Plans |
| Plans | `ended_free_week` | Your free week has ended |
| Plans | `ended_subscription` | Your subscription has ended |
| Plans | `plans_headline_none` | Translate every chat |
| Plans | `plans_headline_trial` | Keep translating after your free week |
| Plans | `plans_headline_ended` | Keep translating |
| Plans | `plans_headline_subscribed` | Your plan |
| Plans | `plans_benefits` | Translations as you chat, and a tutor for your replies. |
| Plans | `plan_standard_name` | Transmit |
| Plans | `plan_standard_allowance` | Around 3,000 translations a month |
| Plans | `plan_plus_name` | Transmit Plus |
| Plans | `plan_plus_allowance` | Twice the AI — around 6,000 translations a month |
| Plans | `plan_current` | Current plan |
| Plans | `plan_renews` | Renews %1$s |
| Plans | `plan_per_month` | /month |
| Plans | `plan_price_unavailable` | Prices are shown in Google Play |
| Plans | `plan_subscribe` | Subscribe |
| Plans (under Subscribe or Upgrade, %1$s is the selected plan's price from Google Play) | `plan_auto_renew` | Renews automatically each month at %1$s until you cancel in Google Play. |
| Plans (the same, when Google Play gave no price) | `plan_auto_renew_no_price` | Renews automatically each month until you cancel in Google Play. |
| Plans | `plan_upgrade` | Upgrade to Plus |
| Plans | `plan_upgrade_note` | Starts today at the full price. What's left of this month on Transmit is added to Plus as extra days. |
| Plans | `plan_restore` | Restore purchase |
| Plans | `plan_restoring` | Restoring… |
| Plans | `plan_manage` | Manage subscription |
| Plans (bottom) | `ai_disclosure_managed` | Messages you translate, listen to or ask the tutor about are sent to our AI provider to process them. They aren't stored or used for training. |
| Plans (bottom) | `privacy_policy` | Privacy policy |
| Plans: Plus | `plan_plus_name` | Transmit Plus |
| Plans: Plus | `plan_current` | Current plan |
| Plans: Plus | `plan_renews` | Renews %1$s |
| Plans: Plus | `plan_standard_name` | Transmit |
| Plans: Plus | `plan_standard_allowance` | Around 3,000 translations a month |
| Plans: Plus (Transmit card, shown as "Switch to Transmit · Takes effect on %1$s") | `plan_switch` | Switch to Transmit |
| Plans: Plus (Transmit card, shown as "Switch to Transmit · Takes effect on %1$s") | `plan_switch_takes_effect` | Takes effect on %1$s |
| Plans: Plus | `plan_restore` | Restore purchase |
| Plans: Plus | `plan_manage` | Manage subscription |
| Plans: Plus (below Manage subscription) | `plan_switch_instead` | Paying too much? Switch to Transmit instead |
| Plans: switch confirmation | `plan_switch_confirm_title` | Switch to Transmit? |
| Plans: switch confirmation | `plan_switch_confirm_body` | You keep Transmit Plus and all its AI until %1$s. After that, you're on Transmit. |
| Plans: switch confirmation | `plan_switch` | Switch to Transmit |
| Plans: switch confirmation | `action_not_now` | Not now |
| Plans: switch set | `plan_switch_done` | You'll switch to Transmit on %1$s. Until then, you keep Plus. |
| Plans: switch set | `plan_switches_on` | Switches to Transmit on %1$s |
| Plans: switch set | `plan_switch_starts` | Starts %1$s |
| Plans: switch set (in place of Keep Plus, which Google Play doesn't support) | `plan_switch_pending_note` | Switching to Transmit on %1$s. Changed your mind? You can upgrade back to Plus anytime after the switch. |
| Plans: any error from Google Play for an upgrade or a switch | `billing_failed` | Google Play couldn't make that change. Please try again later. |
| Plans: any error from Google Play for a new subscription (a declined card, say), or its sheet not opening | `purchase_declined` | Your purchase didn't go through. You haven't been charged. |
| Plans: switch didn't go through | `purchase_play_unavailable` | Google Play isn't available right now. Try again later. |
| Plans: switch didn't go through | `purchase_retrying` | Your purchase went through, but Transmit couldn't finish setting it up yet. It will keep trying. Google Play refunds a plan that never starts. |
| Plans: renewal turned off in Google Play (own plan card) | `plan_ends` | Ends %1$s |
| Plans: renewal turned off in Google Play | `plan_ends_note` | Your plan ends on %1$s |
| Plans: renewal turned off in Google Play (main button; opens Google Play's page for the plan) | `plan_keep_subscription` | Keep my subscription |
| Plans: renewal turned off in Google Play (under the button) | `plan_keep_subscription_note` | In Google Play, tap Resubscribe. Nothing else changes. |
| Plans: Transmit with renewal off (second button, with the auto-renew line and upgrade note below) | `plan_upgrade` | Upgrade to Plus |
| Plans: in use on another device | `access_in_use_elsewhere_explained` | Your subscription is in use on another device. A subscription works on one device at a time. Using it here stops it on the other device. |
| Plans: in use on another device | `access_use_here` | Use it here |
| Plans: buying | `purchase_working` | Setting up your plan… |
| Plans: buying | `purchase_pending` | Your payment is being processed. Translation starts as soon as Google Play confirms it. |
| Plans: buying | `purchase_done` | %1$s is ready |
| Plans: buying | `purchase_failed` | The purchase didn't go through. |
| Plans: buying | `purchase_retrying` | Your purchase went through, but Transmit couldn't finish setting it up yet. It will keep trying. Google Play refunds a plan that never starts. |
| Plans: buying | `purchase_play_unavailable` | Google Play isn't available right now. Try again later. |
| Plans: Google Play says the plan is already owned, and restoring finds nothing active (new in beta7) | `purchase_play_updating` | Google Play is still updating your subscription. Please try again in a few minutes. |
| Plans: Google Play says the plan is already owned, and restoring finds it on hold | `restore_payment_problem` | There's a problem with your payment. Fix it in Google Play. |
| Plans: Google Play says the plan is already owned, and restoring finds its payment still processing | `restore_pending` | Your payment is still being processed. |
| Plans: Google Play says the plan is already owned, and restoring can't connect | `ai_no_connection` | No connection. Check your internet and try again. |
| Plans: not from Play | `play_needed_subscribe` | Subscriptions need Transmit installed from Google Play. |
| Plans: not from Play | `play_get` | Get Transmit on Google Play |
| Plans: not from Play | `access_own_key` | Use my own AI key |
| Plans: not from Play | `privacy_policy` | Privacy policy |
| Restore purchase result (plan card, Plans) | `restore_done` | %1$s is restored. |
| Restore purchase result (plan card, Plans) | `ai_subscription_ended` | Your subscription has ended. |
| Restore purchase result (plan card, Plans) | `restore_none` | No subscription found on this Google account. |
| Restore purchase result (plan card, Plans) | `restore_not_from_play` | Restoring needs Transmit installed from Google Play. |
| Restore purchase result (plan card, Plans) | `restore_pending` | Your payment is still being processed. |
| Restore purchase result (plan card, Plans) | `restore_payment_problem` | There's a problem with your payment. Fix it in Google Play. |
| Restore purchase result (plan card, Plans) | `ai_no_connection` | No connection. Check your internet and try again. |
| Restore purchase result (plan card, Plans) | `restore_failed` | Couldn't restore right now. Try again later. |
| Home banner: no AI | `translation_off` | Translation is off |
| Home banner: no AI | `access_trial_subtext` | 7 days free. No card needed. |
| Home banner: no AI | `access_start_trial` | Start your free week |
| Home banner: no AI | `banner_starting` | Starting… |
| Home banner: no AI, not from Play | `translation_off` | Translation is off |
| Home banner: no AI, not from Play | `play_needed_free_week` | The free week needs Transmit installed from Google Play. |
| Home banner: no AI, not from Play | `play_get` | Get Transmit on Google Play |
| Home banner: no AI, not from Play | `access_own_key` | Use my own AI key |
| Home banner: ended | `ended_free_week` | Your free week has ended |
| Home banner: ended | `ended_subscription` | Your subscription has ended |
| Home banner: ended | `banner_subscribe_to_keep` | Subscribe to keep translating. |
| Home banner: ended | `plan_subscribe` | Subscribe |
| Home banner: ended, not from Play | `ended_free_week` | Your free week has ended |
| Home banner: ended, not from Play | `ended_subscription` | Your subscription has ended |
| Home banner: ended, not from Play | `play_needed_subscribe` | Subscriptions need Transmit installed from Google Play. |
| Home banner: ended, not from Play | `play_get` | Get Transmit on Google Play |
| Home banner: ended, not from Play | `access_own_key` | Use my own AI key |
| Home banner: free week, from day 2 (new in 1.0.8) | `banner_free_week_days` | Free week: %1$d days left |
| Home banner: free week, last day (new in 1.0.8) | `banner_free_week_last` | Last day of your free week |
| Home banner: free week, last day | `banner_subscribe_to_keep` | Subscribe to keep translating. |
| Home banner: free week (new in 1.0.8) | `banner_see_plans` | See plans |
| Home banner: notifications off (new in 1.0.8) | `banner_alerts_off` | Turn on notifications |
| Home banner: notifications off (new in 1.0.8) | `banner_alerts_off_body` | See new texts translated as soon as they arrive. |
| Home banner: notifications off (new in 1.0.8) | `banner_alerts_turn_on` | Turn on |
| New chat, contacts not allowed (new in 1.0.8) | `new_chat_contacts` | Allow contacts to find people by name |
| New chat, contacts not allowed (new in 1.0.8) | `new_chat_contacts_allow` | Allow |
| Home banner: free week nearly used | `banner_trial_nearly` | You've used %1$d%% of your free week's AI |
| Home banner: free week nearly used | `banner_trial_nearly_body` | Subscribe to keep translating after it runs out. |
| Home banner: free week nearly used | `plan_subscribe` | Subscribe |
| Home banner: month nearly used | `banner_month_nearly` | You've used %1$d%% of this month's AI |
| Home banner: month nearly used | `banner_resets` | Resets %1$s. |
| Home banner: month nearly used | `banner_upgrade` | Upgrade |
| Home banner: month used up | `access_month_used` | You've used this month's AI |
| Home banner: month used up | `banner_resets_upgrade` | Resets %1$s. Transmit Plus has twice the AI. |
| Home banner: month used up | `banner_resets` | Resets %1$s. |
| Home banner: month used up | `banner_plus_twice` | Transmit Plus has twice the AI. |
| Home banner: month used up | `banner_upgrade` | Upgrade |
| Home banner: in use on another device | `access_in_use_elsewhere` | Your subscription is in use on another device |
| Home banner: in use on another device | `access_use_here_explained` | A subscription works on one device at a time. Using it here stops it on the other device. |
| Home banner: in use on another device | `access_use_here` | Use it here |
| Chat: translation-off strip | `translation_off` | Translation is off |
| Chat: translation-off strip | `access_start_trial` | Start your free week |
| Chat: translation-off strip | `strip_starting` | Starting your free week… |
| Chat: translation-off strip, not from Play | `translation_off` | Translation is off |
| Chat: translation-off strip, not from Play | `play_get` | Get Transmit on Google Play |
| Chat: month-used strip (automatic translation stopped), Transmit; shown as "You've used this month's AI · Upgrade to Plus", the link opens Plans | `access_month_used` | You've used this month's AI |
| Chat: month-used strip, Transmit | `plan_upgrade` | Upgrade to Plus |
| Chat: month-used strip, Plus (or Transmit not from Play); shown as "You've used this month's AI · Resets %1$s", with no date when renewal is off | `access_month_used` | You've used this month's AI |
| Chat: month-used strip, Plus | `allowance_resets` | Resets %1$s |
| Chat: composer with translation off | `compose_plain_hint` | Message |
| Chat: turn-on sheet | `ended_free_week` | Your free week has ended |
| Chat: turn-on sheet | `ended_subscription` | Your subscription has ended |
| Chat: turn-on sheet | `turn_on_title` | Turn on translation |
| Chat: turn-on sheet | `plans_benefits` | Translations as you chat, and a tutor for your replies. |
| Chat: turn-on sheet | `access_keep_going` | Subscribe to keep translating and getting help with your replies. |
| Chat: turn-on sheet | `access_start_trial` | Start your free week |
| Chat: turn-on sheet | `access_trial_subtext` | 7 days free. No card needed. |
| Chat: turn-on sheet | `plan_subscribe` | Subscribe |
| Chat: turn-on sheet | `ai_disclosure_managed` | Messages you translate, listen to or ask the tutor about are sent to our AI provider to process them. They aren't stored or used for training. |
| Chat: turn-on sheet | `privacy_policy` | Privacy policy |
| Chat: turn-on sheet | `action_not_now` | Not now |
| Chat: turn-on sheet, not from Play | `ended_free_week` | Your free week has ended |
| Chat: turn-on sheet, not from Play | `ended_subscription` | Your subscription has ended |
| Chat: turn-on sheet, not from Play | `turn_on_title` | Turn on translation |
| Chat: turn-on sheet, not from Play | `plans_benefits` | Translations as you chat, and a tutor for your replies. |
| Chat: turn-on sheet, not from Play | `access_keep_going` | Subscribe to keep translating and getting help with your replies. |
| Chat: turn-on sheet, not from Play | `play_get` | Get Transmit on Google Play |
| Chat: turn-on sheet, not from Play | `play_needed_free_week` | The free week needs Transmit installed from Google Play. |
| Chat: turn-on sheet, not from Play | `play_needed_subscribe` | Subscriptions need Transmit installed from Google Play. |
| Chat: turn-on sheet, not from Play | `access_own_key` | Use my own AI key |
| Chat: turn-on sheet, not from Play | `privacy_policy` | Privacy policy |
| Chat: turn-on sheet, not from Play | `action_not_now` | Not now |
| Blocked-AI dialog: no AI | `translation_off` | Translation is off |
| Blocked-AI dialog: no AI | `block_off_body` | Start your free week to translate messages and get help with your replies. 7 days free. No card needed. |
| Blocked-AI dialog: no AI | `access_start_trial` | Start your free week |
| Blocked-AI dialog: no AI | `action_not_now` | Not now |
| Blocked-AI dialog: ended | `ended_free_week` | Your free week has ended |
| Blocked-AI dialog: ended | `ended_subscription` | Your subscription has ended |
| Blocked-AI dialog: ended | `access_keep_going` | Subscribe to keep translating and getting help with your replies. |
| Blocked-AI dialog: ended | `plan_subscribe` | Subscribe |
| Blocked-AI dialog: ended | `action_not_now` | Not now |
| Blocked-AI dialog: month used up (after a blocked tap, and once per month after an AI call runs it out) | `access_month_used` | You've used this month's AI |
| Blocked-AI dialog: month used up | `block_resets_upgrade` | It resets %1$s. Transmit Plus has twice the AI. |
| Blocked-AI dialog: month used up | `block_resets` | It resets %1$s. |
| Blocked-AI dialog: month used up | `block_resets_at_renewal_upgrade` | It resets when your subscription renews. Transmit Plus has twice the AI. |
| Blocked-AI dialog: month used up | `block_resets_at_renewal` | It resets when your subscription renews. |
| Blocked-AI dialog: month used up | `plan_upgrade` | Upgrade to Plus |
| Blocked-AI dialog: month used up | `action_ok` | OK |
| Blocked-AI dialog: in use on another device | `block_in_use_title` | Your subscription is in use on another device. Use it here? |
| Blocked-AI dialog: in use on another device | `access_use_here_explained` | A subscription works on one device at a time. Using it here stops it on the other device. |
| Blocked-AI dialog: in use on another device | `access_use_here` | Use it here |
| Blocked-AI dialog: in use on another device | `action_not_now` | Not now |
| Blocked-AI dialog: not from Play | `translation_off` | Translation is off |
| Blocked-AI dialog: not from Play | `ended_free_week` | Your free week has ended |
| Blocked-AI dialog: not from Play | `ended_subscription` | Your subscription has ended |
| Blocked-AI dialog: not from Play | `play_needed_free_week` | The free week needs Transmit installed from Google Play. |
| Blocked-AI dialog: not from Play | `play_needed_subscribe` | Subscriptions need Transmit installed from Google Play. |
| Blocked-AI dialog: not from Play | `play_get` | Get Transmit on Google Play |
| Blocked-AI dialog: not from Play | `access_own_key` | Use my own AI key |
| Blocked-AI dialog: not from Play | `action_not_now` | Not now |
| Blocked-AI dialog: own-key budget | `block_budget_title` | Budget reached |
| Blocked-AI dialog: own-key budget | `ai_budget_reached` | Monthly AI budget reached (%1$s of %2$s). |
| Blocked-AI dialog: own-key budget | `ai_chat_budget_reached` | This chat's AI budget is used up (%1$s of %2$s). |
| Blocked-AI dialog: own-key budget | `block_allow_once` | Allow once |
| Blocked-AI dialog: own-key budget | `action_cancel` | Cancel |
| Notifications: plan | `notify_plan_channel` | Plan |
| Notifications: plan | `notify_plan_channel_description` | When your free week or subscription is ending or has ended |
| Notifications: plan | `notify_trial_ends_tomorrow` | Your free week ends tomorrow |
| Notifications: plan | `ended_free_week` | Your free week has ended |
| Notifications: plan | `ended_subscription` | Your subscription has ended |
| Notifications: plan | `access_keep_going` | Subscribe to keep translating and getting help with your replies. |
| Notifications: plan | `play_needed_subscribe` | Subscriptions need Transmit installed from Google Play. |
| Notifications: plan | `access_in_use_elsewhere` | Your subscription is in use on another device |
| Notifications: plan | `notify_in_use_elsewhere_body` | Open Transmit to use it on this phone. |
| AI errors (toasts, chat notices, explanation sheet) | `ai_service_problem` | Translation is having trouble. Try again later. |
| AI errors (toasts, chat notices, explanation sheet) | `ai_no_connection` | No connection. Check your internet and try again. |
| AI errors (toasts, chat notices, explanation sheet) | `ai_refused` | The AI couldn't help with this message. |
| AI errors (toasts, chat notices, explanation sheet) | `ai_something_wrong` | Something went wrong |
| AI errors (toasts, chat notices, explanation sheet) | `ai_translation_off` | Translation is off. |
| AI errors (toasts, chat notices, explanation sheet) | `ai_free_week_ended` | Your free week has ended. |
| AI errors (toasts, chat notices, explanation sheet) | `ai_subscription_ended` | Your subscription has ended. |
| AI errors (toasts, chat notices, explanation sheet) | `ai_month_used` | You've used this month's AI. |
| AI errors (toasts, chat notices, explanation sheet) | `ai_in_use_elsewhere` | Your subscription is in use on another device. |
| AI errors (toasts, chat notices, explanation sheet) | `ai_budget_reached` | Monthly AI budget reached (%1$s of %2$s). |
| AI errors (toasts, chat notices, explanation sheet) | `ai_chat_budget_reached` | This chat's AI budget is used up (%1$s of %2$s). |

## beta8: search in a chat

New in beta8 (docs/product/chat-extras.md, section 1); needs review. The chat's Info icon becomes a ⋮ menu. Its "Chat settings" was the Info icon's spoken label, now shown as a menu item. The other strings are new.

| Screen | String resource | English text |
| --- | --- | --- |
| Chat top bar: the ⋮ button (accessibility) | `chat_more_options` | More options |
| Chat top bar: ⋮ menu | `chat_search` | Search |
| Chat top bar: ⋮ menu | `chat_settings` | Chat settings |
| Chat search bar: the field, empty | `search_hint` | Search this chat |
| Chat search bar: the back arrow (accessibility) | `search_close` | Close search |
| Chat search bar: the ✕ in the field (accessibility) | `search_clear` | Clear |
| Chat search bar: which match, of how many | `search_count` | %1$d of %2$d (shown as "3 of 12") |
| Chat search bar: the up arrow (accessibility) | `search_older` | Older match |
| Chat search bar: the down arrow (accessibility) | `search_newer` | Newer match |
| Chat search bar: under the field, nothing matches | `search_no_matches` | No matches |
| Chat search bar: under the field, past the oldest match, while older messages load from the phone | `search_looking_back` | Looking further back… |
| Chat search bar: under the field, nothing older matched | `search_no_more` | No more matches |

## beta8: notifications

**Needs review (beta8, 2026-11-20):** two new strings for conversation notifications. A reply from a notification now stays in it as "You: …", with "You" as the sender name the notification already used. The notification-content setting still applies: when it hides message text, the reply shows as `notify_reply_hidden`, just as a received message shows as "New message".

| Screen | String resource | English text |
| --- | --- | --- |
| Notifications: the summary notification that bundles two or more chats (its title) | `notify_summary_chats` | %1$d chats |
| Notifications: a reply sent from a notification, when the notification-content setting is Hidden | `notify_reply_hidden` | Reply sent |

## beta8: translate toggle

**Needs review (beta8, 2026-11-20):** three new strings for the chat's auto-translate switch, which replaces the flag circle in the top bar (see `chat-extras.md`, section 3). Sighted users never see "On" or "Off": the switch shows its own state, and TalkBack reads them after the label ("Auto-translate, on"). The two toasts the old flag showed, "Auto-translate on" and "Auto-translate off for this chat", are gone. They were never string resources.

| Screen | String resource | English text |
| --- | --- | --- |
| Chat: top bar, the switch's long-press tooltip and TalkBack label (new in beta8) | `chat_auto_translate` | Auto-translate |
| Chat: top bar, the switch's state for TalkBack (new in beta8) | `chat_auto_translate_on` | On |
| Chat: top bar, the switch's state for TalkBack (new in beta8) | `chat_auto_translate_off` | Off |

## beta10: who reacted

**Needs review (beta10, 2026-11-20):** six new strings for the sheet that shows who reacted to a message (see
`chat-fixes-beta10.md`). Tapping a reaction under a bubble now opens it, in every chat, as in Google Messages.
Reacting and changing a reaction stay in the long-press sheet. TalkBack reads a photomoji as "Photomoji".

| Screen | String resource | English text |
| --- | --- | --- |
| Chat: the who-reacted sheet's title | `reactions_title` | Reactions |
| Chat: who-reacted sheet, the user's own row | `reactions_you` | You |
| Chat: who-reacted sheet, under the user's own row | `reactions_tap_to_remove` | Tap to remove |
| Chat: who-reacted sheet, a person the phone counts but doesn't list in the chat (someone who left the group) | `reactions_someone` | Someone |
| Chat: a reaction under a bubble, what tapping it does (accessibility) | `reactions_see_who` | See who reacted |
| Chat: a photomoji reaction (accessibility) | `reactions_photomoji` | Photomoji |
