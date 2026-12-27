# Google Play store listing: draft

Draft text for Play Console → Grow users → Store presence → **Main store listing**, in English (United States). Every limit and count below was checked by script. Play counts characters, whatever the type ("The numbers listed in the table are the maximum limits regardless of character type", [Create and set up your app](https://support.google.com/googleplay/android-developer/answer/9859152)).

## Policy constraints this draft follows

- **[Metadata policy](https://support.google.com/googleplay/android-developer/answer/9898842):**
  - "Your app title must be 30 characters or less."
  - No emoji, emoticons or repeated special characters, and no ALL CAPS.
  - The title, icon and developer name can't show "store performance or ranking, price or promotional information" or Play programs. So no "free" in the title or icon.
  - No unattributed testimonials, no "best" or "#1", and no keyword stuffing ("Avoid using repetitive or unrelated keywords or references").
- **[Impersonation policy](https://support.google.com/googleplay/android-developer/answer/9888374):** "Don't imply that your app is related to or authorized by someone that it isn't." The policy also names developer names that suggest "an official relationship with Google". So:
  - "Google" and "Messages" stay out of the title, icon, developer name and feature graphic;
  - Google Messages is named in the description only as what Transmit works with, next to a plain "not made, endorsed or supported by Google";
  - no Google or Google Messages logos, icons or colours anywhere, including screenshots.
- **[Subscriptions policy](https://support.google.com/googleplay/android-developer/answer/9900533):** disclose "the frequency of your billing cycle, the automatic renewal terms" and how to cancel. The description says plans renew monthly until cancelled, and that the free week doesn't convert to a paid plan.
- Prices are left out of the text: they differ by country and Play shows them. The plan allowance estimates ("around 3,000 translations a month") were left out too, while they were unapproved. The developer approved them with the rest of the app copy on 2026-11-19 (`docs/product/copy-review.md`), so they can be added if you want them here.

## 1.2.4 (RCS turned off in Google Messages)

No listing change. **Release notes** ("What's new", en-US), on internal testing:

```text
When RCS is off in Google Messages, RCS group chats now say so, and a button lets you text the same group by SMS/MMS.
```

## 1.2.3 (group MMS, swiping through photos)

No listing change. **Release notes** ("What's new", en-US), on internal testing:

```text
Swipe left or right on a photo to see the chat's other photos.
Group texts sent as SMS/MMS now notify you from the group, not from the person who sent them, and no longer leave an empty chat behind.
```

## 1.2.2 (Google's security check)

No listing change. **Release notes** ("What's new", en-US), on internal testing:

```text
Fixes connecting to Google Messages when Google asks for an extra security check.
```

On production and open testing (2026-12-16), which go straight from 1.2.0, so 1.2.1's line comes first:

```text
When something isn't working, Transmit now tells you in the app.
Fixes connecting to Google Messages when Google asks for an extra security check.
```

## 1.2.1 (the incident banner)

No listing change. **Release notes** ("What's new", en-US):

```text
When something isn't working, Transmit now tells you in the app.
```

## 1.2.0 (the free plan)

Release notes submitted on 2026-12-16 with 282 (1.2.0). **No listing change is needed:** the live title, short description, full description and screenshots never mentioned the free week. (Only the [earlier draft](#earlier-draft) below does; it was never used.)

**Release notes** ("What's new", en-US). The first two sentences are the owner's words for the notification; the last keeps the promise in section 12 of the privacy policy:

```text
Transmit is now free for everyone. No subscription or trial needed anymore. Privacy policy and terms updated.
```

Play's [metadata policy](https://support.google.com/googleplay/android-developer/answer/9898842) is about titles, icons, screenshots and descriptions, so keep "free" out of those.

## 1.1.0 (SMS mode)

**Owner's decision (2026-12-05): no listing change for 1.1.0.** The title, short description and full description stay as submitted: the owner considers the current listing ("SMS/RCS text messages") clear enough. The description below is an **unused fallback**: paste it only if Play rejects 1.1.0 for a listing that doesn't describe the SMS function (`sms-permissions-declaration.md`, rejection causes). Why it was drafted: Play asks the listing to describe the SMS function:

- The [SMS policy](https://support.google.com/googleplay/android-developer/answer/9047303) allows SMS permissions only for core functionality, which the description should prominently document and promote.
- Android's [default handler rules](https://developer.android.com/guide/topics/permissions/default-handlers): "Your app must make its core functionality clear in the Play Store description."

The submitted description says "SMS/RCS text messages", but not that Transmit is a texting app. If the fallback is ever needed, use it only once 1.1.0 is in review or live: 1.0.x can't be the default SMS app.

The fallback's minimal changes to the submitted description:

1. The first line says it's a texting app.
2. "How it works" starts with making Transmit the default SMS app.
3. A closing line for RCS users. The text now names Google Messages, so it says Transmit isn't made by Google (Impersonation policy).

Unused fallback, 880 characters (checked by script):

```text
Transmit is a texting app that turns your everyday texts into language practice.

Learning a new language requires lots of natural input and supervised output practice.  Finding opportunities to practice chatting is a major obstacle to fluency.

This is no longer a problem with Transmit.

How it works:
Make Transmit your default SMS app. It sends and receives your SMS and MMS texts, and your friends' texts are automatically translated into the language you're learning. You respond in the language you're learning, with the app giving you feedback on your grammar and word choice. When you send your message, it gets translated back into your native language. Your friends never know that they're helping you learn a new language.

Prefer RCS? Transmit can work with Google Messages instead, the way Messages for Web does. Transmit isn't made, endorsed or supported by Google.
```

Unchanged either way:

- **Title** ("Transmit: Learn by Texting") and **short description** ("Practice any language while texting your friends"): both already say texting.
- **Category:** Communication fits a default SMS app even better.
- **Screenshots:** they show chats from the demo, which look the same in both modes. Caption 2, "Your real texts, SMS and RCS", is still true. No screenshot of the role screen is needed.

**Release notes** for 1.1.0 ("What's new", en-US, 500 characters max; 50). The owner's exact text (2026-12-05). No mention of AI (owner's rule); the second sentence keeps privacy policy section 12's promise to announce policy changes in the release notes:

```text
Adds an SMS/MMS only mode. Privacy policy updated.
```

The [earlier draft](#earlier-draft) below predates SMS mode: its "Transmit works with Google Messages" and "What you need" parts are wrong for 1.1.0.

## App name (30 characters max)

| Option | Characters | Notes |
| --- | --- | --- |
| **Transmit: Learn by Texting** | 26 | **Chosen.** Says the benefit, with one keyword-like phrase. |
| Transmit: Texting for Learners | 30 | At the limit. |
| Transmit | 8 | Safest, but tells a searcher nothing. |

**Decision (developer, 2026-11-19):** the Play title is **Transmit: Learn by Texting**. The in-app name stays "Transmit" (`app_name`); a different store name is fine.

Naming risk, checked 2026-11-22 (an informal search, not legal advice; the trademark databases block automated reads, so statuses come from search summaries and may be out of date):

- **Panic, Inc. (the Mac file-transfer app Transmit)** filed a new US application for TRANSMIT on 2025-12-23 (serial 99564000, class 9: downloadable software for sending, receiving and managing files over networks, use claimed since 1999). It was last seen pending. Their earlier registrations (75660073, 77381192, 86417544) were cancelled for missing Section 8 filings, but 27 years of use gives them common-law rights anyway. This is the one that matters: same word, same class. Their goods (file transfer, Apple platforms) differ from ours (language-learning texting, Android), and the Play title adds "Learn by Texting".
- **Transmit Security Ltd.** (identity and authentication): TRANSMIT SECURITY, serial 98453764, pending in classes 9 and 42. A different field.
- Dead: TRANSMIT NETWORK (87810758, abandoned 2019) and Transmit International's TRANSMIT for jewellery (87380246, apparently cancelled 2024).
- Google Play (US search for "transmit"): "Engage By Transmit" (Kloud 7, 50+ downloads) and "Transmit Notifications" (ThinApp, 10+). No language, translation or texting app called Transmit.
- Not checked: EUIPO and the UK register.

Outcome: fine to launch under this name. Registering TRANSMIT alone for software would likely be refused over Panic's earlier application, so don't file for it. If Panic ever objects, rename the app (the applicationId can stay). For certainty, a trademark attorney can run a clearance search.

## Short description (80 characters max)

**Chosen (developer, 2026-11-20):**

```text
Practice any language while texting your friends
```

- 48 characters, well under the 80 limit.
- It's benefit-led, and has no brand names, promotions or "free". It doesn't name Google Messages, so it can't be read as implying a Google relationship.
- "Any language" is broad: the language picker offers a fixed list (`app/src/main/java/app/transmit/data/Languages.kt`). If that becomes a concern, "Practice a language while texting your friends" is the drop-in fallback.
- It replaces the 2026-11-19 choice, "Text friends in a language you're learning. Two-way translation and an AI tutor." (80 characters).

Options considered before the decision:

| # | Text | Characters |
| --- | --- | --- |
| 1 | Text friends in the language you're learning, with AI translation and a tutor. | 78 |
| 2 | Practice a language in your real chats: translations, corrections, explanations. | 80 |
| 3 | Your texts, translated into the language you're practicing. Reply with help. | 76 |

- "Learn a language by texting. AI translation and a tutor. Try a free week." (73 characters) was also considered. Promotional wording in metadata draws reviewer attention, so "free week" stays in the full description and the screenshots.

## Full description (4,000 characters max)

**Submitted (developer, 2026-11-22):** the description that went to Play with the production submission. It replaces the draft below, which is kept for its fact checks and wording.

```text
Transmit turns your everyday texting into language practice.

Learning a new language requires lots of natural input and supervised output practice.  Finding opportunities to practice chatting is a major obstacle to fluency.

This is no longer a problem with Transmit.

How it works:
Your friends' SMS/RCS text messages are automatically translated into the language you're learning. You respond in the language you're learning, with the app giving you feedback on your grammar and word choice. When you send your message, it gets translated back into your native language. Your friends never know that they're helping you learn a new language.
```

### Earlier draft

This draft is 3,464 characters (checked by script on 2026-11-19; the bullets are "•"). Paste it as plain text.

Before pasting:

- Make sure the claims still match the build.
- Optionally, add the privacy policy URL after "Details are in the privacy policy." Play also shows the URL on the listing.

```text
Transmit turns your everyday texts into language practice.

Messages from friends arrive translated into the language you're practicing, so you read them in that language first. Reply in your practice language and Transmit prepares the version your friend receives in your own language. Not sure how to say something? Write it in your own language and Transmit shows you how to say it.

Transmit works with Google Messages on your phone, the same way Messages for Web does. Your texts keep going through Google Messages, and nothing changes for the people you text. They don't need Transmit: your messages reach them as ordinary texts, in the language you speak.

What you can do
• Read every chat in your practice language. New messages are translated as they arrive, and you can tap any message to see the original.
• Write in either language. Transmit shows both versions before you send.
• Check my translation: get your attempt graded, with corrections, a more natural version and what changed.
• Explain: a phrase-by-phrase breakdown of any translation, with notes on grammar, idioms and slang.
• Chinese and Japanese: show pinyin or romaji under the characters, or on their own, and type in pinyin or romaji if you like.
• Pick a language per chat, so you can practice Spanish with one friend and Japanese with another.
• Keep your chats as they are: SMS, MMS and RCS, group chats, photos and videos, reactions, replies, read receipts, search, pin, mute and archive.
• Copy a verification code straight from the notification. Messages with codes are never sent for translation.
• Tap addresses, dates, times, phone numbers and email addresses to open them in the right app.

Free week and plans
• Start with a free week: 7 days of translation and tutoring. No card needed, and it doesn't turn into a paid subscription.
• After that, choose Transmit or Transmit Plus, which has twice the AI. Plans are billed monthly through Google Play and renew automatically until you cancel. Prices are shown in the app in your currency, and you can cancel anytime in Google Play.
• Prefer your own AI provider? Use your own API key from Anthropic, OpenAI, Google Gemini, OpenRouter or another OpenAI-compatible service, and pay them directly.
• Without a plan or key, Transmit still works for texting. Translation stays off.

What you need
• An Android phone with Google Messages as its texting app. Transmit runs on Android 12 or later, on that phone or on another device.
• Google Messages connects to one web session at a time. Connecting Transmit signs out Messages for Web elsewhere, and the reverse.
• An internet connection for translation and the tutor.

Your privacy
Your messages never reach Transmit's server. To translate, the message text and a few earlier messages from the same chat are sent to an AI service: with the free week or a plan, OpenRouter, limited to model hosts with zero-data-retention policies; with your own key, the provider you chose. No ads. Details are in the privacy policy.

Good to know
• AI translations can be wrong. Check anything important with the person you're texting.
• Transmit is an independent app. It isn't made, endorsed or supported by Google. It uses the same unofficial connection as Messages for Web, so a change on Google's side can stop it working until Transmit is updated.
• Google Messages is a trademark of Google LLC.
• Transmit is open source under the GNU AGPL v3: github.com/ermay12/transmit
```

Fact checks behind the claims:

- "They don't need Transmit: your messages reach them as ordinary texts, in the language you speak": `ChatViewModel.send` (`ui/chat/ChatViewModel.kt:948`) sends only the native-language box through Google Messages, with nothing added. The practice-language version stays on the phone (`storeSelf`). Onboarding says the same (`onboarding_practice_body`, `pair_intro`).
- "translated as they arrive", "tap any message to see the original", Check my translation, Explain, pinyin and romaji, verification codes, smart links, SMS, MMS and RCS: `README.md` Features.
- "never sent for translation" for codes: `ai/TranslationManager.kt:78`.
- "Pick a language per chat": the per-chat settings in `ChatSettingsEntity`.
- "Without a plan or key, Transmit still works for texting": NONE mode, `docs/product/release-1.0.md`.
- "One web session at a time": `README.md`.
- "Android 12 or later": `minSdk = 31`.
- "Never reach Transmit's server": `backend/API.md`, "no message text ever reaches the Worker".
- "Zero-data-retention": the Transmit Customers workspace guardrail (`backend/wrangler.jsonc`).
- "Twice the AI": the allowances are $4.50 and $9.00 (`PLAN_ALLOWANCES_USD`), and Plus is described this way in `docs/product/copy-review.md`.

## Category and tags

- **Category: Communication.** Transmit replaces the day-to-day messaging screen. That's what users will judge it on, and where people look for messaging apps. Education is the alternative. It fits language learners better in search, but sets an expectation of lessons, which Transmit doesn't have.
- **Tags:** choose up to five from Play's list in Store settings (the list is fixed, so pick the closest matches). Candidates: Language learning, Messaging, Translation / Translator, Texting / SMS, Education.

## Store settings: contact details

Decided by the developer on 2026-11-19: Transmit is published from the existing Play developer account (a personal account, shared with LinguaRead), which will declare as a **trader**. No LLC. The developer approved publishing the name, address and email below.

- **Developer name:** the existing account's developer name, the one LinguaRead is published under (unchanged). It mustn't suggest a tie to Google (Impersonation policy).
- **Email (required, shown publicly):** ermay12@gmail.com. It's also the privacy policy's contact for data deletion requests.
- **Address (shown publicly for traders):** the developer's legal name and postal address (as in `privacy-policy.md`). It comes from the developer account, not from this listing, and shows on every app of the account, LinguaRead included.
- **Website (optional):** the privacy policy page, or https://github.com/ermay12/transmit (public since 2026-11-22).
- **Phone (shown publicly for traders):** chosen by the developer, 2026-11-20. It's set on the developer account and shows on every app of the account.
- **Privacy policy URL:** required. See `launch-checklist.md`, step 3.
- **Terms of service URL:** https://transmit.ermay12.workers.dev/terms (live since 2026-11-20, from `terms-of-service.md`). It isn't a store listing field: it's the terms link the trader form asks for, per app (`launch-checklist.md`, step 1). Review it before you submit.

## Graphics

Remade on 2026-11-21 and kept in [`store-assets/`](store-assets/README.md), which lists every file and what to review. The whole set makes two points: Transmit works in your real SMS and RCS chats, and the people you text just see normal messages in their usual language. Captions name the languages ("Spanish", "English") rather than "practice language" or "native language", which read as jargon.

- **App icon:** [`store-assets/icon-512.png`](store-assets/icon-512.png), 512 × 512 32-bit PNG, rendered from the adaptive launcher icon (`ic_launcher_foreground` on `ic_bg`) as a full square; Play adds the mask and shadow. It must have no badges or "new" dots (the Metadata policy bans a "new message dot indicator when there are no new messages"). It mustn't look like the Google Messages icon (no blue speech bubble): the icon is two speech bubbles on blue, so this is on the review list in the README.
- **Feature graphic:** [`store-assets/feature-graphic-1024x500.png`](store-assets/feature-graphic-1024x500.png), 1024 × 500 PNG without alpha: the icon, "Transmit", "Practice a language in your everyday texts" and "Your friends just see normal messages" in the middle; "You see" (Spanish) and "They see" (English) bubbles at the edges, which a crop can lose. No Google marks, no "free", no prices.
- **Phone screenshots:** seven, 1080 × 1920 PNGs, in [`store-assets/screenshots/captioned/`](store-assets/screenshots/captioned/) (upload these, in order) and [`store-assets/screenshots/raw/`](store-assets/screenshots/raw/). They come from the reviewer demo's sample chats on the emulator, with made-up names, and every translation, romanization, correction and explanation is real output of the managed model. `store-assets/make.py` re-renders them after a caption change.

## Screenshot captions

| # | Screen | Caption | Subline |
| --- | --- | --- | --- |
| 1 | What you see (Kyle's chat in Spanish) above what Kyle sees (the same texts in English, in a generic messaging screen) | You text in Spanish. They see English. | Kyle gets ordinary texts. No app needed. |
| 2 | The inbox | Your real texts, SMS and RCS | Same number, same chats. Your friends don't install anything. |
| 3 | A message tapped to show the original | Read every text in Spanish | Stuck? Tap to see what they actually wrote. |
| 4 | The composer: Spanish typed, the English prepared | Reply in Spanish | See the English Kyle will get before you send. |
| 5 | Check my translation | Get corrected before you hit send | Fixes your mistakes and says why. |
| 6 | The Explain sheet | Understand the grammar, idioms and slang | Tap Explain on any message. |
| 7 | Kyle's Spanish chat and Rachel's Japanese chat, with romaji | Spanish with Kyle, Japanese with Rachel | Pick a language for each chat. |

- The first three carry the message, since most people don't scroll further.
- Shot 1's second screen is a mockup of the friend's phone, labelled "What Kyle sees". It must keep looking like neither Google Messages nor iMessage.
- For a listing in another language, swap "English" for that country's language and re-render with `make.py`.
- The free-week caption ("Start with a free week. No card needed.") stays out: it's promotional.
- The full description still says "practice language" in a few places. Align it with these captions once they're settled.
