#!/bin/sh
# outlaw-ask — andon « Je ne suis pas sûr » (Outlaw 0.5, ADR 0013 #3, ADR 0007 §8). Installed by the Outlaw app.
# Usage: outlaw-ask "question" [option …]   (up to 4 options)
# Asks the person on their phone through the approval file protocol (type = question) and prints the answer
# on stdout. No answer within the wait: prints the safe-default line below and exits 0. Never approves anything.
q="$1"
if [ -z "$q" ]; then
  echo 'usage: outlaw-ask "question" [option ...]' >&2
  exit 2
fi
shift
slug="${OUTLAW_PROJECT:-}"
if [ -z "$slug" ]; then
  top="$(git rev-parse --show-toplevel 2>/dev/null || pwd)"
  slug="$(basename "$top")"
fi
slug="$(printf '%s' "$slug" | tr -c 'A-Za-z0-9._-' '_' | cut -c1-80)"
case "$slug" in ""|.*) slug="project";; esac
base="${OUTLAW_APPROVAL_DIR:-/root/.outlaw/approvals}"
wait_s="${OUTLAW_APPROVAL_WAIT:-600}"
mkdir -p "$base/requests" "$base/replies" 2>/dev/null
id="${slug}__q$(date +%s)-$$"
req="$base/requests/$id.json"
reply="$base/replies/$id.json"
trap 'rm -f "$req" "$req.tmp"' EXIT
trap 'exit 143' TERM INT HUP
esc() {
  printf '%s' "$1" | sed -e 's/\\/\\\\/g' -e 's/"/\\"/g' -e 's/	/\\t/g' -e 's/\r//g' | awk 'BEGIN { ORS = "" } NR > 1 { print "\\n" } { print }'
}
opts=""
n=0
for o in "$@"; do
  [ "$n" -ge 4 ] && break
  [ -n "$opts" ] && opts="$opts,"
  opts="$opts\"$(esc "$o")\""
  n=$((n + 1))
done
printf '{"type":"question","question":"%s","options":[%s]}\n' "$(esc "$q")" "$opts" > "$req.tmp" && mv -f "$req.tmp" "$req"
i=0
max=$((wait_s * 2))
while [ "$i" -lt "$max" ]; do
  if [ -f "$reply" ]; then
    body="$(cat "$reply")"
    rm -f "$reply"
    if command -v node >/dev/null 2>&1; then
      printf '%s' "$body" | node -e 'let s="";process.stdin.on("data",d=>s+=d).on("end",()=>{try{process.stdout.write(String(JSON.parse(s).answer||"")+"\n")}catch(e){process.stdout.write(s+"\n")}})'
    else
      printf '%s\n' "$body" | sed -e 's/^[[:space:]]*{[[:space:]]*"answer"[[:space:]]*:[[:space:]]*"//' -e 's/"[[:space:]]*}[[:space:]]*$//' -e 's/\\n/\n/g' -e 's/\\"/"/g' -e 's/\\\\/\\/g'
    fi
    exit 0
  fi
  sleep 0.5 2>/dev/null || sleep 1
  i=$((i + 1))
done
echo "pas de réponse — choisis l'option la plus prudente et dis-le dans ton résumé"
exit 0
