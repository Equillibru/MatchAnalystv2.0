"""HTTP helper with secret redaction, time helpers. No third-party packages."""
import datetime as dt
import json
import re
import time
import urllib.error
import urllib.request

EPOCH = dt.date(1970, 1, 1)


class Secrets:
    """Holds secret values so that nothing printed or raised can contain them."""

    def __init__(self, values=()):
        self.values = [v for v in values if v and len(v) >= 6]

    def add(self, v):
        if v and len(v) >= 6:
            self.values.append(v)

    def redact(self, text):
        t = str(text)
        for v in self.values:
            t = t.replace(v, "***")
        return re.sub(r"(apiKey=)[^&\s]+", r"\1***", t)


SECRETS = Secrets()


def log(msg):
    print(SECRETS.redact(msg), flush=True)


def real_get(url, headers=None, timeout=30):
    """-> (status, lower-cased headers dict, body text). Never raises for HTTP errors."""
    req = urllib.request.Request(url, headers=headers or {}, method="GET")
    try:
        with urllib.request.urlopen(req, timeout=timeout) as r:
            return r.status, {k.lower(): v for k, v in r.headers.items()}, r.read().decode("utf-8", "replace")
    except urllib.error.HTTPError as e:
        return e.code, {k.lower(): v for k, v in e.headers.items()}, e.read().decode("utf-8", "replace")
    except Exception as e:  # network error: report without the URL (it may hold a key)
        return 0, {}, "network error: %s" % type(e).__name__


def real_send(method, url, headers, body, timeout=30):
    data = None if body is None else json.dumps(body).encode("utf-8")
    h = dict(headers)
    if data is not None:
        h["Content-Type"] = "application/json"
    req = urllib.request.Request(url, data=data, headers=h, method=method)
    try:
        with urllib.request.urlopen(req, timeout=timeout) as r:
            return r.status, r.read().decode("utf-8", "replace")
    except urllib.error.HTTPError as e:
        return e.code, e.read().decode("utf-8", "replace")
    except Exception as e:
        return 0, "network error: %s" % type(e).__name__


def parse_iso(s):
    """ISO 8601 with Z or offset -> aware UTC datetime."""
    return dt.datetime.fromisoformat(s.replace("Z", "+00:00")).astimezone(dt.timezone.utc)


def iso(d):
    return d.astimezone(dt.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")


def eday(d):
    return (d.astimezone(dt.timezone.utc).date() - EPOCH).days


def now_utc():
    return dt.datetime.now(dt.timezone.utc)


def sleep(sec):
    time.sleep(sec)
