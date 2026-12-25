#!/bin/bash
# Repackages Open Headunit 4.2.2 (x/ = apktool d -s) without its own screens. Its code is unchanged.
set -e
cd "$(dirname "$0")"; unset JAVA_TOOL_OPTIONS _JAVA_OPTIONS
A=/usr/lib/android-sdk/platforms/android-23/android.jar; JC=$(ls -d /usr/lib/jvm/java-17-openjdk-*/bin/javac | head -1)
rm -rf w cls; cp -r x w; mkdir cls
$JC -nowarn -Xlint:-options -source 7 -target 7 -bootclasspath $A -d cls $(find src -name '*.java') 
dalvik-exchange --dex --min-sdk-version=23 --output=w/classes4.dex cls
python3 -I manifest.py w
java -jar apktool.jar b w -o u.apk 2>&1 | tail -2
# Everything but the manifest and my classes comes byte for byte from the original file
rm -rf m; mkdir m; unzip -q -o u.apk AndroidManifest.xml -d m; cp w/classes4.dex m/
cp ../rom/oh.apk b.apk; zip -qd b.apk 'META-INF/*.RSA' 'META-INF/*.SF' 'META-INF/MANIFEST.MF' >/dev/null 2>&1 || true
(cd m && zip -q ../b.apk AndroidManifest.xml classes4.dex)
zipalign -f -p 4 b.apk a.apk
apksigner sign --ks ../ap/debug.keystore --ks-pass pass:android --out AutoPanelLink.apk a.apk
