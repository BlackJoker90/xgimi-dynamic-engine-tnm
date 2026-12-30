#!/bin/zsh
# Compiles, runs the unit tests, builds and signs the APK. Needs JDK 17+ and the Android SDK parts below.
#   SDK_BT=<build-tools dir> SDK_JAR=<android.jar> KEY_DIR=<folder outside the repo> ./build.sh [--tests-only]
set -euo pipefail
cd "${0:A:h}"
: "${JAVA_HOME:=/opt/homebrew/opt/openjdk@21}"; : "${SDK_BT:?set SDK_BT}"; : "${SDK_JAR:?set SDK_JAR}"
J=$JAVA_HOME/bin; B=build; rm -rf $B; mkdir -p $B/{gen,classes,test,dex}
"$SDK_BT/aapt2" compile --dir res -o $B/res.zip
"$SDK_BT/aapt2" link -I "$SDK_JAR" --manifest AndroidManifest.xml -o $B/app.apk --java $B/gen $B/res.zip
V=$(sed -n 's/.*versionName="\([^"]*\)".*/\1/p' AndroidManifest.xml)
grep -qF "VERSION = \"$V\"" src/com/xgimi/dynamicengine/WebControlServer.java || { echo "WebControlServer.VERSION is not $V, the version in the manifest"; exit 1; }
# Android compares only this number: 2.0.0-beta.1 is 2000001, 2.0.0 is 2000099, 2.0.1 is 2000199
C=$(echo "$V" | awk -F'[.-]' '{print $1 * 1000000 + $2 * 10000 + $3 * 100 + ($4 == "beta" ? $5 : 99)}')
grep -qF "versionCode=\"$C\"" AndroidManifest.xml || { echo "versionCode has to be $C for version $V"; exit 1; }
"$J/javac" -nowarn -source 11 -target 11 -encoding UTF-8 -cp "$SDK_JAR" -d $B/classes $(find $B/gen src -name '*.java') 2>&1 | grep -vE 'warning|^Note|^Picked' || true
"$J/javac" -nowarn -encoding UTF-8 -cp "$B/classes:$SDK_JAR" -d $B/test $(find test -name '*.java') 2>&1 | grep -vE 'warning|^Note|^Picked' || true
"$J/java" -Djava.io.tmpdir="${TMPDIR:-/tmp}" -cp "$B/test:$B/classes:web:$SDK_JAR" com.xgimi.dynamicengine.DynamicEngineUnitTests
[[ "${1:-}" == --tests-only ]] && exit 0
: "${KEY_DIR:?set KEY_DIR (outside the repo)}"
"$J/jar" cf $B/classes.jar -C $B/classes .
"$J/java" -cp "$SDK_BT/lib/d8.jar" com.android.tools.r8.D8 --release --min-api 26 --lib "$SDK_JAR" --output $B/dex $B/classes.jar
(cd $B/dex && "$J/jar" uf ../app.apk classes.dex)
"$J/jar" uf $B/app.apk -C web ui
"$SDK_BT/zipalign" -f -p 4 $B/app.apk $B/aligned.apk
if [[ ! -f $KEY_DIR/key.jks ]]; then
  mkdir -p "$KEY_DIR"; chmod 700 "$KEY_DIR"; openssl rand -hex 24 > "$KEY_DIR/password.txt"
  "$J/keytool" -genkeypair -keystore "$KEY_DIR/key.jks" -alias tnm -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass:file "$KEY_DIR/password.txt" -keypass:file "$KEY_DIR/password.txt" -dname 'CN=XgimiDynamicEngine private build'
fi
"$J/java" -jar "$SDK_BT/lib/apksigner.jar" sign --ks "$KEY_DIR/key.jks" --ks-key-alias tnm --ks-pass "file:$KEY_DIR/password.txt" --out "$B/XgimiDynamicEngine-v$V.apk" $B/aligned.apk
for f in web/ui/*(.); do unzip -p "$B/XgimiDynamicEngine-v$V.apk" "ui/${f:t}" | cmp - "$f"; done
"$J/java" -jar "$SDK_BT/lib/apksigner.jar" verify --print-certs "$B/XgimiDynamicEngine-v$V.apk" | grep SHA-256
cp "$B/XgimiDynamicEngine-v$V.apk" "$B/XgimiDynamicEngine-v$V.apk1"   # the projector's file manager opens only this ending
echo "BUILT $PWD/$B/XgimiDynamicEngine-v$V.apk"
