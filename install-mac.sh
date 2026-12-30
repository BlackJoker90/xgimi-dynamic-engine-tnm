#!/bin/zsh
# Installs or removes the built APK on the projector over network ADB.
#   ./install-mac.sh <projector-ip> [<apk> | --uninstall]
set -euo pipefail
APK=${2:+${2:A}}   # before the cd, so a relative path means what it says
cd "${0:A:h}"

die() { print -u2 -- "$1"; exit 1; }

IP=${1:-}
[[ -n $IP && ( -z ${2:-} || $2 == --uninstall || $2 == *.apk ) ]] || die "Usage: ./install-mac.sh <projector-ip> [<apk> | --uninstall]"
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
  adb -s "$DEV" shell am start -n $PKG/.MainActivity >/dev/null 2>&1   # The app holds the original values, so it has to run
  restore_projector || die "The projector is not fully restored, so nothing was uninstalled. The line above names the part.
Open http://$IP:8787, Settings, \"Remove the app\": it explains what to do. If the page does not open,
turn on the Web Remote in the app on the projector."
  set_accessibility
  adb -s "$DEV" uninstall $PKG
  print "Laser, LUT, DBLE and tone mapping are as before the app. Now close Network ADB on the projector:
  adb -s $DEV shell settings put global adb_enabled 0"
  exit 0
fi

apks=(build/XgimiDynamicEngine-*.apk(Nom))
APK=${APK:-${apks[1]:-}}
[[ -f $APK ]] || die "${APK:-No APK in build}: not found. Take the .apk from the releases on GitHub and give its path behind the IP address."

if ! out=$(adb -s "$DEV" install -r "$APK" 2>&1); then
  [[ $out == *INSTALL_FAILED_UPDATE_INCOMPATIBLE* ]] \
    && die "A copy signed with another key is installed. Nothing was changed.
Turn its engine off, uninstall it on the projector, then run this again. Its settings will be lost."
  die "$out"
fi
print -- "$out"

# The third and fourth are what makes a projector end an app it takes for unused
for op in SYSTEM_ALERT_WINDOW ACCESS_RESTRICTED_SETTINGS RUN_ANY_IN_BACKGROUND START_FOREGROUND REQUEST_INSTALL_PACKAGES; do
  adb -s "$DEV" shell appops set $PKG $op allow || print -u2 "Could not grant $op"
  adb -s "$DEV" shell appops set --uid $PKG $op allow || print -u2 "Could not grant $op for the uid"
done
adb -s "$DEV" shell cmd appops write-settings >/dev/null || true   # else a restart soon after this undoes them
# With this the app switches its accessibility service on again by itself if the projector ever takes it away
adb -s "$DEV" shell pm grant $PKG android.permission.WRITE_SECURE_SETTINGS || print -u2 "Could not grant WRITE_SECURE_SETTINGS"
set_accessibility $HOTKEY
adb -s "$DEV" shell settings put secure accessibility_enabled 1
adb -s "$DEV" shell am start -n $PKG/.MainActivity >/dev/null
V=$(adb -s "$DEV" shell dumpsys package $PKG | sed -n 's/.*versionName=//p' | tr -d '\r' | head -1)
print "Installed $V from $APK. Open http://$IP:8787 on your phone."
print "Waiting 15 s, until the projector has written it all to disk."
sleep 15
[[ "$(adb -s "$DEV" shell dumpsys accessibility)" == *"label=XGIMI Dynamic Engine"* ]] \
  && print "It stays on, also when you leave it." \
  || print -u2 "It does not stay on yet: the projector did not start its accessibility service."
print "The projector lets everyone in your network in through Network ADB. Close it now:
  adb -s $DEV shell settings put global adb_enabled 0"
