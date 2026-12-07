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

1. **Deploy the migration**: Actions > Deploy database > run on main with reset = no.
   Then in the SQL editor check your own address is there: `select * from private.approved_users;`
2. **Dashboard > Authentication > Providers**: keep Google on; make sure Anonymous sign-ins are off.
3. **Release signing key**: create a real release keystore (not the debug key) and keep it out of the repository.
   Its SHA-256 certificate digest goes into `ALLOWED_CERT_SHA256`.
4. **Google Cloud**: create a project, enable the Play Integrity API, create a service account, download its JSON key.
   (The app does not need to be on the Play Store; with `ALLOW_SIDELOAD=true` a sideloaded build signed with your key passes.)
5. **Secrets** (from a terminal with the Supabase CLI, never pasted into a chat):
   ```
   supabase secrets set --project-ref <ref> ANTHROPIC_API_KEY=... ALLOWED_CERT_SHA256=<digest> \
     PLAY_INTEGRITY_SA_JSON="$(cat service-account.json)"
   supabase functions deploy claude-proxy --workdir backend --project-ref <ref>
   ```
   For a first test before the app sends integrity tokens, add `INTEGRITY_MODE=off`, and remove it afterwards.
6. **App build**: put the Google Cloud project NUMBER in `~/.gradle/gradle.properties` as
   `playIntegrityCloudProject=123456789012`, and build the release with the four `RELEASE_KEYSTORE_*` / `RELEASE_KEY_*`
   environment variables set (see `app/build.gradle.kts`). Install that release APK; the debug build is no longer the one to use.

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
