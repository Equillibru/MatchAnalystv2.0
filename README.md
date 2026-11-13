# Bet Analyst

An Android app that helps you play a **virtual-money football betting tournament** with friends.
It does not place bets and handles no real money. It reads football data from free APIs, estimates
probabilities, and suggests picks that follow your tournament rules.

What it does:

- **Tournaments and bet log.** You can run several tournaments, each with its own balance, rules and bet history.
  Stakes follow your rule: at least 50% of the balance per bet until the balance is above $100.
- **Suggestions in three parts** every time you ask:
  1. **Single outcome:** 1, 2, 1X or X2 at odds above 1.35. Double chance is preferred.
  2. **Same-game builder:** several markets in one match (goals, cards, corners, shots on target, and so on).
     Each leg shows its probability and fair price.
  3. **Multi-match builders:** low, medium and high risk, each with combined odds, chance and weakest leg.
- **Honest numbers.** When data is missing the app says so and never makes numbers up. "Fair price, no edge"
  means the bookmaker's price looks right and there is no value in the pick.
- **Optional Claude review.** Claude, Anthropic's AI, reads the suggestions and gives each one a verdict
  (Keep, Caution or Drop) and its main risk, in plain text.
- **Schedules and alerts.** Scans can run automatically at times you choose. You get a notification when a
  pick's probability reaches your alert threshold.
- **Learning.** After matches finish, the app settles your bets and its own suggestions, then adjusts its
  calibration. It also shows short lessons, for example "draws beat our 1/2 picks 4 times this month".


## What's new in v1.3 (versionCode 4)

- **Learning ratings model.** A second model built from 145k past matches (free data) now runs alongside the
  engine. It rates every team's attack and defence, and **keeps learning on your phone** from every finished
  match the app analysed. It mostly helps national teams and cups, where free keys give little team data. Details
  and honest test results: `NOTES_ML.md`. It does **not** beat bookmaker odds on club leagues.
- **Value-first singles.** A single with positive expected value always comes first. When no pick is worth the
  price, you still get the best-value one with a red **Below break-even** warning. Stakes still follow your rule.
- **Match detail screen.** Tap any pick: model vs bookmaker chances, expected goals, Over 2.5, BTTS, confidence,
  reasons, news and every pick for that match with its value.
- **Bet slip.** "Add to slip" anywhere, review sheet with tournament picker, odds and stake; quick Won/Lost with Undo.
- **Stats tab.** Profit, ROI, hit rate, streaks, bankroll chart, and model accuracy (predicted vs actual, Brier
  score vs the bookmaker and vs the learning model, calibration chart).
- **Polish.** Light and dark themes without a dark launch flash, first-run guide, compact scan button
  ("Scan 3"), grouped diagnostics, kickoff time first in Picks.
- **Fixes.** Free-key bets (Nations League, Europa/Conference League) now settle; settlement never overwrites a bet
  you settled; upgrades never wipe your data; out-of-credits no longer shows as "invalid key"; rate-limit retries.

**First build of v1.3:** Build > Make Project, then run the unit tests (Terminal: `.\gradlew test` on Windows PowerShell,
`./gradlew test` on Mac). Send any red errors to the assistant exactly as shown.

---

## 1. Install Android Studio (one time)

1. Download **Android Studio** from <https://developer.android.com/studio> (Windows or Mac) and install it with the default options.
2. Open it. The first time, it runs a setup wizard. Choose **Standard** and let it download the Android SDK.
   This can take 10–30 minutes.

## 2. Open the project

1. Copy the whole `BetAnalyst` folder to your computer, for example to `Documents/BetAnalyst`.
2. In Android Studio choose **File > Open** (on the welcome screen, **Open**) and select the `BetAnalyst` folder.
3. If it asks whether to trust the project, choose **Trust Project**.
4. Wait for **Gradle sync** to finish. The progress bar at the bottom shows it, and the first sync downloads a lot.
   When the bottom bar is quiet and there are no red errors, sync is done.

## 3. Put the app on your phone

### Option A: USB cable (easiest for updates)
1. On the phone, open **Settings > About phone** and tap **Build number** 7 times. You will see "You are now a developer".
   On Samsung phones the path is **Settings > About phone > Software information > Build number**.
2. Go to **Settings > System > Developer options** (Samsung: **Settings > Developer options**) and turn on **USB debugging**.
3. Connect the phone with a USB cable. On the phone, tap **Allow** when it asks about USB debugging.
4. In Android Studio, pick your phone in the device list at the top, then press the green **Run ▶** button.
   The app installs and opens.

### Option B: Build an APK file
1. In Android Studio choose **Build > Build App Bundle(s) / APK(s) > Build APK(s)**.
2. When it finishes, click **locate** in the pop-up. The file is `app/build/outputs/apk/debug/app-debug.apk`.
3. Copy the file to your phone by cable, email or cloud drive, then tap it on the phone.
4. Android will ask you to allow installs from that app (Files, Gmail, Drive...). Allow it and tap **Install**.

When the app opens for the first time, allow **notifications** so that you get alerts.

---

## 4. Get your free API keys

Open **Settings** in the app and paste each key into its field. The app stores keys encrypted on the phone only.

| Key | Where | What it gives | Free tier |
|---|---|---|---|
| **football-data.org** | <https://www.football-data.org/client/register>: register, and the token arrives by email | Fixtures, results, standings (Champions League and top leagues) | 10 requests per minute |
| **API-Football** | <https://dashboard.api-football.com/register> (api-sports.io): sign up, then copy the key from the **Account / My Access** page | Fixtures for UEFA cups and Nations League, odds, team stats, injuries, lineups, head-to-head | 100 requests per day |
| **The Odds API** | <https://the-odds-api.com>: choose the **Starter (free)** plan, and the key arrives by email | Bookmaker prices (1X2, totals) | 500 credits per month |
| **Anthropic (Claude)**, optional | <https://console.anthropic.com> (Anthropic Console; it may redirect to platform.claude.com): sign up, add a little credit under **Billing**, then **API Keys > Create Key** | The AI review of each scan | Paid per use (see costs) |

You need at least **API-Football** or **football-data.org** for fixtures. With more keys you get better data.
Without the Anthropic key everything still works, but you get no AI review.

In Settings you can also change the **Claude model**. The default is `claude-sonnet-5-5`. A Haiku model is cheaper,
and an Opus model is more thorough.

## 5. Costs

- football-data.org, API-Football and The Odds API are free on the tiers above. The app stops when a quota runs out
  and tells you so. It never charges you.
- **Claude** charges per token. One review sends the scan summary, about 3,000–8,000 tokens, and gets up to about
  1,500 tokens back. **Approximate** cost per scan with AI review:
  - Haiku: well under $0.01
  - Sonnet (default): about $0.01–$0.04
  - Opus: about $0.03–$0.08

  Actual cost depends on the model, the number of matches and the length of your instruction. Check the
  Anthropic Console's usage page. Two scheduled scans a day on Sonnet cost roughly $0.60–$2.50 a month (approximate).
  You can turn off "use AI" for any scan.
- **AI web research (optional, on by default when a Claude key is set):** before building the suggestions, Claude searches the web for team news on up to 6 key matches per scan. It looks for injuries, suspensions, coach changes, lineups, fatigue and motivation, and every claim must cite a source link. The extra cost is **approximately** $0.07–$0.10 per researched match on Sonnet ($0.03–$0.04 on Haiku). That is mostly the web searches at $0.01 each, plus the search results read as input. A matching scan costs about $0.40–$0.90. The app keeps a running monthly estimate and stops researching at your budget (default $5 a month). Change the limits in the AI settings. Matches researched again within 6 hours cost nothing.

## 6. How scans, schedules and alerts work

- **Scan now:** type an instruction such as "Nations League this weekend, safe picks" and start the scan.
  It runs in the background. You get a "Scan ready" notification and can open the result in the app.
- **Schedules:** add a schedule with a name, an instruction, competitions, a time of day, how many days ahead
  to look, and an **alert threshold** (for example 70%). Every day at that time, on your phone's time zone,
  the app scans the matches in that window. If any pick or builder reaches the threshold, you get a
  high-priority alert. Tap it to open the suggestion.
  - Android may run the job a few minutes late to save battery. That is normal.
  - A scan needs internet. If the phone is offline, it waits until it is online.
- **Results:** every 6 hours the app checks finished matches. It settles your pending bets and its own suggestions,
  updates what it has learned, and sends a "Results settled" notification.
  - Goal markets settle automatically from the final score: 1X2, double chance, over/under, both teams to score
    and team goals.
  - Corners, cards, shots, fouls, saves and player props need match statistics the free data does not provide.
    These legs stay **Pending** with a note, so settle them yourself in the bet log. The app never guesses a result.

---

## 7. Troubleshooting

**First step for any problem:** open **Settings > Run diagnostics**. It checks every key, your quotas, how many fixtures each competition has in the next 7 days (and why a competition has none), Claude, notifications and battery settings. Lines marked FAIL or WARN tell you what to fix.

**"No … fixtures between …"**: the message shows the exact period searched and the data providers' notes. Use a longer period ("next 7 days"), or check the notes. For example, the free API-Football plan does not include the current season, so UEFA cups and the Nations League then need a The Odds API key.

**A scan takes several minutes**: free tiers limit requests per minute, so a big scan can take 5–6 minutes. Scan fewer competitions or a shorter period. If time runs out, the app analyses what it can and says how many fixtures it skipped.

**Gradle sync fails**
- Use the latest stable Android Studio, then try **File > Sync Project with Gradle Files** again.
- "SDK location not found": open **Tools > SDK Manager**, install **Android 14 (API 34)**, and sync again.
- "Gradle JDK" or Java version errors: go to **Settings > Build, Execution, Deployment > Build Tools > Gradle** and set
  **Gradle JDK** to the bundled **jbr-17** (or any JDK 17+).
- If the project has no Gradle wrapper and Studio asks how to run Gradle, accept its suggestion to use or create the
  Gradle wrapper. Any Gradle 8.7 or newer works.
- Network or proxy errors while downloading: check your internet and VPN, then retry. The first sync needs to download
  a lot of files.

**"Add your … key in Settings"**: the scan needs that provider. Paste the key in Settings, check for spaces at the start
or end, and try again.

**"Quota exceeded" or "429"**: a free tier has run out. API-Football resets daily, and The Odds API resets monthly.
Scan fewer competitions or fewer days, and remove duplicate schedules. Settings shows the remaining quota where the provider reports it.

**No AI review**: there is no Anthropic key, the account has no credit, or the model name is wrong. Reset the model to
`claude-sonnet-5-5`. The scan still works without the review.

**Notifications don't show**
- Android 13+: go to **Settings > Apps > Bet Analyst > Notifications** and turn them on, including the
  "Pick alerts" and "Results" categories.
- Check that notifications are turned on in the app's own Settings screen.
- Check Do Not Disturb.

**Scheduled scans don't run, or run very late.** This is battery optimisation:
- Go to **Settings > Apps > Bet Analyst > Battery** and choose **Unrestricted** (or "Don't optimise").
- Samsung: also remove the app from **Settings > Battery > Background usage limits > Sleeping apps**.
- Xiaomi, Huawei, OnePlus and Oppo: allow **Autostart** and turn off battery saver for the app.
- Open the app once after a phone restart. This re-syncs the schedules, although Android normally keeps them anyway.

**Wrong times**: schedules use the phone's time zone. Change the phone's time zone or the schedule time.

---

*For fun among friends with virtual money. The app gives estimates, not certainties.*
