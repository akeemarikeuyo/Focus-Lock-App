# omaLOCK 2.0.0 — Play Console guide (step by step)

Follow the parts in order. Tick each box as you go. Nothing here makes 2.0.0 public: you test it privately first (Part 4), and production (Part 8) only happens when you decide.

Files you'll need are in `C:\Users\Olamide\Desktop\omaLOCK store asset\store graphics\`.

---

## Part 0 — One decision before you start

- [x] **Blocked app's name in Analytics: dropped** (17 Dec 2026). The app now only counts that a block happened, and the privacy page says so. You do **not** tick "Installed apps" in Data safety.

---

## Part 1 — Turn on Managed publishing (do this first)

Your 1.x app is live. Without this, any listing change (name, icon, screenshots) goes public as soon as Google approves it, while people still download the old app.

1. Open [play.google.com/console](https://play.google.com/console) → select **Focus Lock App**.
2. Left menu → **Publishing overview**.
3. Find **Managed publishing** → click **Turn on managed publishing** → confirm.
4. From now on, reviewed changes wait in "Changes ready to publish" until you click **Publish**.

- [x] Managed publishing is ON (17 Dec 2026).

---

## Part 2 — Build the signed AAB in Android Studio

1. Open the project `C:\Users\Olamide\Desktop\MyApplication` in Android Studio (not the OneDrive copy).
2. Check the branch in the bottom-right corner says **omalock-2.0.0**.
3. Menu **Build → Generate Signed App Bundle or APK…**
4. Choose **Android App Bundle** → **Next**.
5. Key store:
   - **Key store path:** the box usually remembers the last file. If it's empty, click **Choose existing…** and find your upload key (it was noted as `OneDrive\Documents\focus_lock_key`, but it isn't there now; search your PC for `focus_lock_key` or files ending `.jks`).
   - **Key store password**, **Key alias** `key0`, **Key password**.
   - Leave "Export encrypted key" unticked → **Next**.
6. Build variant: **release** → **Create**.
7. Wait for the "Generate Signed Bundle" popup → click **locate**. The file is `app\release\app-release.aab` (about 10–20 MB).

> ⚠️ If you can't find the key: don't create a new one. Play Console → **Test and release → App integrity → App signing → Request upload key reset**. Google takes a few days. Updates must be signed with the registered upload key.

- [x] `app-release.aab` built and verified (17 Dec 2026): `C:\Users\Olamide\OneDrive\Documents\release\app-release.aab`, key `C:\Users\Olamide\Documents\focus_lock_key`.

---

## Part 3 — Store listing and App content

### 3.1 Main store listing

Left menu → **Grow users → Store presence → Store listings** → open the default listing.

| Field | What to enter |
|---|---|
| **App name** (30 max) | `omaLOCK: App Blocker & Focus` |
| **Short description** (80 max) | See below |
| **Full description** (4000 max) | See below |
| **App icon** | `app-icon 512x512.png` |
| **Feature graphic** | `feature-graphic 1024x500.png` |
| **Phone screenshots** | Remove the old ones. Upload the 5 in `marketing screenshots 1080x1920\` in order 01 → 05 |
| Tablet screenshots | Leave as they are (or remove old Focus Lock ones) |
| Video | Leave empty unless you have a YouTube video |

**Short description** (78 characters):

```
Are you failing exams or missing deadlines because you can't stop scrolling? Do you open social media without thinking when you should be studying or working?

You don't need another gentle "digital wellness" reminder. You need a strict Digital Proctor.

omaLOCK (formerly Focus Lock App) helps you beat phone addiction, prepare for high-stakes exams and master deep work. Pick the apps that distract you, set your focus hours, and the moment you try to open a blocked app, you're locked out and shown how long until it unlocks.

🌍 BUILT FOR HIGH-PRESSURE FOCUS
• Nigeria / West Africa: JAMB, WAEC, NECO, Post-UTME
• India / South Asia: JEE Main, NEET, UPSC, Board Exams
• Global: A-Levels, O-Levels, SATs, University Finals
• Professionals: Deep work, coding bootcamps, ACCA, ICAN and other certifications

🚀 KEY FEATURES

🛡️ Instant App Blocker
Block any app on your phone, including social media, games, video and messaging. Tap "Select Socials" to lock the usual time-wasters in one go.

🔒 Strict Lock Screen
Open a blocked app and you'll see the lock screen with the time left until it unlocks, plus a quick reminder of why you're doing this.

📅 Schedule Your Focus
Set your focus hours (e.g. 9:00 AM to 5:00 PM, or overnight like 10:00 PM to 7:00 AM) and turn on "Repeat every day" to lock in your routine automatically. Locks start on time every day, even after you restart your phone.

🚫 No Easy Way Out
A running lock can't be edited. Stopping early means sitting through a short ad first, so you think twice.

🤖 AI Focus Coach
Your personal accountability partner. Tell it what's distracting you and get short, practical advice, or simply type "Block my apps from 9pm to 11pm" and it schedules the lock for you.

🔥 Streaks & Distraction Counter
See how many times you tried to open a blocked app, build a daily focus streak, and share your score with friends.

✅ Reliability Check
Some phones put apps to sleep to save battery. The reliability check in Settings shows exactly which settings keep your locks on time, with one-tap fixes.

⚡ Quick Settings Tile
Start a focus session in one tap from your notification shade without opening the app.

🌅 Daily Reminder
A short daily nudge at the time you choose to plan your focus. Never more than one a day, none if you've already focused, and you can turn it off any time.

🎨 Light & Dark Mode
A clean, modern design that follows your phone's theme, so it's comfortable for late-night study sessions.

✨ Easy Setup
Just 2 quick switches the first time you lock an app. No pop-ups every time you open it.

⚙️ Lightweight & Battery Friendly
Built with native Android technology. The blocker only runs when a lock is active.

🔐 PRIVACY & PERMISSIONS
• No account needed. The apps you block and your schedule stay on your phone.
• Usage Access: lets omaLOCK see which app is open, so it can block the ones you chose. This is processed on your device only.
• Display over other apps: lets omaLOCK show the lock screen.
• Notifications (optional): lock status and your daily reminder.
• AI Coach: messages you send to the coach are processed by Google's AI service to generate a reply.

omaLOCK never reads your messages, photos or what you type in other apps. We do not sell your data.
Privacy policy: https://akanniola.com/omalock/privacy

Stop scrolling. Start achieving. Download omaLOCK today and take back your focus!
```

**Full description** (3,374 characters; the 1.x text updated for 2.0, same keywords; copy everything inside the box):

```
Lock the scroll. Keep the hours.

omaLOCK blocks the apps that steal your time, on a schedule you choose. Pick your apps, set a start and end time, and they stay locked until the time is up. Today only, or every day.

omaLOCK is the new name for Focus Lock App. Same app, rebuilt to be more reliable, with an AI coach that keeps you honest.

LOCKS ON YOUR SCHEDULE
• Choose any apps to block, or tap Select Socials to pick social media in one go
• Set a start and end time, even overnight (for example 10 pm to 7 am)
• Turn on Repeat every day and the lock starts again tomorrow by itself
• Open a blocked app during a lock and you're sent straight back home

AN AI ACCOUNTABILITY COACH
• Tell the omaLOCK Coach "block socials until 6 pm" and it sets the lock for you
• Ask for a push when you're stuck or tempted to scroll
• Short, direct advice that knows your streak and progress

NO EASY WAY OUT
• A running lock can't be edited
• Stopping early means sitting through a short ad first, so you think twice

STREAKS AND STATS
• See how many distractions you've blocked
• Build a daily focus streak and share your score

BUILT TO BE RELIABLE
• A reliability check in Settings shows which phone settings keep your locks on time, with one-tap fixes
• Locks still start after a restart or while your phone is idle

ONE CHECK-IN A DAY
• An optional daily reminder at the time you choose
• Never more than one a day, and none if you've already focused
• Turn it off any time in Settings

GOOD FOR
Studying and exams, deep work, sleep without your phone, workouts, family time, and breaking the habit of scrolling social media, short videos and games.

PRIVACY
No account needed. The apps you block and your schedule stay on your phone. omaLOCK needs Usage access to see which app is open, and Display over other apps to show the lock screen. It never reads your messages, photos or what you type.
Privacy policy: https://akanniola.com/omalock/privacy

omaLOCK is free and shows ads.

Questions or ideas? Visit https://akanniola.com/omalock/support
```

- [ ] Click **Save** (bottom right). With Managed publishing on, nothing goes public yet.

### 3.2 Store settings

Left menu → **Grow users → Store presence → Store settings**:
- **App category:** Productivity
- **Tags:** pick up to 5 such as Productivity, Self-improvement, Time management, Digital wellbeing (choose the closest ones offered)
- **Email:** your contact email · **Website:** `https://akanniola.com/omalock`
- [ ] Saved.

### 3.3 Privacy policy

Left menu → **Policy and programs → App content → Privacy policy**:
- URL: `https://akanniola.com/omalock/privacy` → **Save**.
- [ ] Done.

### 3.4 Data safety

**App content → Data safety → Start / Edit**. Answer like this:

**Data collection and security**
- Does your app collect or share any of the required user data types? → **Yes**
- Is all of the user data collected by your app encrypted in transit? → **Yes**
- Which of the following methods of account creation does your app support? → **My app does not allow users to create an account**
- Do you provide a way for users to request that their data is deleted? → **Yes** (by email; the policy says so). Delete data URL: `https://akanniola.com/omalock/privacy#delete-data` (steps, what is deleted/kept, retention).

**Data types**: tick exactly these:

| Category → type | Collected | Shared | Optional? | Purposes | Comes from |
|---|---|---|---|---|---|
| Personal info → **Name** | Yes | No | Optional | App functionality, Developer communications | Coach name (sent to Gemini) and the optional updates sign-up |
| Personal info → **Email address** | Yes | No | Optional | Developer communications | Optional email in the coach |
| Location → **Approximate location** | Yes | Yes | Required | Advertising or marketing, Fraud prevention, security and compliance | AdMob (from IP address) |
| Messages → **Other in-app messages** | Yes | No | Optional | App functionality | Messages you send the coach (Gemini) |
| App activity → **App interactions** | Yes | Yes | Required | Analytics, Advertising or marketing | Firebase Analytics; AdMob |
| App info and performance → **Crash logs** | Yes | No | Required | Analytics | Crashlytics |
| App info and performance → **Diagnostics** | Yes | Yes | Required | Analytics, Advertising or marketing | Crashlytics; AdMob |
| Device or other IDs → **Device or other IDs** | Yes | Yes | Required | App functionality, Analytics, Advertising or marketing, Fraud prevention, security and compliance | Advertising ID (AdMob), Analytics app instance ID, FCM token, Firebase installation ID (Remote Config, App Check) |

For each type Play also asks **"Is this data processed ephemerally?"** → answer **No**.

"Shared" means sent to a third party for its own use. Google acting for you (Firebase, Gemini) counts as a service provider, so it isn't "shared". AdMob data is marked shared because Google uses it for ads, which is how Google's own AdMob guidance tells you to declare it.

- [ ] Review the summary → **Save**.

### 3.5 The rest of App content

Still under **App content**, check each section (most were answered for 1.x; update where the answer changed):

| Section | Answer |
|---|---|
| **Ads** | Yes, my app contains ads |
| **App access** | All functionality is available without special access (no login) |
| **Content rating** | Start a new questionnaire if any answer changed. Category: *All other app types* (or Utility/Productivity). Violence, sexuality, gambling, drugs: No. Can users interact or exchange content with each other: **No**. Does it share the user's location with others: No. Digital purchases: No. **If it asks about AI-generated content: Yes** (the coach writes replies). Submit → the rating stays low (Everyone/3+ or similar). |
| **Target audience and content** | Age groups: **13–15, 16–17, 18 and over**. Do not tick anything under 13. "Could your app unintentionally appeal to children?" → No |
| **News app** | No |
| **Health apps** | My app does not have health features |
| **Financial features** | My app doesn't provide any financial features |
| **Government apps** | No |
| **Advertising ID** | Yes, uses advertising ID → purposes: Advertising or marketing, Analytics |
| **Foreground service permissions** | Should already list *Special use*. Keep it: "Monitors the foreground app to block user-selected distracting apps during a focus session." If Play asks for a video, record ~30 s on your phone (set a lock → open a blocked app → lock screen appears), upload to YouTube as **Unlisted**, paste the link. |

- [ ] Every App content section shows a green tick.

---

## Part 4 — Upload to Internal testing (private)

1. Left menu → **Test and release → Testing → Internal testing**.
2. **Testers** tab → **Create email list** → name it `me` → add your Gmail (the one on your phone) → **Save** → tick the list → **Save**.
3. Still on the Testers tab, **copy the "Join on the web" link** and keep it.
4. **Releases** tab → **Create new release**.
5. App signing: should already say *Signed by Google Play* (it is for 1.x). Leave it.
6. **App bundles → Upload** → pick `app\release\app-release.aab`. Wait for it to process. It should say **24 (2.0.0)**.
7. **Release name:** `2.0.0` is filled in automatically.
8. **Release notes** (inside the `<en-US>` tags):

```
<en-US>
Focus Lock App is now omaLOCK.
• New look and icon
• Repeat daily locks now start on time every day, even after a restart
• Reliability check in Settings with one-tap fixes
• Faster AI coach that can set locks for you
• Optional daily reminder, at most once a day
</en-US>
```

9. **Next** → read any warnings (a warning is fine; an **error** must be fixed—send it to Claude) → **Save and publish** / **Start rollout to Internal testing**.

- [ ] Internal release rolled out.

---

## Part 5 — Make the coach work for Play installs

Apps from Play use **Play Integrity** instead of your debug token. Without this, every tester sees "I couldn't reach my coaching brain right now".

**5.1 Copy the app signing fingerprint**
1. Play Console → **Test and release → App integrity → App signing** (tab or link "Settings" under Play app signing).
2. Under **App signing key certificate**, copy the **SHA-256 certificate fingerprint**.

**5.2 Link Play Integrity**
1. Same **App integrity** page → **Play Integrity API** section → **Link Cloud project**.
2. Choose the project **focuslockapp-analytics** (the Firebase project) → **Link**.

**5.3 Add the fingerprint in Firebase**
1. [console.firebase.google.com](https://console.firebase.google.com) → **focuslockapp-analytics** → ⚙️ **Project settings** → **General**.
2. Scroll to **Your apps** → the Android app `com.focuslockapp.myapplication` → **Add fingerprint** → paste the SHA-256 → **Save**.

**5.4 Check App Check**
1. Firebase → **Build → App Check** (or Security → App Check) → **Apps** tab.
2. The Android app should show **Play Integrity** as registered. If not, click it → **Play Integrity** → paste the same SHA-256 → **Save**.
3. **APIs** tab → *Firebase AI Logic* (Gemini). If it says **Enforced**, Play Integrity must work. Leave it as it is.

- [ ] Fingerprint added and Play Integrity registered.

---

## Part 6 — Install from Play and test

> Uninstalling the debug build deletes its data on the phone (schedule, streak, chat). Note your 10 pm–7 am schedule so you can set it again.

1. On the phone: long-press omaLOCK → **Uninstall**.
2. Open the **"Join on the web" link** from Part 4 on the phone → **Become a tester** → **Download it on Google Play** → **Install**. (It can take 10–30 minutes after rollout before the link works.)
3. Test:
   - [ ] Icon and the name **omaLOCK** on the home screen
   - [ ] Setup: Usage access + Display over other apps find "omaLOCK"
   - [ ] Settings → Reliability check, tap each Fix
   - [ ] A short lock (e.g. 5 minutes) on Instagram → opening it shows the block screen
   - [ ] **Coach replies** (this tests Part 5). If you get "couldn't reach my coaching brain", wait 15 minutes and try again, then tell Claude
   - [ ] Ask the coach "block socials for 30 minutes" → confirm dialog → lock starts
   - [ ] Ads load (real ads now, **don't tap them** — your own clicks can get your AdMob account flagged)
   - [ ] Set your real Repeat Daily schedule again and leave it for a few days (PROGRESS.md section E)

---

## Part 7 — Before production (later)

- [ ] AdMob → **Privacy & messaging** → create the **GDPR message** for omaLOCK (PROGRESS.md section D).
- [ ] Firebase: rename the Android app display name to omaLOCK (cosmetic).
- [ ] Repeat Daily worked for 3+ days without opening the app.

## Part 8 — Production release (only when you decide)

1. **Test and release → Testing → Internal testing** → on the 2.0.0 release, **Promote release → Production**.
2. Choose a **staged rollout**, e.g. **20%**, add the same release notes → **Save** → **Send for review**.
3. **Publishing overview** → when it shows changes ready (release + new store listing) → **Publish**. Listing and app go live together.
4. Watch Crashlytics and Play **Android vitals** for 2–3 days, then raise the rollout to 100%.
5. Then: post the WhatsApp images, merge `omalock-2.0.0` → `main`.
