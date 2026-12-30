#!/bin/zsh
# Installs or removes the built APK on the projector over network ADB.
#   ./install-mac.sh <projector-ip> [--uninstall]
set -euo pipefail
cd "${0:A:h}"

die() { print -u2 -- "$1"; exit 1; }

IP=${1:-}
[[ -n $IP && ( -z ${2:-} || ${2:-} == --uninstall ) ]] || die "Usage: ./install-mac.sh <projector-ip> [--uninstall]"
command -v adb >/dev/null || die "adb not found. Install it with: brew install android-platform-tools"

PKG=com.xgimi.dynamicengine
HOTKEY=$PKG/$PKG.RemoteHotkeyService
HOTKEY_SHORT=$PKG/.RemoteHotkeyService
DEV=$IP:5555

adb connect "$DEV" >/dev/null || true
[[ "$(adb -s "$DEV" get-state 2>/dev/null || true)" == device ]] \
  || die "No ADB connection to $DEV. Is Network ADB enabled on the projector?"

# Writes the accessibility list without our hotkey service, plus the argument if given.
set_accessibility() {
  local cur entry
  local -a keep
  cur=$(adb -s "$DEV" shell settings get secure enabled_accessibility_services | tr -d '[:space:]')
  for entry in ${(s.:.)cur}; do
    [[ $entry == null || $entry == $HOTKEY || $entry == $HOTKEY_SHORT ]] || keep+=$entry
  done
  [[ -n ${1:-} ]] && keep+=$1
  if (( ${#keep} )); then
    adb -s "$DEV" shell "settings put secure enabled_accessibility_services '${(j.:.)keep}'"
  else
    adb -s "$DEV" shell settings delete secure enabled_accessibility_services >/dev/null
  fi
}

# Laser, LUT, DBLE and tone mapping can only be given back by the app itself. Ask it over the web remote.
restore_projector() {
  local url=http://$IP:8787 jar code pin report
  jar=$(mktemp)
  trap "rm -f '$jar'" EXIT
  for _ in {1..10}; do
    code=$(curl -s -m 5 -o /dev/null -w '%{http_code}' "$url/api/status" || true)
    [[ $code == 000 ]] || break
    sleep 1
  done
  if [[ $code == 401 ]]; then
    read -rs "pin?Web remote PIN: "; print
    curl -sf -m 5 -c "$jar" -H 'Content-Type: application/json' -d "{\"pin\":\"$pin\"}" "$url/api/login" >/dev/null \
      || die "The web remote refused the PIN. Nothing was uninstalled."
  fi
  report=$(curl -s -m 20 -b "$jar" -H 'Content-Type: application/json' -d '{"uninstall":false}' "$url/api/remove" || true)
  print -r -- "${report:-No answer from $url}"
  [[ $report == *'"complete":true'* ]]
}

if [[ ${2:-} == --uninstall ]]; then
  [[ "$(adb -s "$DEV" shell pm path $PKG)" == package:* ]] || die "$PKG is not installed."
  adb -s "$DEV" shell am start -n $PKG/.MainActivity >/dev/null   # The app holds the original values, so it has to run
  restore_projector || die "The projector is not fully restored, so nothing was uninstalled. The line above names the part.
Open http://$IP:8787, Einstellungen, \"App entfernen\": it explains what to do. If the page does not open,
turn on the Web Remote in the app on the projector."
  set_accessibility
  adb -s "$DEV" uninstall $PKG
  print "Laser, LUT, DBLE and tone mapping are as before the app. Now turn off Network ADB on the projector."
  exit 0
fi

V=$(sed -n 's/.*versionName="\([^"]*\)".*/\1/p' AndroidManifest.xml)
APK=build/XgimiDynamicEngine-v$V.apk
[[ -f $APK ]] || die "$APK is missing. Run ./build.sh first."

if ! out=$(adb -s "$DEV" install -r "$APK" 2>&1); then
  [[ $out == *INSTALL_FAILED_UPDATE_INCOMPATIBLE* ]] \
    && die "A copy signed with another key is installed. Nothing was changed.
Turn its engine off, uninstall it on the projector, then run this again. Its settings will be lost."
  die "$out"
fi
print -- "$out"

for op in SYSTEM_ALERT_WINDOW ACCESS_RESTRICTED_SETTINGS; do
  adb -s "$DEV" shell appops set $PKG $op allow || print -u2 "Could not grant $op"
  adb -s "$DEV" shell appops set --uid $PKG $op allow || print -u2 "Could not grant $op for the uid"
done
set_accessibility $HOTKEY
adb -s "$DEV" shell settings put secure accessibility_enabled 1
adb -s "$DEV" shell am start -n $PKG/.MainActivity >/dev/null
print "Installed $V. Open http://$IP:8787 on your phone. Now turn off Network ADB on the projector."
