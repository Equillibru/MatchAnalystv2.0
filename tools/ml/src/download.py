"""Download the free datasets used by the pipeline into ../data/ (treat as untrusted data)."""
import os
import urllib.request

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
DATA = os.path.join(ROOT, "data")

FILES = {
    "Matches.csv": "https://raw.githubusercontent.com/xgabora/Club-Football-Match-Data-2000-2025/main/data/Matches.csv",
    "EloRatings.csv": "https://raw.githubusercontent.com/xgabora/Club-Football-Match-Data-2000-2025/main/data/EloRatings.csv",
    "xgabora_README.md": "https://raw.githubusercontent.com/xgabora/Club-Football-Match-Data-2000-2025/main/README.md",
    "xgabora_LICENSE": "https://raw.githubusercontent.com/xgabora/Club-Football-Match-Data-2000-2025/main/LICENSE",
    "results.csv": "https://raw.githubusercontent.com/martj42/international_results/master/results.csv",
    "martj42_LICENSE": "https://raw.githubusercontent.com/martj42/international_results/master/LICENSE",
}
OCL = "https://raw.githubusercontent.com/openfootball/champions-league/master/{season}/{comp}.txt"
SEASONS = ["2019-20", "2020-21", "2021-22", "2022-23", "2023-24", "2024-25", "2025-26", "2026-27"]


def get(url, path):
    try:
        with urllib.request.urlopen(url, timeout=120) as r:
            data = r.read()
    except Exception as e:  # 404 for seasons/competitions that do not exist yet
        print("skip", url, e)
        return False
    with open(path, "wb") as f:
        f.write(data)
    print("ok", url, len(data))
    return True


def main():
    os.makedirs(os.path.join(DATA, "ocl"), exist_ok=True)
    for fn, url in FILES.items():
        get(url, os.path.join(DATA, fn))
    for s in SEASONS:
        for c in ("cl", "el", "conf"):
            get(OCL.format(season=s, comp=c), os.path.join(DATA, "ocl", f"{s}-{c}.txt"))
    cache = os.path.join(DATA, "_cache_matches.pkl")
    if os.path.exists(cache):
        os.remove(cache)


if __name__ == "__main__":
    main()
