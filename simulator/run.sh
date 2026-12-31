#!/bin/zsh
# Runs the real service against fake Android classes and a simulated projector. Needs SDK_BT and SDK_JAR like build.sh.
#   simulator/run.sh check [A…]    every scenario at once: switching, restoring, ending, copy protection; or only the named parts
#   simulator/run.sh page [name…]  drives the page in headless Chrome, screenshots in build/page (Node 22+, Chrome); or only these checks
#   simulator/run.sh try           runs simulator/page/try.mjs, a check of your own that is not kept
#   simulator/run.sh pictures      draws the pictures of the README into docs/images
#   simulator/run.sh films         calculates black, jumps and flutter over eight films, next to docs/measurements.md. FILMS is the
#                                  folder with their pictures (simulator/films/FilmBench.java says which), not part of this repository
#   simulator/run.sh serve [port]  the page at http://127.0.0.1:18787, the scene at port+1, e.g. /?scene=cellar&dble=1
# SIM_PORT is the first of the ports it may use (18800), so that two copies of this folder can run at once.
setopt no_bg_nice; set -euo pipefail
cd "${0:A:h:h}"
: "${JAVA_HOME:=/opt/homebrew/opt/openjdk@21}"; : "${SDK_BT:?set SDK_BT}"; : "${SDK_JAR:?set SDK_JAR}"
: "${SIM_PORT:=18800}"; J=$JAVA_HOME/bin; B=build/simulator; CP=$B/out:web:$SDK_JAR; P=com.xgimi.dynamicengine
rm -rf $B; mkdir -p $B/{gen,src,out}
"$SDK_BT/aapt2" compile --dir res -o $B/res.zip
"$SDK_BT/aapt2" link -I "$SDK_JAR" --manifest AndroidManifest.xml -o $B/res.apk --java $B/gen $B/res.zip
for f in src/com/xgimi/dynamicengine/*.java; do
  case ${f:t} in Anchor.java|DynamicEngineApp.java|MainActivity.java|OverlayController.java|RemoteHotkeyService.java|SafetyRecoveryReceiver.java|Updater.java) ;; *) cp $f $B/src/;; esac
done
sed -i '' 's/static final String VERSION/static volatile String VERSION/' $B/src/WebControlServer.java   # an update changes it
# The capture needs Android's hidden API: scenes take its place.
python3 -I - $B/src/VssLumaCapture.java <<'PY'
import sys
p = sys.argv[1]; s = open(p).read()
i = s.index('            int trigRet = '); j = s.index('            boolean allSentinelsIntact = true;')
s = s[:i] + '            Thread.sleep(60);\n            Scenes.fill(frameBuf);\n' + s[j:]
a = '    public synchronized void open() throws IOException {'
assert s.count(a) == 1
s = s.replace(a, a + '\n        Scenes.opened++; if (Scenes.blocked) throw new IOException("Capture blocked (simulated)");\n        opened = true; vssInstance = new Object(); if (true) return;')
open(p, 'w').write(s)
PY
"$J/javac" -nowarn -Xlint:-deprecation -encoding UTF-8 -cp "$SDK_JAR" -sourcepath "" -d $B/out $(find simulator/fake simulator/run simulator/films $B/src $B/gen -name '*.java') 2>&1 | grep -v '^Note\|^Hinweis\|^Picked\|warning' || (( pipestatus[1] == 0 ))   # grep finding nothing is fine, an error is not
what=${1:-check}; (( $# )) && shift
case $what in
  check) (( $# )) || set -- A B C D E F G H I J
    typeset -a pids; rc=0; i=0
    for p; do [[ $p == [A-J] ]] || { echo "FAIL no part is called $p"; rc=1; continue; }; i=$((i + 1)); "$J/java" -Dport=$((SIM_PORT + i * 10)) -cp $CP $P.Desktop scenario $p > $B/$p.txt 2>&1 & pids+=$!; done
    for q in $pids; do wait $q || rc=1; done
    cat $B/?.txt | grep '^ok  \|^FAIL\| failed$'; exit $rc;;
  page) mkdir -p build/page; export SIM_JAVA=$J/java SIM_CP=$CP
    SIM_PORT=$((SIM_PORT + 80)) node simulator/page/keyboard.mjs "$@" > build/page/keyboard.txt 2>&1 & k=$!
    rc=0; SIM_PORT=$SIM_PORT node simulator/page/states.mjs "$@" | tee build/page/states.txt || rc=1; wait $k || rc=1; cat build/page/keyboard.txt
    for n; do grep -qh "^[okFAIL]* *$n: " build/page/{states,keyboard}.txt || { echo "FAIL no check is called $n"; rc=1; }; done; exit $rc;;
  try) mkdir -p build/page; SIM_JAVA=$J/java SIM_CP=$CP SIM_PORT=$SIM_PORT node simulator/page/try.mjs;;
  pictures) mkdir -p build/page docs/images; SIM_JAVA=$J/java SIM_CP=$CP SIM_PORT=$SIM_PORT node simulator/page/pictures.mjs;;
  films) : "${FILMS:=$(git rev-parse --path-format=absolute --git-common-dir)/../.verify/bench-2026-12-30/films}"
    [[ -d $FILMS ]] || { echo "MISS  the pictures of the films: set FILMS to their folder. simulator/films/FilmBench.java says what is in it"; exit 1; }
    exec "$J/java" -Xmx6g -cp $CP $P.FilmBench $FILMS simulator/films/films.txt docs/measurements.md;;
  serve) exec "$J/java" -Dport=${1:-18787} -cp $CP $P.Desktop serve;;
  *) sed -n 2,11p "$0"; exit 2;;
esac
