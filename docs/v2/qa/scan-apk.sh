#!/bin/bash
# Usage: scan-apk.sh path/to/app.apk      Exit 0 = clean, 1 = finding, 2 = scanner broken.
set -u
APK="$1"; W=$(mktemp -d); trap 'rm -rf "$W"' EXIT
unzip -q -o "$APK" -d "$W/x" || exit 2
# Every file, as 8-bit strings and as 16-bit little-endian strings (binary XML and resources.arsc use both).
find "$W/x" -type f -print0 | while IFS= read -r -d '' f; do
  strings -a -n 6 "$f"; strings -a -n 6 -el "$f"
done > "$W/strings.txt"
FORMATS='sk-ant-[A-Za-z0-9_-]{10,}|sbp_[a-f0-9]{30,}|sb_secret_[A-Za-z0-9_-]{10,}|service_role|AKIA[0-9A-Z]{16}|gh[pousr]_[A-Za-z0-9]{30,}|github_pat_[A-Za-z0-9_]{20,}|-----BEGIN [A-Z ]*PRIVATE KEY'
NAMES='x-apisports-key|X-Auth-Token|x-api-key|anthropic-version|apiKey=|key_anthropic|key_api_football|key_odds_api|key_football_data'
HOSTS='api\.anthropic\.com|api-sports\.io|the-odds-api\.com|api\.football-data\.org'
fail=0
count() { grep -cE "$1" "$W/strings.txt"; }
for label in FORMATS NAMES HOSTS; do
  n=$(count "${!label}"); echo "$label: $n match(es)"
  if [ "$n" -gt 0 ]; then fail=1; grep -oE "${!label}" "$W/strings.txt" | cut -c1-12 | sort | uniq -c; fi
done
# JWTs: the public (anon) key is allowed; a service_role one is not. Decode the payload, print the role only.
grep -oE 'eyJ[A-Za-z0-9_-]{10,}\.eyJ[A-Za-z0-9_-]{10,}' "$W/strings.txt" | sort -u | while read -r t; do
  p=$(echo "$t" | cut -d. -f2 | tr '_-' '/+'); while [ $(( ${#p} % 4 )) -ne 0 ]; do p="$p="; done
  role=$(echo "$p" | base64 -d 2>/dev/null | grep -oE '"role" *: *"[a-z_]+"')
  echo "JWT found, $role"; case "$role" in *anon*) ;; *) echo "JWT is not the anon key"; exit 1;; esac
done || fail=1
[ $fail -eq 0 ] && echo "RESULT: clean" || echo "RESULT: FINDINGS"
exit $fail
