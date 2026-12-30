#!/bin/zsh
# Drives this app the way its user does and keeps the proof in .verify/evidence. See SKILL.md next to this file.
#   verify.sh setup [tv]            fetches what is missing: Android build tools (0.5 GB), with tv the virtual TV (10 GB)
#   verify.sh doctor                is everything here and is this the tree I mean? Changes nothing
#   verify.sh page [name…]          drives the page in Chrome against the simulated projector
#   verify.sh check [A…J]           the service against the simulated projector, without the page
#   verify.sh tests                 the unit tests
#   verify.sh all                   tests, check and page at once, about a minute. Run nothing else beside it
#   verify.sh try <file.mjs>        a check of your own, written like those in simulator/page/states.mjs
#   verify.sh serve                 keeps the page open for looking around, until you end it
#   verify.sh tv start|doctor|stop  the virtual TV
#   verify.sh tv drive [git-ref]    installs the version of git-ref (origin/main), then this tree over it, and so on
setopt no_bg_nice; set -euo pipefail
HERE=${0:A:h}; ROOT=$(git -C $HERE rev-parse --show-toplevel)
: "${VERIFY_HOME:=$HOME/Library/Caches/xgimi-dynamic-engine-verify}"
: "${JAVA_HOME:=/opt/homebrew/opt/openjdk@21}" "${SDK_BT:=$VERIFY_HOME/sdk/android-16}" "${SDK_JAR:=$VERIFY_HOME/sdk/android-36/android.jar}" "${SDK_TV:=$VERIFY_HOME/tv}"
export JAVA_HOME SDK_BT SDK_JAR
GOOGLE=https://dl.google.com/android/repository
CHROME='/Applications/Google Chrome.app/Contents/MacOS/Google Chrome'
TV=5584 TV_PAGE=18784; export ANDROID_ADB_SERVER_PORT=5937   # not the usual 5554 and 5037: another emulator stays out of it
typeset -a scratch child; trap 'for p in $child; do kill $p 2>/dev/null || true; done; for d in $scratch; do rm -rf -- "${d:?}"; done' EXIT; trap 'exit 130' INT TERM   # only what this run made
bad=0; good() { print "ok    $1"; }; miss() { print "MISS  $1"; bad=1; }

copy() {   # a copy of its own, so that builds do not wipe each other's build/
  COPY=$(mktemp -d "${${TMPDIR:-/tmp}%/}/verify.XXXXXX"); scratch+=$COPY
  rsync -a --exclude .git --exclude build --exclude .verify $ROOT/ $COPY/
  export SIM_PORT=$((20000 + $$ % 140 * 200))
}
evidence() {   # evidence <name>: the folder for the proof of this run
  E=$ROOT/.verify/evidence/$(date +%Y%m%d-%H%M%S)-$1; mkdir -p $E
  { print "command: verify.sh $ARGS"; print "commit:  $(git -C $ROOT log -1 --format='%h %s')"; print "changed: $(git -C $ROOT status --short | tr '\n' ';')"; } > $E/about.txt
}
run() {   # run <log> <command…> in the copy, output into the evidence
  local log=$1 rc=0; shift; (cd $COPY && "$@") > $E/$log 2>&1 || rc=$?; print "exit $rc" >> $E/$log; return $rc
}
summary() { grep -hE '^FAIL|failed$|^SUMMARY|^all ok|FAILED|^exit|[Ee]rror:' $E/*.txt || true; print "evidence: $E"; }

typeset -a TV_ENV; TV_ENV=(HOME=$SDK_TV/home ANDROID_{USER,EMULATOR}_HOME=$SDK_TV/home/.android ANDROID_AVD_HOME=$SDK_TV/avd ANDROID_{SDK_ROOT,HOME}=$SDK_TV ADB_VENDOR_KEYS=)   # nothing of it touches ~/.android
adb() { env $TV_ENV timeout 60 $SDK_TV/platform-tools/adb -s emulator-$TV "$@"; }
tv_up() { [[ $(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r') == 1 ]]; }
tv_apk() {   # tv_apk <source folder> <out.apk> [version]: the real app, but it finds rebuilt projector services in a process of its own
  local d=$1; cp $HERE/tv/HalProvider.java $d/src/com/xgimi/dynamicengine/; mkdir -p $d/src/com/mediatek/VSSCapture; cp $HERE/tv/VSSCapture.java $d/src/com/mediatek/VSSCapture/
  python3 -I $HERE/tv/patch.py $d ${3:-}; (cd $d && KEY_DIR=$VERIFY_HOME/test-key ./build.sh) > $E/build-${2:t:r}.txt 2>&1 || { tail -20 $E/build-${2:t:r}.txt; return 1; }
  cp $d/build/XgimiDynamicEngine-v*.apk $2
}

ARGS="$*"; what=${1:-help}; (( $# )) && shift
case $what in
  setup) mkdir -p $VERIFY_HOME; T=$(mktemp -d $VERIFY_HOME/download.XXXXXX); scratch+=$T; get() { curl -sfL -o $T/$1 $GOOGLE/$2 && unzip -q $T/$1 -d $3; }
    if [[ ${1:-} == tv ]]; then
      [[ -x $SDK_TV/emulator/emulator ]] && { print "already here: $SDK_TV"; exit 0; }
      mkdir -p $SDK_TV/{home/.android,platforms,system-images/android-34/android-tv,avd/verify.avd}
      typeset -a pids; get e.zip emulator-darwin_aarch64-16970787.zip $SDK_TV & pids+=$!; get p.zip platform-tools_r37.0.3-darwin.zip $SDK_TV & pids+=$!; get i.zip sys-img/android-tv/arm64-v8a-34_r03.zip $SDK_TV/system-images/android-34/android-tv & pids+=$!
      for p in $pids; do wait $p || { print "a download failed"; exit 1; }; done
      cp $HERE/tv/config.ini $SDK_TV/avd/verify.avd/; print "path=$SDK_TV/avd/verify.avd\ntarget=android-34" > $SDK_TV/avd/verify.ini; print "ready: $SDK_TV"
    else
      [[ -x $SDK_BT/aapt2 && -f $SDK_JAR ]] && { print "already here: $SDK_BT, $SDK_JAR"; exit 0; }
      mkdir -p $VERIFY_HOME/sdk; get b.zip build-tools_r36_macosx.zip $VERIFY_HOME/sdk & b=$!; get j.zip platform-36_r02.zip $VERIFY_HOME/sdk; wait $b; ls -d $VERIFY_HOME/sdk/*/
    fi;;
  doctor)
    print "tree  $ROOT, $(git -C $ROOT rev-parse --abbrev-ref HEAD) $(git -C $ROOT log -1 --format=%h), $(git -C $ROOT status --short | wc -l | tr -d ' ') changed files, version $(sed -n 's/.*versionName="\([^"]*\)".*/\1/p' $ROOT/AndroidManifest.xml)"
    [[ -x $JAVA_HOME/bin/javac ]] && good "JDK $JAVA_HOME" || miss "JDK: set JAVA_HOME (17 or newer)"
    [[ -x $SDK_BT/aapt2 && -f $SDK_JAR ]] && good "Android build tools" || miss "Android build tools: run verify.sh setup, or set SDK_BT and SDK_JAR"
    (( $(node -p 'process.versions.node.split(".")[0]' 2>/dev/null || print 0) >= 22 )) && good "Node $(node -v)" || miss "Node 22 or newer"
    if [[ ! -x $CHROME ]]; then miss "Google Chrome"; elif d=$(mktemp -d) && timeout 20 $CHROME --headless=new --disable-gpu --user-data-dir=$d --dump-dom about:blank > /dev/null 2>&1; then good "Chrome starts"; else miss "Chrome does not start. In a sandboxed shell, run this outside the sandbox"; fi; [[ -n ${d:-} ]] && rm -rf -- "$d"
    old=$(pgrep -f 'dynamicengine.Desktop' | wc -l | tr -d ' ' || true); (( old )) && print "note  $old simulators of another run are alive. They have their own ports; end them only if they are yours"
    [[ -x $SDK_TV/emulator/emulator ]] && good "virtual TV is installed" || print "note  no virtual TV here. Only 'tv' needs it: verify.sh setup tv"
    exit $bad;;
  tests) copy; evidence tests; rc=0; run tests.txt ./build.sh --tests-only || rc=1; summary; exit $rc;;
  check) copy; evidence check; rc=0; run check.txt simulator/run.sh check "$@" || rc=1; summary; exit $rc;;
  page) copy; evidence page${1:+-${(j:-:)@}}; rc=0; run page.txt simulator/run.sh page "$@" || rc=1; cp $COPY/build/page/*.png(N) $E/ || true; summary; exit $rc;;
  try) cp ${1:?which file?} ${TMPDIR:-/tmp}/verify-try.$$; copy; mv ${TMPDIR:-/tmp}/verify-try.$$ $COPY/simulator/page/try.mjs; evidence try-${1:t:r}; cp $COPY/simulator/page/try.mjs $E/; rc=0; run try.txt simulator/run.sh try || rc=1; cp $COPY/build/page/*.png(N) $E/ || true; cat $E/try.txt; print "evidence: $E"; exit $rc;;
  all) copy; evidence all; A=$COPY; typeset -a pids
    for k in tests check page; do mkdir $A.$k; rsync -a $A/ $A.$k/; done; scratch+=($A.tests $A.check $A.page)
    (COPY=$A.tests; run tests.txt ./build.sh --tests-only) & pids+=$!; (COPY=$A.check; SIM_PORT=$((SIM_PORT + 100)); run check.txt simulator/run.sh check) & pids+=$!; (COPY=$A.page; run page.txt simulator/run.sh page) & pids+=$!
    rc=0; for p in $pids; do wait $p || rc=1; done; cp $A.page/build/page/*.png(N) $E/ || true; summary; exit $rc;;
  serve) copy; print "page   http://127.0.0.1:$SIM_PORT\nscene  http://127.0.0.1:$((SIM_PORT + 1))/?scene=cellar&dble=1   (day, black, stars, cellar, white, title)\nend    Ctrl-C, or end this command"; (cd $COPY; exec simulator/run.sh serve $SIM_PORT) & child+=$!; wait $!;;
  tv) [[ -x $SDK_TV/emulator/emulator ]] || { print "MISS  the virtual TV: run verify.sh setup tv, or set SDK_TV"; exit 1; }
    case ${1:-} in
      start) tv_up && { print "already runs"; exit 0; }
        env $TV_ENV nohup $SDK_TV/emulator/emulator -avd verify -port $TV -no-window -no-audio -no-boot-anim -no-snapshot -gpu swiftshader_indirect -no-metrics -crash-report-mode never > $SDK_TV/emulator.log 2>&1 & print $! > $SDK_TV/emulator.pid
        for i in {1..150}; do tv_up && { print "ready after $i s"; exit 0; }; sleep 1; done; print "FAIL  does not start"; tail -5 $SDK_TV/emulator.log; exit 1;;
      doctor) tv_up && good "TV is up, Android $(adb shell getprop ro.build.version.release)" || { miss "TV is not up: verify.sh tv start"; exit 1; }
        adb forward tcp:$TV_PAGE tcp:8787 > /dev/null; v=$(adb shell dumpsys package com.xgimi.dynamicengine | sed -n 's/.*versionName=//p' | head -1 | tr -d '\r'); print "note  installed: ${v:-nothing}, page: $(curl -s -m 3 http://127.0.0.1:$TV_PAGE/api/auth || print 'no answer')";;
      drive) tv_up || { print "MISS  TV is not up: verify.sh tv start"; exit 1; }
        copy; evidence tv; A=$COPY; scratch+=($A.old $A.next); ref=${2:-origin/main}; mkdir $A.old $A.next; git -C $ROOT archive $ref | tar x -C $A.old; rsync -a $A/ $A.next/; print "before:  $ref $(git -C $ROOT log -1 --format='%h %s' $ref)" >> $E/about.txt
        mkdir -p $VERIFY_HOME; [[ -f $VERIFY_HOME/test-key/key.jks ]] || tv_apk $A.old $A.old/old.apk   # makes the key the others share
        typeset -a pids; [[ -f $A.old/old.apk ]] || { tv_apk $A.old $A.old/old.apk & pids+=$!; }; tv_apk $A $A/new.apk & pids+=$!; tv_apk $A.next $A.next/next.apk 9.9.9 & pids+=$!; for p in $pids; do wait $p; done
        rc=0; SDK_TV=$SDK_TV TV=$TV TV_PAGE=$TV_PAGE OUT=$E node $HERE/tv/drive.mjs $A.old/old.apk $A/new.apk $A.next/next.apk 2>&1 | tee $E/tv.txt || rc=1; print "evidence: $E"; exit $rc;;
      stop) adb emu kill > /dev/null 2>&1 || true; p=$(cat $SDK_TV/emulator.pid 2>/dev/null || true); [[ -n $p ]] && for i in {1..20}; do kill -0 $p 2>/dev/null || break; sleep .5; done; env $TV_ENV $SDK_TV/platform-tools/adb kill-server; rm -f $SDK_TV/emulator.pid; print "stopped";;
      *) sed -n '/verify.sh tv/p' "$0"; exit 2;;
    esac;;
  *) sed -n '2,13p' "$0"; exit 2;;
esac
