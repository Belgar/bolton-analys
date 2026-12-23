#!/bin/bash
set -e
cd "$(dirname "$0")"
TC=$PWD/../fitdays-sync-app/toolchain
export JAVA_HOME=$TC/jdk-17.0.21.1+2
export PATH=$JAVA_HOME/bin:$PATH
SDK=$TC/android-sdk
BT=$SDK/build-tools/35.0.0
JAR=$SDK/platforms/android-35/android.jar
rm -rf app/build && mkdir -p app/build/classes app/build/dex app/build/gen
$BT/aapt2 compile --dir app/res -o app/build/res.zip
$BT/aapt2 link -o app/build/unsigned.apk -I $JAR --manifest app/AndroidManifest.xml app/build/res.zip --java app/build/gen
javac -encoding UTF-8 -source 17 -target 17 -cp $JAR -d app/build/classes $(find app/src -name '*.java')
$BT/d8 --lib $JAR --output app/build/dex $(find app/build/classes -name '*.class')
cd app/build/dex && zip -q ../unsigned.apk classes.dex && cd ../../..
$BT/zipalign -f 4 app/build/unsigned.apk app/build/aligned.apk
if [ ! -f app/debug.keystore ]; then
  keytool -genkeypair -keystore app/debug.keystore -storepass android -keypass android \
    -alias debug -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Bolton Analys,O=Wiklund,C=SE" >/dev/null 2>&1
fi
$BT/apksigner sign --ks app/debug.keystore --ks-pass pass:android --key-pass pass:android \
  --out BoltonAnalys-1.0.apk app/build/aligned.apk
$BT/apksigner verify BoltonAnalys-1.0.apk && echo "APK OK: $(du -h BoltonAnalys-1.0.apk | cut -f1)"
