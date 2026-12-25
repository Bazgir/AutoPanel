#!/bin/bash
set -e
cd "$(dirname "$0")"; unset JAVA_TOOL_OPTIONS _JAVA_OPTIONS
aapt package -f -M AndroidManifest.xml -S res -I /usr/lib/android-sdk/platforms/android-29/android.jar -F a.apk 2>/dev/null || aapt package -f -M AndroidManifest.xml -S res -I fw.apk -F a.apk
zipalign -f 4 a.apk b.apk
apksigner sign --ks ../ap/debug.keystore --ks-pass pass:android --out AutoPanelOverlay.apk b.apk
rm -f a.apk b.apk
