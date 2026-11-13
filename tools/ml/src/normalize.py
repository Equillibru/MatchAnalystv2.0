"""Team-name normalisation and fuzzy matching.

This is the reference spec; kotlin/MlTeamResolver.kt implements exactly the same steps.

normalize(name):
  1. replace special letters via SPECIAL map (ß->ss, ø->o, æ->ae, œ->oe, ı->i, ł->l, đ/ð->d, þ->th),
     and delete apostrophes (' ’ ` ´)
  2. lowercase (locale-independent)
  3. Unicode NFD decomposition, then delete all non-spacing marks (category Mn)
  4. '&' -> ' and '
  5. every char not in [a-z0-9] -> ' '
  6. split on whitespace; drop tokens that are in STOP or are purely numeric
  7. join with single spaces; if the result is empty, return the step-6 tokens joined *without*
     dropping (so "1. FC" style names never vanish)

tokenSimilarity(a, b) for normalised strings:
  tokens equal, or (both len >= 3 and one is a prefix of the other) count as a match.
  greedy: for each token of the shorter list (ties: a), find first unused matching token in the other.
  score = matches / max(len(ta), len(tb)).  (0 if either is empty)
"""
import unicodedata

SPECIAL = {
    "ß": "ss", "ø": "o", "Ø": "o", "æ": "ae", "Æ": "ae", "œ": "oe", "Œ": "oe",
    "ı": "i", "ł": "l", "Ł": "l", "đ": "d", "Đ": "d", "ð": "d", "Ð": "d", "þ": "th", "Þ": "th",
    "'": "", "’": "", "`": "", "´": "",
}

STOP = {
    "fc", "cf", "afc", "cfc", "sc", "ac", "as", "ss", "ssc", "sv", "fk", "sk", "bk", "kv", "krc",
    "rc", "cd", "ud", "sd", "rcd", "ca", "club", "de", "calcio", "sad", "sa", "fsv", "tsv", "vfb",
    "vfl", "tsg", "bc", "acf", "us", "pae", "gnk", "hnk", "nk", "rsc", "kaa", "jk", "if", "ff",
    "bv", "sco", "osc", "ogc", "aj", "sm", "the", "cp",
}


def normalize(name: str) -> str:
    s = "".join(SPECIAL.get(ch, ch) for ch in name)
    s = s.lower()
    s = unicodedata.normalize("NFD", s)
    s = "".join(ch for ch in s if unicodedata.category(ch) != "Mn")
    s = s.replace("&", " and ")
    s = "".join(ch if ("a" <= ch <= "z" or "0" <= ch <= "9") else " " for ch in s)
    toks = s.split()
    kept = [t for t in toks if t not in STOP and not t.isdigit()]
    if not kept:
        return " ".join(toks)
    return " ".join(kept)


def _tok_match(x: str, y: str) -> bool:
    if x == y:
        return True
    if len(x) >= 3 and len(y) >= 3 and (x.startswith(y) or y.startswith(x)):
        return True
    return False


def token_similarity(a: str, b: str) -> float:
    ta = a.split()
    tb = b.split()
    if not ta or not tb:
        return 0.0
    if len(tb) < len(ta):
        short, long_ = tb, ta
    else:
        short, long_ = ta, tb
    used = [False] * len(long_)
    m = 0
    for t in short:
        for j in range(len(long_)):
            if not used[j] and _tok_match(t, long_[j]):
                used[j] = True
                m += 1
                break
    return m / max(len(ta), len(tb))
