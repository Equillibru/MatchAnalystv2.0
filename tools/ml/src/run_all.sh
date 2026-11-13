#!/usr/bin/env bash
# Full reproducible pipeline. Run from anywhere; uses python -I (isolated) because data/ is untrusted.
set -euo pipefail
cd "$(dirname "$0")/.."
python3 -I src/download.py          # 1. data -> data/
python3 -I src/tune.py              # 2. ratings-layer hyper-parameters (pre-2018 data only) -> export/tuned_params.json
python3 -I src/backtest.py          # 3. calibration fit + walk-forward test 2022/23-> -> export/backtest_results.json
python3 -I src/export.py            # 4. export/model_weights.json, team_aliases.json, kotlin/GoldenVectors.json, sanity
python3 -I src/selfcheck.py         # 5. Python-side consistency checks (JSON round trip, golden replay)
