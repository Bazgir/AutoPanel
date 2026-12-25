#!/bin/bash
# Debian/Ubuntu: apt install aapt apksigner zipalign dalvik-exchange libandroid-23-java openjdk-17-jdk-headless
set -e
cd "$(dirname "$0")"
J=/usr/lib/android-sdk/platforms/android-23/android.jar
unset JAVA_TOOL_OPTIONS _JAVA_OPTIONS
JAVAC=$(ls -d /usr/lib/jvm/java-17-openjdk-*/bin/javac | head -1)  # the last JDK that can target Java 7
rm -rf build; mkdir -p build/gen build/cls
aapt package -f -m -J build/gen -M AndroidManifest.xml -S res -I $J -F build/a.apk
$JAVAC -nowarn -Xlint:-options -source 7 -target 7 -bootclasspath $J -d build/cls $(find src build/gen -name '*.java')
dalvik-exchange --dex --min-sdk-version=23 --output=build/classes.dex build/cls
(cd build && aapt add a.apk classes.dex >/dev/null)
zipalign -f 4 build/a.apk build/b.apk
[ -f debug.keystore ] || { echo "ap/debug.keystore is missing. Put the signing key there: a tablet accepts only updates signed with the key it already has."; exit 1; }
apksigner sign --ks debug.keystore --ks-pass pass:android --min-sdk-version 23 --out AutoPanel.apk build/b.apk
