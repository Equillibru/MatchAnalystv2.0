"""Idempotent seed of competitions (22 PRD rows) and model_params v1. HANDOVER: neither is seeded yet."""
import json
import os

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
SEED_WEIGHTS = os.path.join(ROOT, "app", "src", "main", "assets", "ml", "model_weights.json")
SEED_ALIASES = os.path.join(ROOT, "app", "src", "main", "assets", "ml", "team_aliases.json")

# name, country, international, odds sport key, FD code, API-Football id (v1.3 Competitions.kt), pilot status, seed ratings code
COMPETITIONS = [
    ("Premier League", "England", False, "soccer_epl", "PL", 39, "in", "E0"),
    ("Ligue 1", "France", False, "soccer_france_ligue_one", "FL1", 61, "in", "F1"),
    ("Bundesliga", "Germany", False, "soccer_germany_bundesliga", "BL1", 78, "in", "D1"),
    ("Serie A", "Italy", False, "soccer_italy_serie_a", "SA", 135, "in", "I1"),
    ("LaLiga", "Spain", False, "soccer_spain_la_liga", "PD", 140, "in", "SP1"),
    ("Primeira Liga", "Portugal", False, "soccer_portugal_primeira_liga", "PPL", 94, "in", "P1"),
    ("Belgian Pro League", "Belgium", False, "soccer_belgium_first_div", None, 144, "limited", "B1"),
    ("Eredivisie", "Netherlands", False, "soccer_netherlands_eredivisie", "DED", 88, "in", "N1"),
    ("Romanian SuperLiga", "Romania", False, None, None, 283, "out", "RO1"),
    ("Turkish Super Lig", "Turkey", False, "soccer_turkey_super_league", None, 203, "limited", "T1"),
    ("Greek Super League", "Greece", False, "soccer_greece_super_league", None, 197, "limited", "G1"),
    ("Danish Superliga", "Denmark", False, "soccer_denmark_superliga", None, None, "limited", "DEN"),
    ("Allsvenskan", "Sweden", False, "soccer_sweden_allsvenskan", None, None, "limited", "SWE"),
    ("Eliteserien", "Norway", False, "soccer_norway_eliteserien", None, None, "limited", "NOR"),
    ("Championship", "England", False, "soccer_efl_champ", "ELC", None, "limited", None),
    ("UEFA Champions League", "Europe", True, "soccer_uefa_champs_league", "CL", 2, "in", "UCL"),
    ("UEFA Europa League", "Europe", True, "soccer_uefa_europa_league", None, 3, "limited", "UEL"),
    ("UEFA Conference League", "Europe", True, "soccer_uefa_europa_conference_league", None, 848, "limited", "UECL"),
    ("UEFA Nations League", "Europe", True, "soccer_uefa_nations_league", None, 5, "limited", "INT_NL"),
    ("World Cup Qualifiers (Europe)", "Europe", True, "soccer_fifa_world_cup_qualifiers_europe", None, None, "limited", "INT_Q"),
    ("Africa Cup of Nations", "Africa", True, "soccer_africa_cup_of_nations", None, None, "out", "INT_T"),
    ("Africa Cup of Nations Qualifiers", "Africa", True, None, None, None, "out", "INT_Q"),
]
RATINGS_CODE = {c[0]: c[7] for c in COMPETITIONS}
DEFAULT_PARAMS = {"blend_weight": 0.70, "rho": -0.06, "max_goals": 10, "freshness_hours": 36}
PARAMS_VERSION = "v1"


def seed(store, log=print):
    have = {c["name"]: c for c in store.select("competitions", {"select": "id,name"})}
    new = []
    for name, country, intl, sport, fd, af, status, _ in COMPETITIONS:
        if name not in have:
            new.append({"name": name, "country": country, "is_international": intl, "odds_api_sport_key": sport,
                        "football_data_code": fd, "api_football_id": af, "pilot_status": status,
                        "is_active": status != "out"})
    if new:
        store.insert("competitions", new)
    log("seed: %d competitions inserted, %d already present" % (len(new), len(have)))
    if not store.select("model_params", {"version": "eq." + PARAMS_VERSION}):
        store.insert("model_params", {"version": PARAMS_VERSION, "params": DEFAULT_PARAMS,
                                      "note": "pilot defaults: market weight 0.70, 36 h freshness (owner decisions D3, D4)"})
        log("seed: model_params %s inserted" % PARAMS_VERSION)
    return len(new)


def load_engine():
    import sys
    sys.path.insert(0, os.path.join(ROOT, "tools", "ml", "src"))
    from engine import Engine
    with open(SEED_WEIGHTS, encoding="utf-8") as f:
        eng = Engine(json.load(f))
    with open(SEED_ALIASES, encoding="utf-8") as f:
        aliases = json.load(f)["aliases"]
    return eng, aliases
