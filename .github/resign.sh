#!/usr/bin/env bash
# 만든 앱 파일에 새 서명을 입힘. 비밀값: SIGN_KS_B64(서명 파일을 글자로 바꾼 것), SIGN_KS_PW(그 비밀번호). 값은 화면에 찍지 않음
set -euo pipefail
APK="$1"
if [ -z "${SIGN_KS_B64:-}" ]; then echo "새 서명이 아직 없어서 지금 서명을 그대로 씁니다"; exit 0; fi
if [ -z "${SIGN_KS_PW:-}" ]; then echo "SIGN_KS_PW 비밀값이 없어요"; exit 1; fi
BT="${BUILD_TOOLS:-$ANDROID_HOME/build-tools/$(ls "$ANDROID_HOME/build-tools" | sort -V | tail -1)}"
TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT
echo "$SIGN_KS_B64" | base64 -d > "$TMP/new.ks"
export OLD_PW="$(grep -m1 -oP 'storePassword\s*=\s*"\K[^"]+' app/build.gradle.kts)" SIGN_KS_PW
OLD=(--ks app/debug.keystore --ks-key-alias androiddebugkey --ks-pass env:OLD_PW --key-pass env:OLD_PW)
NEW=(--ks "$TMP/new.ks" --ks-key-alias joassam --ks-pass env:SIGN_KS_PW --key-pass env:SIGN_KS_PW)
"$BT/apksigner" rotate --out "$TMP/lineage" --old-signer "${OLD[@]}" --new-signer "${NEW[@]}"
"$BT/apksigner" sign --lineage "$TMP/lineage" --rotation-min-sdk-version 28 --min-sdk-version 26 "${OLD[@]}" --next-signer "${NEW[@]}" "$APK"
# 확인: 안드로이드 9 이상에서는 새 서명, 8에서는 옛 서명으로 보여야 함
digest() { "$BT/apksigner" verify --min-sdk-version "$1" --max-sdk-version "$1" --print-certs "$APK" | grep -m1 'certificate SHA-256'; }
A="$(digest 26)"; B="$(digest 28)"; C="$(digest 33)"
if [ "$A" = "$B" ] || [ "$B" != "$C" ]; then echo "새 서명이 제대로 안 들어갔어요"; exit 1; fi
echo "새 서명으로 바꿨어요"
