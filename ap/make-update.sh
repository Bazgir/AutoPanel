#!/bin/bash
# make-update.sh <version> <code> [link.apk]  ->  autopanel-<version>.apu and autopanel-latest.json
# Put both files in the update address folder, or install the .apu from a file.
set -e
cd "$(dirname "$0")"; V=$1; C=$2; T=$(mktemp -d)
cp -r AndroidManifest.xml res src build.sh debug.keystore $T/
sed -i -E "s/versionCode=\"[0-9]+\"/versionCode=\"$C\"/; s/versionName=\"[^\"]+\"/versionName=\"$V\"/" $T/AndroidManifest.xml
$T/build.sh 2>/dev/null
mkdir $T/u; cp $T/AutoPanel.apk $T/u/; [ -n "$3" ] && cp "$3" $T/u/AutoPanelLink.apk
F=autopanel-$V.apu; rm -f $F; (cd $T/u && zip -q -X $OLDPWD/$F *.apk)
printf '{"version": "%s", "code": %s, "file": "%s", "sha256": "%s"}\n' $V $C $F $(sha256sum $F | cut -d' ' -f1) > autopanel-latest.json
rm -rf $T; ls -la $F autopanel-latest.json; cat autopanel-latest.json
