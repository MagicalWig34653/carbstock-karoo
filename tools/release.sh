#!/bin/bash
# Builds build/release/{carbstock.apk,manifest.json,SHA256SUMS}, on the Mac and in the release workflow alike.
#   tools/release.sh build            unsigned APK, no secret needed
#   tools/release.sh sign ["notes"]   signs it; key from $CARBSTOCK_SIGNING_KEY (Actions secret) or the Mac keychain
# The file names never change: the update check always asks for releases/latest/download/manifest.json.
set -euo pipefail
cd "$(dirname "$0")/.."
repo=https://github.com/MagicalWig34653/carbstock-karoo
unsigned=app/build/outputs/apk/release/app-release-unsigned.apk
cert=tools/release-cert.pem
out=build/release

build() { ./gradlew :app:assembleRelease "-Pcarbstock.manifestUrl=$repo/releases/latest/download/manifest.json"; }

key() {
  if [ -n "${CARBSTOCK_SIGNING_KEY:-}" ]; then printf %s "$CARBSTOCK_SIGNING_KEY"; else security find-generic-password -s carbstock-karoo-release-key -w; fi | base64 -d
}

sign() {
  local sdk tools version code
  sdk="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
  tools=$(ls -d "$sdk"/build-tools/3[5-9].*[0-9] | sort -V | tail -1)
  mkdir -p "$out"
  rm -f "$out"/carbstock.apk "$out"/manifest.json "$out"/SHA256SUMS
  "$tools/zipalign" -p 4 "$unsigned" "$out/carbstock.apk"
  "$tools/apksigner" sign --key <(key) --cert "$cert" --v4-signing-enabled false "$out/carbstock.apk"
  # an APK signed with another key could never be installed as an update
  local want got
  want=$(openssl x509 -in "$cert" -noout -fingerprint -sha256 | cut -d= -f2 | tr -d : | tr A-F a-f)
  got=$("$tools/apksigner" verify --print-certs "$out/carbstock.apk" | sed -n 's/.*certificate SHA-256 digest: //p')
  [ "$want" = "$got" ] || { echo "Signed with the wrong key: $got" >&2; exit 1; }
  read -r version code < <("$tools/aapt2" dump badging "$out/carbstock.apk" |
    sed -n "s/^package: name='de.linolaske.carbstock.karoo' versionCode='\([0-9]*\)' versionName='\([^']*\)'.*/\2 \1/p")
  python3 -I - "$version" "$code" "$repo/releases/download/v$version/carbstock.apk" "${1:-}" >"$out/manifest.json" <<'PY'
import json, sys
version, code, url, notes = sys.argv[1:]
print(json.dumps({"label": "CarbStock", "packageName": "de.linolaske.carbstock.karoo", "latestApkUrl": url, "latestVersion": version,
                  "latestVersionCode": int(code), "releaseNotes": notes}, ensure_ascii=False, indent=2))
PY
  (cd "$out" && shasum -a 256 carbstock.apk manifest.json | tee SHA256SUMS)
}

case "${1:-}" in build) build ;; sign) sign "${2:-}" ;; *) sed -n '2,5p' "$0"; exit 2 ;; esac
