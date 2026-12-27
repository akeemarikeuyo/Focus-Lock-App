# omaLOCK — progress

**Last updated:** 27 December 2026
**Status:** **2.1.0 (vc 25) published on Google Play 27 Dec 2026** (internal testing first, then production). Daily limits, weekend & public-holiday bonus, Strict mode, weekly report, widget. `omalock-2.1.0` merged into `main`, tagged `v2.1.0`. Next: watch Crashlytics / vitals, raise the rollout to 100 %, post the announcement (reel r3 v3 + images in `Pictures\omaLOCK 2.1.0 announcement`).

Source of the plan: the CTO review & handoff (`cto_review_and_handoff.md`, Antigravity). This file tracks what has actually been done against it.

---

## Where things are

| What | Where | State |
|---|---|---|
| App code | `C:\Users\Olamide\Desktop\MyApplication`, **`main`** = 2.1.0 (tag `v2.1.0`); work branches `omalock-2.0.0`, `omalock-2.1.0` (GitHub `akeemarikeuyo/Focus-Lock-App`) | Released 27 Dec 2026 |
| Older releases | 1.6.1 (vc 23) on `new_feature_branch`; 2.0.0 (vc 24) on `omalock-2.0.0` | Both contained in `main` now |
| Website | `C:\Users\Olamide\Desktop\omalock-site` → GitHub `focusLockAppWebsite`, `master` | **Live** |
| Public URLs | https://akanniola.com/omalock · /omalock/privacy · /omalock/support | **Live** (portfolio `web_portfolio` rewrites `/omalock/*` to `focus-lock-app-website.vercel.app`) |
| Test phone | Galaxy S24 Ultra | Play 2.1.0 installed (internal testing, 27 Dec 2026) |

Do **not** work in `C:\Users\Olamide\OneDrive\Desktop\MyApplication` — it's a partial copy with a broken `.git`.
`app/src/main/res/values/secrets.xml` (Sheets webhook) and `app/google-services.json` are gitignored; both are needed to build.

Build + test: `./gradlew testDebugUnitTest assembleDebug` (113 unit tests, all passing). Release: `./gradlew bundleRelease` (R8 on).

---

## Done (in `omalock-2.0.0`)

### Phase 1 — Repeat Daily reliability
- [x] WorkManager added; `FocusWatchdogWorker` re-syncs every 15 min while a lock is on, cancelled by Stop
- [x] `setAlarmClock()` wake alarms when exact alarms are allowed; wake at start + 1 s; 5 s early tolerance
- [x] One-off sessions store `MANUAL_START_MILLIS` / `MANUAL_END_MILLIS` — fixes "lock for tomorrow is cancelled instantly"; 1.6.x sessions migrated
- [x] `BlockerService`: pauses when screen off, 30 s idle polling outside a window, no usage queries while idle; duplicate fields removed
- [x] "Tap to activate" notification when Android refuses a background foreground-service start
- [x] `BootReceiver`: + `TIME_SET`, `TIMEZONE_CHANGED`, exact-alarm permission change
- [x] One-time prompt (Alarms & reminders + Unrestricted battery) when activating a Repeat Daily or future lock

### Phase 2 — Daily notifications
- [x] On-device `DailyReminderWorker` (default 9:00, configurable), max one per day (`LAST_REMINDER_DAY`), skip/celebrate if already focused, quote rotation, day-based notification IDs
- [x] FCM: subscription flag saved only on success, retried on app open; moved to topic **`daily_reminder_v2`** and unsubscribes from `daily_reminder` (console notification campaigns can't be de-duplicated)
- [x] Notification permission: asked after first lock; Settings falls back to app notification settings if denied

### Phase 3 — Rebrand (code) + hygiene
- [x] `app_name` = **omaLOCK**, `coach_name` = **omaLOCK Coach**; no hardcoded "Focus Lock"/"FocusCoach" left in UI/notifications/tile; `ShareUtils.kt` deleted
- [x] Settings screen (⚙️): reliability checks with Fix buttons, reminder toggle + time, reset coach / clear chat, Help & support + Privacy links, ad privacy choices, version
- [x] Crashlytics; AdMob UMP consent; AdView pause/resume/destroy; one background `MobileAds.initialize`; duplicate Firebase init + duplicate google-services plugin removed; `libs.versions.toml` cleaned
- [x] Backup: running-lock state moved to `FocusDeviceState.xml` (excluded); settings/stats backed up
- [x] Coach: email optional, JSON `Content-Type`, `systemInstruction` + structured user/model turns
- [x] `RecyclerView` + `ListAdapter`; `overrideActivityTransition` on API 34+
- [x] versionCode **24**, versionName **2.0.0**; applicationId unchanged
- [x] Website: landing, privacy, support pages live at akanniola.com/omalock

### Reliability polish (17 Dec 2026)
- [x] First activation: if the notification prompt was shown and the lock must start by itself later, the reliability check now follows right after the user answers (`pendingReliabilityFollowUp`, kept across rotation)
- [x] Reliability check "Turn on": opens **Settings** when both Alarms & reminders and battery are missing (Fix button for each); still opens the system screen directly when only one is missing
- [x] `startBlockerService`: if `BlockerService.isRunning` is stale during teardown and `startService` throws `IllegalStateException`, falls back to `startForegroundService`
- [x] `syncService` without exact-alarm permission: also schedules an inexact `setAndAllowWhileIdle` wake as a backup if the OEM kills the idle service
- [x] Daily reminder late grace raised from 3 h to **6 h** (`ReminderLogic.LATE_GRACE_MINUTES`) so deep-Doze delays of 3–5 h still deliver the day's reminder; tests updated
- [x] **Coach speed fix:** model `gemini-3.5-flash` (now served by 3.6-flash, always thinks, ignores `thinkingBudget = 0`) took 30 s+ and timed out → switched to **`gemini-3.5-flash-lite` with `thinkingLevel = MINIMAL`**, cap 1024 tokens, 20 s timeout; prompt asks for plain text (no Markdown). Measured on S24: 1.8 / 4.7 / 5.2 s, scheduling tool works. `gemini-3.8-flash` errored/hung in the same test.
- [ ] Phone check (E): first lock on a fresh install shows notifications prompt → reliability check; reminder still arrives after a long idle morning

---

## Next — pick up here

### A. Finish the rebrand (app)
- [x] **New icon / visual identity** — direction **A "o-lock"** chosen 16 Dec 2026 (the "o" of omaLOCK as the shackle of a *closed* padlock; ink `#0b1413` on teal `#2bc4a8`, mint keyhole). Done: adaptive icon with **monochrome** layer (`drawable/ic_launcher_foreground.xml`, `ic_launcher_monochrome.xml`, `mipmap-anydpi-v26/*`), legacy PNGs for API 24–25 (`mipmap-*dpi/ic_launcher*.png`, replaced the old `.webp`), Play icon `app/src/main/ic_launcher-playstore.png` (512×512, full bleed — upload this in Play Console), new `drawable/ic_notification.xml`. Unused green-grid `drawable/ic_launcher_background.xml` removed.
- [x] App colour palette — light: deep teal `#0E7C6B` (white text 5:1) on `#F4F8F7`; dark: website teal `#2BC4A8` with ink text on `#0B1413`, surfaces `#152421`, mint `#7DE3C8` for titles/tags. New `on_brand_primary` colour; brand constants `brand_teal` / `brand_mint` / `brand_ink`. **Activate Lock** buttons moved from red to brand teal; red (`brand_danger`) kept only for warnings like "Blocking paused". Blocked screen (`bg_blocked.xml`) deliberately left red.
  - [x] Checked on the S24 Ultra (debug build, 16 Dec 2026): icon, themed icon, light + dark screens, notification — looks right.
- [ ] Footer "Developed by Akanni_ola.dev © 2026" — keep or change to "omaLOCK by Akeem Akanni-ola".
- [ ] Optional: move remaining hardcoded English UI strings into `strings.xml` (needed anyway for translations later).

### B. Google Play Console (all before the 2.0.0 upload)
Step-by-step instructions, listing text and Data safety answers: **`docs/play-console-guide.md`**.
- [x] (saved 18 Dec 2026, held by Managed publishing until the production release) Store listing: title **`omaLOCK: App Blocker & Focus`** (28/30), short description (e.g. "Block TikTok, Instagram & distractions. Daily schedules + AI focus coach."), long description rewritten with omaLOCK + keywords.
- [x] New store graphics made 17 Dec 2026 — all in `C:\Users\Olamide\Desktop\omaLOCK store asset` (not in git):
  - `store graphics/` → **upload these**: `app-icon 512x512.png`, `feature-graphic 1024x500.png`, `marketing screenshots 1080x1920/` (5 captioned shots: blocked screen, blocking now, daily schedule, settings, coach)
  - `play-ready 1080x2140/` (plain screenshots, test ads cropped out) and `raw 1080x2340/` (as captured; too tall for Play)
  - [ ] Optional re-shoots: coach with a real conversation; settings with every item ticked; tablet screenshots only if we want tablet featuring
- [x] **Privacy policy URL** (18 Dec 2026; data deletion URL `…/privacy#delete-data`) → `https://akanniola.com/omalock/privacy`.
- [x] **Data safety form** (filled 18 Dec 2026, waiting in Managed publishing) — must match the policy: Analytics (app interactions, device IDs; no app names since 2.0), Crashlytics (crash logs, diagnostics), AdMob (advertising ID, approx. location via IP), coach (messages sent to Google Gemini), optional name + email (Google Sheet), FCM token, Remote Config (Firebase installation ID + app/device info: app version, Android version, language, country, time zone; for app functionality). Encrypted in transit; users can request deletion by email.
  - [x] Decided 17 Dec 2026: **dropped** the `app_name` parameter on `distraction_blocked` (`BlockerService.kt`); `privacy.html` updated (notes that 1.x still sent it). So Data safety does **not** include "Installed apps".
- [ ] App content: Ads = yes; target audience/age matches the policy ("not directed at children under 13"); foreground service `specialUse` declaration still accurate; contact email + website `https://akanniola.com/omalock`.
- [x] (18 Dec 2026: 2.0.0 (24) on Internal testing, installed from Play on the S24) Upload **signed bundle** to **Internal testing** first; install from Play on the test phone (uninstall the debug build first). Build it in Android Studio → Build → Generate Signed App Bundle or APK → Android App Bundle → release (no signing config in Gradle on purpose: the key + passwords stay with Akeem). Upload key: `C:\Users\Olamide\Documents\focus_lock_key` (alias `key0`, owner "Arikeuyo Akeem", SHA-1 `6D:8B:1D:07:30:BC:E6:9E:AD:54:FA:F3:C0:D2:FC:57:D9:1F:95:9E`; OneDrive sync is off, keep a backup off the laptop). Android Studio writes the AAB to `C:\Users\Olamide\OneDrive\Documents\release\app-release.aab`.
  - [x] 17 Dec 2026: signed 2.0.0 (24) AAB built and verified (jar verified, upload key above). Internal testing isn't a public release.
- [x] **Turn on Managed publishing** (on, 17 Dec 2026) (Publishing overview) before editing the listing: listing changes on a live app otherwise go public after review, so users would see "omaLOCK" while the store still serves 1.x. Publish the listing together with the 2.0.0 production release.
- [x] (18 Dec 2026: Play Integrity linked to FocusLockApp Analytics 1042815686953; coach verified working on the Play-installed build) Play Integrity for the coach: Test and release → App integrity → link the Firebase Google Cloud project to the Play Integrity API; copy the **App signing key SHA-256** into Firebase project settings → Android app → SHA fingerprints (see C).
- [ ] Permission declarations still accurate: foreground service `specialUse` (video/description of the blocking service), exact alarms (`SCHEDULE_EXACT_ALARM`, user-granted, fine for an alarm/schedule app). Content rating: re-answer the questionnaire if it asks about AI-generated content / user chat (the coach).

### C. Firebase
- [ ] **App Check (coach depends on it).** Debug builds use the debug provider: add the phone's debug token in Firebase console → App Check → Apps → Android app → ⋮ → *Manage debug tokens* (S24 Ultra token is printed in Logcat as "Enter this debug secret…"; a new one appears after clearing app data or reinstalling). Without it the coach shows "I couldn't reach my coaching brain right now" (`403 App attestation failed`).
- [x] (verified 18 Dec 2026: coach works on the Internal testing build) Before release: confirm App Check **Play Integrity** is registered for the Android app with the **Play app-signing SHA-256** (Play Console → App integrity), otherwise the coach fails the same way for every Play user.
- [ ] Crashlytics: open the Crashlytics page in the Firebase console (project `focuslockapp-analytics`) and confirm the first 2.0.0 report arrives (debug or internal build).
- [ ] Rename the Android app's display name in Firebase project settings to omaLOCK (cosmetic; package stays).
- [ ] Reminders: stop or keep the 3 console campaigns on `daily_reminder` (they now reach **1.x users only**). For 2.0 users, send anything new to `daily_reminder_v2` as **data-only** messages (`title`/`body` keys). Optional: Cloud Function + Scheduler with `priority: high` instead of console campaigns.
- [x] **Recommended** (CTO P1): Remote Config for the Gemini `modelName` + thinking level (fallback `gemini-3.5-flash-lite`), so a slow or retired model can be swapped without a Play update. Done 17 Dec 2026: `CoachModelConfig` (validated defaults, unit tested) + `CoachRemoteConfig` (fetch at app start, 1 h interval, 1 min on debug). If a console model fails, the coach retries once on the built-in default. Verified on device: fetch succeeds and falls back to the defaults.
  - Optional console setup (Firebase → Run → Remote Config → Create configuration), **only needed to change the model**. Parameters: `coach_model` (String, e.g. `gemini-3.5-flash-lite`), `coach_thinking_level` (String: `MINIMAL`/`LOW`/`MEDIUM`/`HIGH`), `coach_timeout_ms` (Number, 5000-60000). Invalid values fall back to the defaults. Test a new model on a debug build (picks it up within a minute after restarting the app) before publishing it to everyone.

### D. AdMob
- [x] (published 18 Dec 2026: Consent / Do not consent / Manage options, all GDPR countries, privacy URL set, fallback consent off; only 2.0+ runs UMP, 1.x never shows it) **Privacy & messaging → create a GDPR (EEA/UK) message** for this app. Without it the UMP form never shows and EEA ads can be limited.
- [ ] Rename the app in AdMob to omaLOCK (cosmetic). Not editable: the app is linked to Play, so the name syncs from the store listing after it is published.
- [ ] Optional (CTO P1): switch the "stop early" interstitial to a rewarded interstitial; upgrade `play-services-ads` to 24.x.

- [x] (23 Dec 2026) **app-ads.txt**: added at https://akanniola.com/app-ads.txt (`akeemarikeuyo/web_portfolio` root, commit 9fe29ff); AdMob shows 100% of queries authorized. Local `Desktop\web potfolio\web_portfolio` is stale: re-clone before editing the portfolio.

### E. Testing on the phone (debug build installed)
- [ ] Setup flow finds "omaLOCK" in Usage access / Display over other apps
- [ ] Settings → Reliability check ticks update after each Fix
- [ ] One-off lock set this evening for tomorrow 9–17 → shows "Starts tomorrow", locks tomorrow, ends at 17:00
- [ ] Repeat Daily over **3+ days** without opening the app (the original bug)
  - 22 Dec 2026: "didn't lock" on the Play build was not a code bug. Uninstalling the debug build (18 Dec) wiped the 10 pm–7 am schedule and the Play install was never activated (adb: "Lock is off", default 9–5 times, no omaLOCK alarm, process killed as "empty" at 22:24). Permissions/battery were all fine. Re-activated 22 Dec 17:37; verified FocusWakeReceiver alarm-clock at 22:00:01 (exactAllowReason=permission) + FocusWatchdogWorker job. **3-day test restarts 22 Dec.** Night 1 (22 Dec, Play build): locked automatically at 10 pm. **23 Dec 2026: 2.0.0 (24) promoted to production at 50% staged rollout, sent for review**; published; **raised to 100% on 23 Dec 2026** (a 1.x user still saw "Focus Lock" under the new omaLOCK listing) (Managed publishing: needs Publish after approval, together with the new listing + Data safety). Decision: start production as a **staged rollout** now, keep checking nights 2–3 during review/rollout; halt if a night fails. Read-only check script: scratchpad `repeat_diag.sh` (dumpsys alarm / appops / standby bucket / exit-info).
- [ ] Daily reminder at a chosen time; only one per day; none/celebration if already focused
- [ ] Coach: chat without email; optional email saved
- [ ] EEA consent form (use a VPN or UMP debug geography) and ads load after consent
- [ ] Reboot / change time zone mid-schedule → lock still starts on time

### F. Release housekeeping
- [ ] (2.0.0 at 100% since 23 Dec 2026) After 2.0.0 is 100% in production (no 1.x artifact active): remove the **Query all packages** declaration in App content. 2.0 doesn't request `QUERY_ALL_PACKAGES` (verified in the release merged manifest, 18 Dec 2026); it uses a `<queries>` launcher intent.
- [ ] Merge `omalock-2.0.0` → `main` (and retire `new_feature_branch`) when 2.0.0 ships
- [ ] Update old marketing assets (store graphics, reels, WhatsApp image) from "Focus Lock App" to omaLOCK

### G. Next feature (2.1.0): Daily app limits — brainstormed 23 Dec 2026; decided + first build 23 Dec 2026 (see H)
Goal: enforce discipline and cut doomscrolling ("2027 is not for joke"); monetisation is secondary. Start on a new branch off `omalock-2.0.0` (e.g. `omalock-2.1.0`) once 2.0 has ~1 week of clean Crashlytics/vitals.

**User experience**
- Limit = a group of apps (pick apps, or presets Socials / Games / custom) + daily minutes shared across the group (e.g. Socials 40 min). Optional weekday/weekend amounts.
- Home card meter "Socials: 28 of 40 min today"; ongoing notification shows the meter; warnings at ~75 %, 5 min left, 1 min left.
- At 0: existing block screen with "You've used your 40 min of Socials today. Back at <reset time>"; locked until reset.
- Anti-cheat: lowering a limit applies now; **raising applies tomorrow**; an exhausted limit can't be deleted until reset.

**Escape ("force open") — proposed**: friction screen first, then a **rewarded video ad = +10 min, max 2/day** (escalating: 2nd unlock = 2 ads for 5 min, then none); opt-in **Strict mode** = no escape. Avoid: pay-to-unlock (rewards relapse, Play billing issues) and unlimited ad unlocks.
Later options: friction tasks (breathing countdown, type a commitment), **omaLOCK Pro** subscription (unlimited groups, history, weekly report, no ads).

**Technical plan**
- Usage per group = sum of foreground time from `UsageEvents` (ACTIVITY_RESUMED/PAUSED, i.e. MOVE_TO_FOREGROUND/BACKGROUND) since the day's reset, recomputed on demand (nothing stored, survives process death; ~matches Digital Wellbeing). Don't use `queryUsageStats` buckets (inaccurate).
- New pure, unit-tested logic (like `FocusSchedule`): limit model, usage-from-events, remaining time, reset boundary, raise-tomorrow rule, unlock caps.
- BlockerService must run whenever any limit is active (not only lock windows): screen-off = no checks (existing), ~2 s polling otherwise, 500 ms while a limited app is in front; precise "limit reached" check scheduled at the moment the budget runs out. Measure battery on the S24.
- Coexists with schedule locks and coach locks (blocked set = union).
- Rewarded ad: new AdMob rewarded unit; only after consent (`AdsConsent.canRequestAds`); if no ad/consent, don't trap (strict mode excepted).
- Play: update the **Foreground service (specialUse) declaration** text + `PROPERTY_SPECIAL_USE_FGS_SUBTYPE` to include "tracks time in user-chosen apps to enforce their daily limits".
- Privacy: usage stays on the phone; Analytics only counts ("limit_reached", "limit_unlock"), **no app names** (matches privacy.html). Update privacy.html only if something new leaves the phone.
- Known loopholes (accept for 2.1): uninstall, revoking Usage access (detect + warn notification), mobile web (VPN/Accessibility blocking = Play-risky, later).

**Extras**: "days under limit" streak; coach creates limits ("give me 30 min of TikTok a day") and comments on usage; weekly report + share card ("I saved 4h 20m this week").

**Phasing**: 2.1 = limits + meter/warnings + block + rewarded unlock (cap 2) + strict mode + raise-tomorrow + coach creates limits. 2.2 = friction tasks, under-limit streak, weekly report/share card. Later = Pro, web blocking.

**Decisions (Akeem, 23 Dec 2026):**
1. Escape: as proposed: friction dialog, then rewarded ad: 1st unlock 1 ad = +10 min, 2nd unlock 2 ads = +5 min, then none (cap counted across all limits); opt-in Strict mode = no escape.
2. Reset: **midnight** (local) for everyone.
3. **Ads only** for now; the app stays free (no Pro in 2.1).
4. **Start now** on branch `omalock-2.1.0` (off `omalock-2.0.0`) for on-device testing.

### H. 2.1.0 build (branch `omalock-2.1.0`, versionCode 25, versionName 2.1.0)
Built 23 Dec 2026, not yet committed or on a phone. `./gradlew testDebugUnitTest assembleDebug`: 85 unit tests pass (25 new in `AppLimitsTest`); release Kotlin compiles.

What's in it:
- `AppLimits.kt` (pure, tested): usage per package from UsageEvents (resumed/paused/stopped per activity, screen-off ends the interval, events read from 3 h before midnight and clipped), remaining = limit + bonus − used, anti-cheat edits (fewer minutes / added apps apply now; more minutes / removed apps → `pending` from tomorrow), Strict-off from tomorrow, unlock offers, warnings (75 % / 5 min / 1 min, thresholds bigger than the budget skipped), JSON storage.
- `LimitStore.kt`: limits + Strict mode in FocusPrefs (backed up); today's unlocks / bonus / warned levels in FocusDeviceState (reset at the first read of a new day).
- `LimitEnforcer.kt` + `BlockerService`: service runs all day while any limit exists (`FocusState.limitsNeedService`; Stop Lock no longer kills it then). 2 s checks; 500 ms while a limited app is in front or a lock is on; full usage read only on entering/leaving a limited app, every 60 s inside one, after screen-on and at midnight. Ongoing notification shows "Socials: 12 min left today". Warnings on a new "Daily limit warnings" channel. Locks still win over limits.
- Block screen (`BlockedActivity`, extra `limit_id`): "You've used your 40 min of Socials today", countdown to midnight, "I need more time" → "Is it worth it?" → rewarded ad(s) → bonus + reopens the app. No ad / no consent / timeout (8 s) → time granted anyway (don't trap; daily cap still applies). Strict mode or cap used → no button, goes home after 6 s.
- UI: home card "⏳ Daily limits" (meters), `LimitsActivity` (meters, pending changes, Strict mode, rules), `LimitEditActivity` (presets Socials / Games / Custom, 1–240 min slider, app picker, delete refused while used up).
- Coach: new `set_app_limit` tool ("30 min of TikTok a day") → confirm dialog → creates the limit (or updates one with the same name, same anti-cheat rules).
- Analytics: `limit_created`, `limit_reached` (once per limit per day), `limit_unlock` (param `ads`). No app or group names.
- Manifest: 2 activities; FGS `PROPERTY_SPECIAL_USE_FGS_SUBTYPE` now also says "tracks time in user-chosen apps to enforce their daily limits".

**Phone test 23 Dec 2026 (debug 2.1.0 installed; Play 2.0.0 uninstalled, Repeat Daily test ended):** 2-min Socials limit hit → block screen → test rewarded ad → +10 min worked; no crashes. Found + fixed: (1) a limit created late in the day counted the whole day's earlier use, so it was used up and undeletable on save → limits now count from `createdAt` on their first day (`AppLimits.Usage`, `countFrom`); (2) Telegram (like WhatsApp) excluded from the Socials preset and "Select Socials". 88 unit tests pass. Test limits removed over adb. Repeat Daily 10 pm–7 am re-activated; night 1 on 2.1.0 is not a clean "started by itself" result (app was force-stopped/reinstalled at 22:00).

**Before the 2.1.0 release (blockers):**
- [x] (23 Dec 2026) AdMob **Rewarded** unit "Limit unlock" `ca-app-pub-4473657267431851/2788583190` (reward 1 × "Extra time", no partner bidding / SSV / frequency cap) set in `app/src/release/.../AdUnits.kt`. Debug builds keep Google's test unit.
- [x] (24 Dec 2026) Play Console → App content → Foreground service permissions: description replaced (omaLOCK, locks + daily limits, why it can't be deferred).
- [ ] (check) Same form: **new video link** showing daily limits (create limit → block screen → "min left today" notification; unlisted, < 1 min). Current link is the old lock-only Short. Must be in before 2.1.0 goes for review.
- [ ] Data safety / privacy.html: no change expected (usage stays on the phone, Analytics counts only). Re-check before release.
- [ ] Measure battery on the S24 over a full day with 2 limits. (24 Dec 2026 overnight check: omaLOCK 16.8 of 1,819 mAh in 9 h ≈ 0.9 %, background ≈ 3 mAh; the 3.6 MB data was a user-watched rewarded ad. CPU 3 min 23 s in 9 h.)

**Testing on the phone (debug build: needs the Play build uninstalled first, which wipes its schedule):**
- [ ] Create Socials with a 2–3 min limit → warning at 1 min left → block screen at 0 with countdown to midnight
- [ ] "I need more time" → test ad → +10 min and the app reopens; 2nd time asks for 2 ads (+5); 3rd time no button
- [ ] Skip the ad halfway → no time added, offer shown again
- [ ] Settings → Strict mode on → no "I need more time" and Stop Lock refused (unless the lock is "always on"); switch off → still strict until midnight
- [ ] Raise a limit → "From tomorrow" shown, today unchanged; lower it → applies at once; remove an app → still limited today
- [ ] Delete an older limit → "Deleted · stops at midnight", "Keep this limit" undoes it; delete one made today → gone at once, service stops if nothing else needs it
- [ ] Stop Lock (not strict) → confirm → test rewarded ad → lock stops; skip the ad → lock stays
- [ ] Stats card → Your week (bars, saved time, days under) → Share my week → image + text in the share sheet
- [ ] Add the omaLOCK widget → shows time left per limit and the lock status; updates within ~5 s while the service runs
- [ ] Under-limit streak shows on home after a full day without running out (needs a day to pass)
- [ ] Usage matches Digital Wellbeing (±1–2 min) after a normal day; an app open across midnight counts from 00:00
- [ ] Limits + a schedule lock at the same time; Stop Lock keeps limits running
- [ ] Reboot → limits still enforced; revoke Usage access → home card and Limits screen say "paused"
- [ ] Coach: "give me 30 minutes of TikTok a day" → confirm → limit created

**Improvements batch (23 Dec 2026, not committed yet):** items 1, 2, 4, 5, 6, 9, 12, 13 of the improvement list (8, schedules by weekday, dropped for now). Tests 101 pass, debug + release compile, lint 0 errors, installed on the S24 (no crash on launch).
- (1) Deleting a limit made on an earlier day takes effect at midnight (`deleteFromDay`, "Keep this limit" undoes it); one made today goes at once.
- (2) Strict mode in **Settings**, **two switches** (user choice, 23 Dec 2026): "No extra time on daily limits" (`LIMITS_STRICT`) and "No stopping a lock early" (`LOCKS_STRICT`; an "always on" lock can still be stopped). Each: on applies at once, off waits until midnight. Analytics `strict_limits_on` / `strict_locks_on`.
- (4) In-app review (`ReviewPrompt`, Play Review 2.0.2): after a ≥3-day focus streak, ≥3-day under-limit streak or 20 blocks; installed ≥3 days, ≥60 days apart, max 3 times.
- (5) Weekly report (`WeeklyReportActivity`, opened from the home stats card / Limits screen): time on limited apps per day, time saved vs the 7-day average before each limit (`LIMITS_BASELINES_V1`), days under, blocks, unlocks. Share = 1080×1350 image via FileProvider. Day history (`LimitHistory`, 60 days) lives in FocusDeviceState (not backed up, never leaves the phone).
- (6) Under-limit streak: days in a row where no limit ran out, shown on home.
- (9) Home screen widget (`LimitsWidget`): time left per limit + lock status; pushed from `BlockerService` only when the text changes.
- (12) Home: banner ad and "Developed by" footer removed; stats card opens the weekly report.
- (13) Hardcoded texts moved to `strings.xml` (layouts, dialogs, toasts; coach chat lines stay in code). Stop Lock early is now a **rewarded** ad (was interstitial). Ads SDK **stays 23.6.0**: 24.x/25.x need Kotlin 2.2+/2.4 (project is 2.0.21) — upgrade Kotlin + AGP as its own task.
- **No banners left in the app** (home banner + footer removed; chat screen banner removed 23 Dec 2026). Ads are rewarded only (limit unlock, stop lock early). Now unused in AdMob: "Focus_Lock_Banner", the chat banner unit (`…/3000384920`) and the Stop-button interstitial (leave them; no harm).
- Widget offer (`WidgetPrompt`): once, after the first lock or first limit → system "Add to home screen" sheet (skipped if a widget exists). Lock screen: ongoing notification is `VISIBILITY_PUBLIC`, own group (Android 16 auto-grouping hid its text), status as title + a public version ("🔒 Locked until 11:45 pm" + countdown) for Samsung "Hide content". While a lock blocks: countdown + `requestPromotedOngoing` (Live Update; Android grants PROMOTED_ONGOING on the S24, but Samsung's Now Bar doesn't show it). Third-party lock screen widgets aren't possible on Samsung; widget declares `keyguard` anyway.
- **End-to-end phone test 23 Dec 2026 (debug, S24, Android 17):** all pass — 1-min limit → block screen → 2 test ads → +5 min, app reopens; meter 3 of 6 min; widget updates (limit + lock); coach "block socials 15 min" → lock; lock screen shows locked-until + countdown; weekly report + share image; Strict mode on → Stop Lock refused with toast + hint; delete a limit made today → gone at once. Fixed during test: "time saved" overclaimed on a day in progress (now prorated: `LimitHistory.proratedBaseline`), blocks-this-week 0 when the day began on an older build, progress bar end dots. 102 unit tests pass. Test data then cleared from the phone (limits, strict, history, prompt flags). Screenshots: `C:\Users\Olamide\Pictures\omaLOCK 2.1.0 screens` (no Instagram, notification shade or lock screen wallpaper in them).
- Not yet tested: "Deleted · stops at midnight" + Keep (needs a limit from an earlier day), Strict on the limit block screen, under-limit streak (needs a full day), review prompt (needs 3 days installed).
- New release item: optional separate Rewarded unit "Stop lock early" (release currently reuses "Limit unlock", so AdMob reports mix the two).

**Status notification can be swiped away (25 Dec 2026, not committed):** Android 14+ lets users dismiss the foreground-service notification; a delete intent (`StatusDismissedReceiver`, flag in FocusDeviceState) keeps it hidden — new service commands (opening the app, saving a limit) no longer re-post it. It comes back when a lock starts blocking or the app in front has ≤ 5 min left on a limit (`LimitEnforcer.isNearLimit`), then behaves normally until swiped again. A fresh service start (reboot, update) shows it once (Android requires it). Tested on the S24: swipe → stays gone after reopening the app twice. Near-limit return confirmed 26 Dec 2026; lock-start return not yet seen (daily lock was off).

**Weekend & public-holiday bonus (25 Dec 2026; committed; tested on the S24 26 Dec 2026 — Boxing Day card, holiday bonus unlocks and the notification coming back near the limit all work):** user decided against "no limit on weekends" — limits always count; on rest days each ad unlock is worth more.
- Weekend days follow the country (`AppLimits.weekendDays`): Fri+Sat in SA, EG, KW, QA, BH, OM, JO, IL, IQ, DZ, LY, SD, YE, SY, BD, MV, PS; Fri in IR; Sat in NP; Fri+Sun in BN; Sat+Sun everywhere else (incl. NG, AE). The card names the days. Decided 25 Dec 2026: no Remote Config / paid holiday API for now.
- Rest day = Saturday, Sunday, or a public holiday of the phone's country (no manual days off). 1st unlock (1 ad) = half the limit (10–60 min), 2nd (2 ads) = a quarter (5–30 min); weekdays stay +10 / +5. Strict mode = no unlocks, bonus days included. (`AppLimits.unlockOffer(restDay, limitMinutes)`, `restBonuses`, `isWeekend`.)
- Holidays (`Holidays` pure + `HolidayStore`): Nager.Date `PublicHolidays/{year}/{CC}`; country from SIM → network → locale; only country code + year sent. Nationwide only (global, or ≥ half the regions, e.g. UK). Saved per country/year in FocusDeviceState with the previous fetch; refreshed every 30 days (next year's from December), retry at most hourly. Switch "Include public holidays in <country>" on the Limits screen, **on by default**; turning on counts from tomorrow, off at once. (26 Dec 2026: dropped the rule that a list downloaded on the holiday itself waits a day — it cost the user Christmas and stopped no real cheat; the switch's "from tomorrow" is the anti-cheat.)
- Users are told: Limits screen card (weekday: "Weekend & holiday bonus" explainer; rest day: "Weekend bonus today" / "Holiday bonus today: <name>"; next holiday + date), editor line under the slider ("Weekends & public holidays: 1 ad = +30 min, then 2 ads = +15 min"), block screen offer ("🎉 Weekend bonus: 1 short ad = 30 more minutes"), 5-min warning adds the bonus.
- Nigeria: Nager has no Eid/Maulud and lists only the substitute Monday for weekend Christmas/Boxing Day, so `Holidays.BUILT_IN` ships NG dates (26 + 28 Dec 2026; Eid-el-Fitr, Eid-el-Kabir, Eid-el-Maulud 2027–2028, estimated from the moon; Christmas 2027 + substitutes). Built-in dates win over the download and count without a fetch. **Update the list every year** (check the FG declarations). India isn't covered by Nager. **Privacy policy + Data safety:** add a line that the country code is sent to date.nager.at to load public holidays.
- 113 unit tests pass (new `HolidaysTest`, rest-day unlock tests).

### I. After 2.1.0 (released 27 Dec 2026)
- [ ] Watch Crashlytics / Android vitals; raise the staged rollout to 100 %
- [ ] Post the announcement: reel r3 v3 (ReelFactory, dark green brand look; caption in `Pictures\omaLOCK 2.1.0 announcement\reel-r3-caption.txt`), "Out now" feed + story images, WhatsApp caption
- [ ] Data safety re-check (expected no change); foreground-service video showing daily limits if not yet replaced
- [ ] "Your week" store screenshot after a full week of real data
- [ ] Yearly: update the built-in Nigeria holidays (`Holidays.BUILT_IN`) from the FG declarations
- [ ] Time-based checks still open: "Keep this limit" on an older limit, under-limit streak, full-day battery with 2 limits
- [ ] Optional: separate AdMob Rewarded unit "Stop lock early"

### Later (CTO P2, v2.1+)
Multiple schedules + day-of-week, omaLOCK Pro subscription, translations, Kotlin 2.2+ / ads SDK upgrade.
