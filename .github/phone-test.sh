#!/usr/bin/env bash
# 가상 안드로이드 폰에서 덮어 설치 시험. 인터넷을 끊고 해서 실제 주문 서버에는 절대 접속하지 않음
# 쓰기: phone-test.sh <안드로이드 API 번호>   (필요한 파일: old.apk=지금 쓰는 판, mid.apk=새 서명 시험판, new.apk=방금 만든 판, bad.apk=엉뚱한 서명)
set -uo pipefail
API="$1"; P=com.joassam.floating; OUT=out; mkdir -p $OUT; FAIL=0
ADB="$(type -P adb)"; adb(){ timeout 90 "$ADB" "$@" </dev/null || { local c=$?; [ $c = 124 ] && echo "90초 넘게 답 없음: adb $*" >&2; return $c; }; }
ok(){ echo "RESULT API$API OK   $*"; }
no(){ echo "RESULT API$API FAIL $*"; FAIL=1; }
has(){ local o; o="$(cat)"; [[ "$o" == *"$1"* ]]; } # 끝까지 다 읽고 찾기 (grep -q는 먼저 끝나서 거짓 실패가 남)
sh_(){ adb shell "$@" | tr -d '\r'; }
code(){ sh_ dumpsys package $P | grep -m1 -oP 'versionCode=\K\d+'; }
shot(){ adb exec-out screencap -p > "$OUT/api$API-$1.png"; }
offline(){ adb shell svc wifi disable; adb shell svc data disable; sleep 5
  adb root >/dev/null; sleep 3; adb wait-for-device
  local n; n="$(sh_ dumpsys connectivity | grep -m1 'Active default network')"; echo "인터넷 상태: $n"
  if [[ "$n" != *none* ]]; then adb shell "iptables -I OUTPUT -o lo -j ACCEPT; iptables -A OUTPUT ! -o lo -p tcp --dport 443 -j REJECT; iptables -A OUTPUT ! -o lo -p tcp --dport 80 -j REJECT; ip6tables -A OUTPUT ! -o lo -p tcp -j REJECT"; echo "방화벽으로 막음: $(sh_ iptables -S OUTPUT | grep -c REJECT)"; fi; }
crashed(){ sh_ logcat -b crash -d -t 200 | grep -A18 "Process: $P\|>>> $P" | head -40; }
setup_old(){
  adb uninstall $P >/dev/null 2>&1
  adb install "$1" >/dev/null || { no "기존 앱 설치"; return; }
  adb shell pm grant $P android.permission.READ_CONTACTS
  adb shell pm grant $P android.permission.RECORD_AUDIO
  adb shell appops set $P SYSTEM_ALERT_WINDOW allow
  adb shell appops set $P REQUEST_INSTALL_PACKAGES allow
  echo "<?xml version='1.0' encoding='utf-8' standalone='yes' ?><map><string name=\"test_mark\">keep-me</string></map>" > mark.xml
  put mark.xml shared_prefs/joassam_floating.xml
}
put(){ adb push "$1" /data/local/tmp/x >/dev/null; adb shell "cat /data/local/tmp/x | run-as $P sh -c 'mkdir -p shared_prefs cache; cat > $2'"; }
wait_code(){ for _ in $(seq 25); do [ "$(code)" = "$1" ] && return 0; sleep 2; done; return 1; }
kept(){ # 설정·허용이 그대로인지
  sh_ run-as $P cat shared_prefs/joassam_floating.xml | has keep-me && ok "$1: 앱 설정 그대로" || no "$1: 앱 설정 사라짐"
  sh_ dumpsys package $P | has 'READ_CONTACTS: granted=true' && ok "$1: 연락처 허용 그대로" || no "$1: 연락처 허용 풀림"
  sh_ appops get $P SYSTEM_ALERT_WINDOW | has allow && ok "$1: 플로팅 버튼 허용 그대로" || no "$1: 플로팅 버튼 허용 풀림"
}
opens(){ adb logcat -b crash -c 2>/dev/null; adb shell am start -n $P/.MainActivity >/dev/null; sleep 7
  local c w; c="$(crashed)"; w="$(sh_ dumpsys window | grep -m1 mCurrentFocus)"
  if [ -n "$(sh_ pidof $P)" ] && [ -z "$c" ] && [[ "$w" == *MainActivity* ]]; then ok "$1: 앱 열림"; else no "$1: 앱이 안 열림 ($w)"; echo "$c"; fi
  shot "$1"; adb shell input keyevent HOME; sleep 1; }
tap_install(){ # 설치 확인 창의 '설치/업데이트' 누르기
  for _ in $(seq 12); do
    adb shell uiautomator dump /data/local/tmp/u.xml >/dev/null 2>&1
    b=$(sh_ cat /data/local/tmp/u.xml | grep -oP '<node[^>]*text="(?i:install|update)"[^>]*bounds="\K[^"]+' | tail -1)
    if [ -n "$b" ]; then shot "$1"; read -r x1 y1 x2 y2 <<<"$(echo "$b" | tr '][,' '   ')"; adb shell input tap $(((x1+x2)/2)) $(((y1+y2)/2)); return 0; fi
    sleep 2; done; return 1; }
self_update(){ # 앱 안의 자동 업데이트로 올리기: $1=받아 둔 파일 $2=버전 $3=이름
  adb shell am force-stop $P
  put "$1" cache/update.apk
  printf "<?xml version='1.0' encoding='utf-8' standalone='yes' ?><map><long name=\"ready_code\" value=\"%s\" /><string name=\"seen_tag\">build-34</string></map>" "$2" > upd.xml
  put upd.xml shared_prefs/joassam_updater.xml
  if [ "$API" -ge 31 ]; then
    adb shell input keyevent HOME; adb root >/dev/null; sleep 3; adb wait-for-device
    adb shell am broadcast -f 0x20 -n $P/.DeliveryReceiver -a com.joassam.floating.UPDATE >/dev/null
  else
    adb shell am start -n $P/.MainActivity >/dev/null; tap_install "$3" || no "$3: 설치 확인 창이 안 뜸"
  fi
  if wait_code "$2"; then ok "$3: 앱이 스스로 $2 로 업데이트됨"; else no "$3: 업데이트 안 됨 (지금 $(code))"; adb logcat -d | grep -iE 'PackageInstaller|INSTALL_FAILED' | tail -15; crashed; adb shell dumpsys notification --noredact | grep -A2 'android.title' | head; shot "$3-fail"; fi
}
offline
NEW=$(cat new.code); MID=$(cat mid.code); OLD=$(cat old.code)
echo "== 1. 엉뚱한 서명은 거절되는지"
setup_old old.apk
r=$(adb install -r bad.apk 2>&1); [[ "$r" == *INSTALL_FAILED_UPDATE_INCOMPATIBLE* ]] && ok "엉뚱한 서명은 거절됨" || no "엉뚱한 서명 결과: $r"
echo "== 2. 지금 앱($OLD)이 새 서명 판($NEW)으로 스스로 업데이트 (직원 폰에서 일어날 일)"
setup_old old.apk; self_update new.apk "$NEW" "d-old-to-new"; kept "d-new"; opens "d-new"
echo "== 3. 지금 앱($OLD)에 새 판($MID)을 손으로 덮어 설치"
setup_old old.apk; opens "a-old"
r=$(adb install -r mid.apk 2>&1); [[ "$r" == *Success* ]] && ok "덮어 설치 $OLD -> $MID" || no "덮어 설치: $r"
[ "$(code)" = "$MID" ] || no "버전이 $(code)"
kept "b-mid"; opens "b-mid"
echo "== 4. 새 서명 앱($MID)이 다음 판($NEW)으로 스스로 업데이트"
sleep 40 # 안드로이드 13+는 같은 앱을 30초 안에 또 조용히 바꾸면 확인 창을 띄움
self_update new.apk "$NEW" "c-mid-to-new"; kept "c-new"; opens "c-new"
echo "RESULT API$API 끝: $([ $FAIL = 0 ] && echo 모두통과 || echo 실패있음)"
exit $FAIL
