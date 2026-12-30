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

# Only the running service can give laser and LUT back, and adb may not stop it: ask it over the web remote.
engine_off() {
  local url=http://$IP:8787 jar pin status_json
  jar=$(mktemp)
  trap "rm -f '$jar'" EXIT
  if [[ $(curl -s -m 5 -o /dev/null -w '%{http_code}' "$url/api/status" || true) == 401 ]]; then
    read -rs "pin?Web remote PIN: "; print
    curl -sf -m 5 -c "$jar" -H 'Content-Type: application/json' -d "{\"pin\":\"$pin\"}" "$url/api/login" >/dev/null \
      || die "The web remote refused the PIN. Nothing was uninstalled."
  fi
  curl -sf -m 10 -b "$jar" -H 'Content-Type: application/json' -d '{"enabled":false}' "$url/api/config" >/dev/null \
    || return 1
  for _ in {1..10}; do
    sleep 0.5
    status_json=$(curl -sf -m 5 -b "$jar" "$url/api/status") || return 1
    [[ $status_json == *'"running":false'* ]] && return 0
  done
  return 1
}

if [[ ${2:-} == --uninstall ]]; then
  services=$(adb -s "$DEV" shell dumpsys activity services $PKG)
  if [[ $services == *DynamicEngineService* ]]; then
    engine_off || die "Could not turn the engine off over http://$IP:8787, so nothing was uninstalled.
In the app on the projector, turn on the Web Remote (port 8787), or turn off both the engine and the Web Remote,
then run this again."
    print "Engine off, laser and LUT restored."
  else
    print "The service is not running. If the picture stays dim, move the brightness slider or restart the projector."
  fi
  set_accessibility
  adb -s "$DEV" uninstall $PKG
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
print "Installed $V. Web remote: http://$IP:8787 (measuring: http://$IP:8787/messen)"
