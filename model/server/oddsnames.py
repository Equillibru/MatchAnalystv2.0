"""Name aliases between football-data.org (and our teams table) and The Odds API. Each group lists names that are the SAME club even though
the normalised names differ. Matching is exact on the group, so an alias can never merge two different clubs (no prefix or fuzzy step).
Used only to attach an Odds API event to a fixture of the same competition within 2 h of kickoff (jobs.event_fixture)."""
import os
import sys

from . import identity, seed

sys.path.insert(0, os.path.join(seed.ROOT, "tools", "ml", "src"))
from normalize import normalize  # noqa: E402

GROUPS = [
    # LaLiga
    ("Athletic Club", "Athletic Bilbao"), ("RCD Espanyol de Barcelona", "Espanyol"), ("Club Atlético de Madrid", "Atletico Madrid", "Atlético Madrid"),
    ("Real Betis Balompié", "Real Betis"), ("Deportivo Alavés", "Alaves"), ("Rayo Vallecano de Madrid", "Rayo Vallecano"),
    ("RC Celta de Vigo", "Celta Vigo"), ("Real Sociedad de Fútbol", "Real Sociedad"), ("Levante UD", "Levante"), ("CA Osasuna", "Osasuna"),
    # Premier League, Championship
    ("Brighton & Hove Albion FC", "Brighton and Hove Albion", "Brighton"), ("Wolverhampton Wanderers FC", "Wolverhampton Wanderers", "Wolves"),
    ("West Bromwich Albion FC", "West Brom"), ("Queens Park Rangers FC", "Queens Park Rangers", "QPR"), ("Tottenham Hotspur FC", "Tottenham"),
    ("Leeds United FC", "Leeds United", "Leeds"), ("Sheffield Wednesday FC", "Sheffield Wednesday"), ("Preston North End FC", "Preston North End", "Preston"),
    # Bundesliga
    ("FC Bayern München", "Bayern Munich"), ("Borussia Mönchengladbach", "Borussia Monchengladbach"), ("1. FC Köln", "FC Cologne", "FC Koln"),
    ("1. FSV Mainz 05", "Mainz 05", "FSV Mainz 05"), ("TSG 1899 Hoffenheim", "TSG Hoffenheim", "Hoffenheim"), ("FC St. Pauli 1910", "St. Pauli", "FC St. Pauli"),
    ("1. FC Union Berlin", "Union Berlin"), ("SV Werder Bremen", "Werder Bremen"), ("1. FC Heidenheim 1846", "1. FC Heidenheim", "Heidenheim"),
    # Serie A
    ("FC Internazionale Milano", "Inter Milan", "Inter"), ("AC Milan", "Milan"), ("Hellas Verona FC", "Hellas Verona", "Verona"),
    ("US Sassuolo Calcio", "Sassuolo"), ("Bologna FC 1909", "Bologna"), ("Parma Calcio 1913", "Parma"), ("Como 1907", "Como"),
    # Ligue 1
    ("ES Troyes AC", "Troyes", "Estac Troyes"), ("Paris Saint-Germain FC", "Paris Saint-Germain", "Paris Saint Germain", "PSG"), ("Olympique de Marseille", "Marseille"),
    ("Olympique Lyonnais", "Lyon"), ("AS Monaco FC", "Monaco"), ("Stade Rennais FC 1901", "Rennes", "Stade Rennais"), ("Racing Club de Lens", "Lens", "RC Lens"),
    ("Lille OSC", "LOSC Lille", "Lille"), ("OGC Nice", "Nice"), ("RC Strasbourg Alsace", "Strasbourg"), ("Stade Brestois 29", "Brest"),
    ("Le Havre AC", "Le Havre"), ("AJ Auxerre", "Auxerre"), ("Angers SCO", "Angers"),
    # Eredivisie, Primeira Liga
    ("AFC Ajax", "Ajax"), ("PSV", "PSV Eindhoven"), ("Feyenoord Rotterdam", "Feyenoord"), ("FC Twente '65", "FC Twente", "Twente", "FC Twente Enschede"), ("NEC Nijmegen", "NEC"),
    ("sc Heerenveen", "Heerenveen"), ("Sporting Clube de Portugal", "Sporting CP", "Sporting Lisbon"), ("SL Benfica", "Sport Lisboa e Benfica", "Benfica"),
    ("Vitória SC", "Vitoria Guimaraes", "Vitória Guimarães"), ("SC Braga", "Braga", "Sporting Braga"),
    ("Excelsior", "SBV Excelsior"), ("SC Cambuur", "SC Cambuur-Leeuwarden", "Cambuur"), ("SC Telstar", "Telstar 1963", "Telstar"),
    ("PEC Zwolle", "FC Zwolle", "Zwolle"), ("Willem II", "Willem II Tilburg"), ("AZ Alkmaar", "AZ"), ("FC Groningen", "Groningen"),
    ("Sparta Rotterdam", "Sparta"), ("Go Ahead Eagles", "GA Eagles"),
    # European cups
    ("Club Brugge KV", "Club Brugge"), ("FK Bodø/Glimt", "Bodo/Glimt", "FK Bodo/Glimt"), ("PAE Olympiakos SFP", "Olympiacos", "Olympiakos Piraeus"),
    ("FC København", "FC Copenhagen"), ("FK Qarabağ", "Qarabag"), ("Royale Union Saint-Gilloise", "Union Saint-Gilloise", "Union St. Gilloise"),
    ("SK Slavia Praha", "Slavia Prague"),
    # API-Football spellings (apif-audit, 18 Nov): API-Football name first, then the database name. Exact groups only, no fuzzy matching.
    ("Ipswich", "Ipswich Town FC"), ("Coventry", "Coventry City FC"), ("Newcastle", "Newcastle United FC"),
    ("Racing Santander", "Real Racing Club de Santander"),
    ("St. Truiden", "Sint Truiden"), ("Antwerp", "Royal Antwerp"), ("OH Leuven", "Leuven"), ("Lommel United", "Lommel SK"),
    ("Rizespor", "Çaykur Rizespor"), ("Erzurumspor FK", "Erzurum BB"), ("Konyaspor", "Torku Konyaspor"),
    ("Atromitos", "Atromitos Athens"), ("OFI", "OFI Crete"), ("Aris Thessalonikis", "Aris Thessaloniki"),
    ("Aarhus", "AGF Aarhus"), ("Odense", "OB Odense BK"), ("AIK Stockholm", "AIK"), ("Sirius", "IK Sirius"),
    ("Halmstad", "Halmstads BK"), ("Ham-Kam", "HamKam"), ("Start", "IK Start"), ("KFUM Oslo", "KFUM"),
    ("Derby", "Derby County FC"), ("Charlton", "Charlton Athletic FC"), ("Sheffield Utd", "Sheffield United FC"),
    ("Bolton", "Bolton Wanderers FC"), ("Birmingham", "Birmingham City FC"), ("Swansea", "Swansea City AFC"),
    ("Lincoln", "Lincoln City FC"), ("Blackburn", "Blackburn Rovers FC"), ("Norwich", "Norwich City FC"),
    ("West Ham", "West Ham United FC"), ("Sabah FA", "Sabah FK"),
    # second apif-audit round (18 Nov): AF name first, then the database name
    ("Cardiff", "Cardiff City FC"), ("Cercle Brugge", "Cercle Brugge KSV"), ("KVC Westerlo", "Westerlo"),
    ("Gençlerbirliği S.K.", "Genclerbirligi SK"), ("Gaziantep FK", "Gazişehir Gaziantep"), ("Panetolikos", "Panetolikos Agrinio"),
    ("Volos NFC", "Volos FC"), ("PAOK", "PAOK Thessaloniki"), ("Kifisia", "AE Kifisia FC"),
    ("LASK", "LASK Linz"), ("AEK Athens", "PAE AEK", "AEK Athens FC"), ("BSC Young Boys", "Young Boys"), ("FK Crvena Zvezda", "Red Star Belgrade"),
    ("Ferencvárosi TC", "Ferencvaros"), ("FC Red Bull Salzburg", "Red Bull Salzburg"), ("FC Shakhtar Donetsk", "Shakhtar Donetsk"), ("FC Barcelona", "Barcelona"), ("Real Madrid CF", "Real Madrid"),
]

_CANON = {}
for _i, _g in enumerate(GROUPS):
    for _n in _g:
        _CANON.setdefault(normalize(_n), _i)


def canon(name):
    n = normalize(name or "")
    return ("g%d" % _CANON[n]) if n in _CANON else n


def alias_match(a, b):
    """True when both names are in the same alias group (and are not simply equal)."""
    ca, cb = canon(a), canon(b)
    return bool(ca) and ca == cb and ca.startswith("g")


def same(a, b):
    """identity.same_name, or an explicit alias."""
    return identity.same_name(a, b) or alias_match(a, b)
