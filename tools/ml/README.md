# Bet Analyst - learning model (pipeline + Kotlin port)

## Layout
```
data/            downloaded raw data (untrusted; never executed) + caches (_*.pkl)
src/             Python pipeline (reference implementation)
  download.py      fetch datasets (URLs listed inside)
  normalize.py     team-name normalisation + token similarity (spec shared with Kotlin)
  aliases_curated.py  hand-curated name variants (clubs + national teams)
  data.py          load club / European-cup / international matches into one time-ordered list
  engine.py        THE model (ratings layer + learning layer); kotlin/MlEngine.kt is a line-by-line port
  resolve.py       name -> team-key resolution (port: MlEngine.resolveTeam)
  model_setup.py   initial state, competition aliases, chronological runner
  tune.py          ratings hyper-parameters on pre-2018/19 data -> export/tuned_params.json
  backtest.py      calibration fit (2018/19-2021/22) + walk-forward test (2022/23 -> 2026/27 start)
  export.py        export/model_weights.json, export/team_aliases.json, kotlin/GoldenVectors.json, sanity predictions
  selfcheck.py     JSON round-trip + golden replay in Python
  run_all.sh       runs everything in order
export/          shippable seed + alias table + backtest_results.json + sanity_upcoming.json
kotlin/          package com.rk.betanalyst.engine.ml (pure Kotlin, stdlib + java.text.Normalizer only)
REPORT.md        data, model, backtest, verdict, recommendations
```

## Rerun
```
pip install --break-system-packages numpy scipy pandas   # pandas only used for ad-hoc inspection
bash src/run_all.sh          # ~1 min after download (python -I, isolated mode)
```
Every step is deterministic. To refresh the model with newer results, rerun the whole script: ratings are replayed
chronologically from 1990/2000, so the shipped state equals what an always-on phone would have learned.

## Integrating the Kotlin port (Android)
1. Copy `kotlin/Ml*.kt` (except the test) to `app/src/main/java/com/rk/betanalyst/engine/ml/`.
2. Copy `export/model_weights.json` and `export/team_aliases.json` to `app/src/main/assets/`.
3. Copy `kotlin/MlEngineGoldenTest.kt` to `app/src/test/java/com/rk/betanalyst/engine/ml/` and
   `kotlin/GoldenVectors.json` to `app/src/test/resources/`. Needs `testImplementation "junit:junit:4.13.2"`.
   No org.json dependency (own tiny JSON parser), so it runs as a plain JVM unit test: `./gradlew test`.
4. Create one engine for the whole app:
```kotlin
val engine = MlEngine(
    seedJson = assets.open("model_weights.json").bufferedReader().readText(),
    aliasesJson = assets.open("team_aliases.json").bufferedReader().readText(),
    store = object : MlStateStore {            // e.g. backed by Room / DataStore
        override fun load(): String? = prefs.getString("ml_state", null)
        override fun save(json: String) { prefs.edit().putString("ml_state", json).apply() }
    })
val p = engine.predict("Slovakia", "Faroe Islands", "UNL", MlOdds(1.36, 4.8, 9.5), LocalDate.of(2026,11,14).toEpochDay())
engine.update(MlSettledMatch("Slovakia", "Faroe Islands", "UNL", day, 2, 0, odds = MlOdds(1.36, 4.8, 9.5), matchId = "fd-12345"))
```
Construction parses ~65 KB JSON (do it off the main thread). State saved after each `update` is ~100 KB.
A new seed `version` replaces the persisted state (learned updates since the seed are then dropped).
