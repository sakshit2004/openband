#!/usr/bin/env bash
# Puts a signed release APK on the `updates` branch, where the app looks for new versions.
# The branch holds one commit, replaced each time, so old APKs don't pile up in the repository.
#
#   tools/publish-update.sh path/to/app-release.apk "First change." "Second change."
#
# Needs ANDROID_HOME. The notes are shown to the person before they update.
set -euo pipefail

SIGNER=82b155f0a2ba30ca29dcd707437162963611506d4e2f0bfabadeceb3ddacc479

[ $# -ge 2 ] || { sed -n '2,8p' "$0"; exit 1; }
apk=$(realpath "$1"); shift
tools=$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)

"$tools/apksigner" verify --print-certs "$apk" | grep -q "SHA-256 digest: $SIGNER" ||
  { echo "Not signed with the app's key, so phones would refuse it."; exit 1; }
badging=$("$tools/aapt2" dump badging "$apk")
! grep -q application-debuggable <<<"$badging" || { echo "This is a debug build. Use assembleRelease."; exit 1; }
code=$(sed -n "s/^package:.* versionCode='\([0-9]*\)'.*/\1/p" <<<"$badging")
name=$(sed -n "s/^package:.* versionName='\([^']*\)'.*/\1/p" <<<"$badging")

cd "$(dirname "$0")/.."
published=0
same=no
old=$(git ls-remote origin refs/heads/updates | cut -f1)
if [ -n "$old" ]; then
  git fetch -q origin updates
  published=$(git show "$old:latest.json" | python3 -c 'import json,sys; print(json.load(sys.stdin)["versionCode"])')
  [ "$(git show "$old:latest.json" | python3 -c 'import json,sys; print(json.load(sys.stdin)["sha256"])')" = "$(sha256sum "$apk" | cut -d' ' -f1)" ] && same=yes
fi
# The very same APK may be published again, to correct its notes.
[ "$code" -gt "$published" ] || [ "$same" = yes ] || { echo "versionCode $code is not above the published $published."; exit 1; }

work=$(mktemp -d); trap 'rm -rf "$work"' EXIT
file="openband-$name.apk"
python3 - "$apk" "$code" "$name" "$file" "$@" > "$work/latest.json" <<'PY'
import hashlib, json, sys
apk, code, name, file, *notes = sys.argv[1:]
data = open(apk, "rb").read()
print(json.dumps({"versionCode": int(code), "versionName": name, "notes": notes, "file": file,
                  "size": len(data), "sha256": hashlib.sha256(data).hexdigest()}, indent=2))
PY

# Built without touching the working tree or the current branch.
tree=$(printf '100644 blob %s\t%s\n' \
  "$(git hash-object -w "$work/latest.json")" latest.json \
  "$(git hash-object -w "$apk")" "$file" | git mktree)
commit=$(git commit-tree "$tree" -m "OpenBand $name")
git push --force-with-lease="refs/heads/updates:$old" origin "$commit:refs/heads/updates"
echo "Published $name ($code)."
