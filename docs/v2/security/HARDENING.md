# Hardening against cloning: server-side lock (phase 1)

Goal: a copy of the APK, or an AI reading it, gets nothing that works. The durable part is that the prompts, the Claude key and
the model stay on the server and only answer your own signed app, used by people you approved.

## What changed

| Piece | Before | After |
|---|---|---|
| Who can sign in | Any Google account (if sign-ups are open in the dashboard) | Only e-mails in `private.approved_users` (migration 0010). Everyone with an account today is added automatically. |
| Shared data (fixtures, odds, forecasts, teams, competitions, config) | Any signed-in account | Approved accounts only; removing someone cuts their reads at once |
| `model_params`, `match_analyses` | Readable by any signed-in account | Not readable from the app at all (the app never used them) |
| Claude prompts and tool definitions | Plain strings in the APK | Only in `backend/supabase/functions/claude-proxy/` (server) |
| Claude key | Typed into the app by each player | One server secret; never on a phone |
| Who may call Claude | Anyone with a key | Approved account + genuine app (Play Integrity, your signing certificate) + budget and hourly limit |

## Tests

- Database: `backend/supabase/tests/13_access_gate.sql` (27 checks). Suites 02 to 12 still pass; older suites switch the gate
  off inside their own rolled-back transaction, like they do for terms. `deploy/apply.sh` post-check passes.
  `01_rls_smoke.sql` already failed before this change (it expects to run on 0001 only).
- Edge Function: `deno test backend/supabase/functions/claude-proxy/proxy_test.ts` (13 tests: attestation verdicts, request
  binding, input validation, cost, prompts moved intact). `deno check` passes.

## Owner steps to switch it on (in this order)

Never paste a key or password into a chat or commit it. The project ref below is the Supabase project id (public).

### Part A: prepare (any time)

1. **Disable the duplicate model job in this repo**: Actions > Model job > ⋯ > Disable workflow. The live forecast job keeps
   running from BetAnalyst; running both would double-write forecasts once secrets exist here.
2. **Supabase > Authentication > Sign In / Providers**: Anonymous sign-ins OFF, Google ON.
3. **Release key** (outside any repository, back it up with its password):
   `keytool -genkeypair -v -keystore release.jks -alias matchanalyst -keyalg RSA -keysize 4096 -validity 10000`
4. **Its fingerprint** for `ALLOWED_CERT_SHA256` (Git Bash or macOS terminal):
   `keytool -exportcert -alias matchanalyst -keystore release.jks | openssl dgst -sha256 -binary | openssl base64 | tr '+/' '-_' | tr -d '='`
5. **Google Cloud**: create a project (note its project NUMBER), enable "Google Play Integrity API", create a service account
   (no role needed) and a JSON key for it (secret).
6. **Anthropic Console**: a new API key used only by the server, with a monthly spend limit.
7. **Supabase CLI** installed, then `supabase login`.

### Part B: after this PR is merged

8. **Database**: Settings > Environments > create `production`, add secret `SUPABASE_DB_URL` (same value as in BetAnalyst).
   Actions > Deploy database > Run workflow, reset = no. Expect `POST-CHECK PASSED`.
9. **Allowlist check** (SQL editor): `select email from private.approved_users;` must list your address.
10. **Function secrets and deploy**: create `proxy.env` OUTSIDE the repository with
    `ANTHROPIC_API_KEY=...`, `ALLOWED_CERT_SHA256=...`, `PLAY_INTEGRITY_SA_JSON=<the JSON on one line>`, `INTEGRITY_MODE=off`, then
    ```
    supabase secrets set --project-ref kjzxurdwedzorxdmnivj --env-file <path>/proxy.env
    supabase functions deploy claude-proxy --workdir backend --project-ref kjzxurdwedzorxdmnivj
    ```
    (If the CLI asks for a config: `supabase init --workdir backend` once, then deploy again.)
11. **Release build**: `playIntegrityCloudProject=<project number>` in `~/.gradle/gradle.properties`; set
    `RELEASE_KEYSTORE_FILE`, `RELEASE_KEYSTORE_PASSWORD`, `RELEASE_KEY_ALIAS`, `RELEASE_KEY_PASSWORD`; run `./gradlew assembleRelease`.
    Output: `app/build/outputs/apk/release/app-release.apk`.
12. **Install**: uninstall the old app first (different signing key). **This erases data kept only on the phone** (v1 local
    tournaments, bet log, AI settings); server tournaments and bets are unaffected.
13. **Test, then lock**: ask the Agent something; then `supabase secrets unset --project-ref kjzxurdwedzorxdmnivj INTEGRITY_MODE`
    and ask again. On failure: Dashboard > Edge Functions > claude-proxy > Logs, look for "integrity refused".
14. **Friends**: add each e-mail (below), send them the new APK; they uninstall the old app first.
15. **Clean up**: revoke Anthropic keys that were typed into the old app.

## App side (phase 2, done)

- `v2/ClaudeProxy.kt` is the only route to Claude. `ClaudeAnalyst` (scan review and news research) and `AgentFlow` (Agent tab)
  send task data only; the prompts, the agent's tool definitions, the model and the key are gone from the APK.
- `v2/AppIntegrity.kt` requests a Play Integrity standard token bound to `base64url(SHA-256(userId + "\n" + body))`; the app
  test and the server test share one vector.
- Release builds: R8 on (obfuscation, shrinking, resource shrinking), debug and info logs stripped, signed with your own
  release key, `debuggable` false. The reflective lookup in `AiSettingsBridge` was replaced by a direct call so R8 cannot break it.
- CI builds the release APK too and fails if a Claude prompt or `api.anthropic.com` ever reappears in the dex files.
- Left as is: the Anthropic key field in Settings still exists but nothing reads it any more; the v1 data keys
  (football-data.org, API-Football, The Odds API) are still entered on the phone.

## Adding or removing a friend

```sql
insert into private.approved_users (email, note) values ('friend@gmail.com', 'name');
delete from private.approved_users where email = 'friend@gmail.com';  -- then Ban the user in Authentication > Users
```

## Known limits

- Removing someone from the list stops their reads and their Claude calls at once. Their existing session can still call the
  betting functions (place_bet and so on) until you ban the account in the dashboard.
- A person with a rooted phone and your genuine app can still watch what the app receives. That is data you already show
  them; the prompts, the key and the model never reach the phone.
