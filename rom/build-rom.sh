#!/bin/bash
# Builds AutoPanel OS from the phhusson AOSP 11 v313 "arm64-ab-vanilla" image. Run as root on Linux.
set -euo pipefail
cd "$(dirname "$0")"
BASE=raw.img; OUT=autopanel-system.img; M=$PWD/mnt; S=$M/system
cp --sparse=always $BASE $OUT
truncate -s 2800M $OUT
e2fsck -fy $OUT >/dev/null || [ $? -le 1 ]
resize2fs $OUT >/dev/null 2>&1
e2fsck -fy -E unshare_blocks $OUT >/dev/null || [ $? -le 1 ]
mkdir -p $M; mount -o loop,rw $OUT $M
trap 'umount $M 2>/dev/null || true' EXIT

drop() { for x in "$@"; do [ -e "$S/$x" ] || { echo "missing: $x"; exit 1; }; rm -rf "${S:?}/$x"; done; }
# Apps nobody needs on a phone display
drop product/app/{Browser2,Calendar,Camera2,DeskClock,Gallery2,Music,PhotoTable,QuickSearchBox,WallpaperPicker,messaging} \
     product/priv-app/{Contacts,Dialer,OneTimeInitializer} \
     system_ext/priv-app/Launcher3QuickStep system_ext/etc/permissions/com.android.launcher3.xml \
     product/etc/permissions/{com.android.contacts,com.android.dialer}.xml \
     app/{BasicDreams,BluetoothMidiService,BookmarkProvider,EasterEgg,LiveWallpapersPicker,PartnerBookmarksProvider,PresencePolling,PrintRecommendationService,PrintSpooler,RcsService,Stk,Traceur,NfcNci} \
     priv-app/{BuiltInPrintService,CalendarProvider,CallLogBackup,MusicFX,Tag,DynamicSystemInstallationService}
# Root for apps, and the upstream developer's remote-support hook
drop app/me.phh.superuser etc/init/su.rc etc/init/phh-remotectl.rc bin/phh-su xbin/su
rm -f $S/bin/phh-remotectl.sh
# Vendor libraries for Android versions this tablet never shipped with (keeps 29 and 30)
rm -rf $S/system_ext/apex/com.android.vndk.v2[678] $S/system_ext/apex/com.android.vndk.v2[678].apex

put() { install -D -m 0644 "$1" "$S/$2"; }
put ../ap/AutoPanel.apk priv-app/AutoPanel/AutoPanel.apk
put oh.apk app/OpenHeadunit/OpenHeadunit.apk
T=$(mktemp -d); unzip -q oh.apk 'lib/arm64-v8a/*' -d $T
for f in $T/lib/arm64-v8a/*.so; do put $f app/OpenHeadunit/lib/arm64/$(basename $f); done; rm -rf $T
put bootanimation.zip product/media/bootanimation.zip
cat > $T.x <<X
<?xml version="1.0" encoding="utf-8"?>
<permissions>
    <privapp-permissions package="se.autopanel">
        <permission name="android.permission.WRITE_SECURE_SETTINGS"/>
        <permission name="android.permission.REBOOT"/>
        <permission name="android.permission.SHUTDOWN"/>
    </privapp-permissions>
</permissions>
X
put $T.x etc/permissions/privapp-permissions-se.autopanel.xml
cat > $T.x <<X
<?xml version="1.0" encoding="utf-8"?>
<config>
    <allow-in-power-save package="com.andrerinas.headunitrevived"/>
</config>
X
put $T.x etc/sysconfig/autopanel.xml
cat > $T.x <<X
<?xml version="1.0" encoding="utf-8"?>
<exceptions>
    <exception package="se.autopanel">
        <permission name="android.permission.ACCESS_FINE_LOCATION" fixed="false"/>
        <permission name="android.permission.ACCESS_COARSE_LOCATION" fixed="false"/>
    </exception>
    <exception package="com.andrerinas.headunitrevived">
        <permission name="android.permission.ACCESS_FINE_LOCATION" fixed="false"/>
        <permission name="android.permission.ACCESS_COARSE_LOCATION" fixed="false"/>
        <permission name="android.permission.ACCESS_BACKGROUND_LOCATION" fixed="false"/>
        <permission name="android.permission.RECORD_AUDIO" fixed="false"/>
        <permission name="android.permission.READ_PHONE_STATE" fixed="false"/>
    </exception>
</exceptions>
X
put $T.x etc/default-permissions/autopanel.xml; rm -f $T.x

sed -i -e 's/^ro.build.display.id=.*/ro.build.display.id=AutoPanel OS 1.0 (AOSP 11, phh v313)/' \
  -e 's/^fw.max_users=.*/fw.max_users=1/' -e 's/^persist.sys.max_profiles=.*/persist.sys.max_profiles=1/' $S/build.prop
printf 'ro.autopanel.version=1.0\npersist.sys.timezone=Europe/Stockholm\n' >> $S/build.prop

# Owner and SELinux label for everything new
for p in priv-app/AutoPanel app/OpenHeadunit product/media/bootanimation.zip etc/permissions/privapp-permissions-se.autopanel.xml \
         etc/sysconfig/autopanel.xml etc/default-permissions etc/default-permissions/autopanel.xml build.prop; do
  find $S/$p -type d -exec chmod 755 {} +
  chown -R 0:0 $S/$p
  find $S/$p -exec setfattr -n security.selinux -v 'u:object_r:system_file:s0' {} +
done
sync; umount $M; trap - EXIT
e2fsck -fy $OUT >/dev/null || [ $? -le 1 ]
resize2fs -M $OUT >/dev/null 2>&1
B=$(dumpe2fs -h $OUT 2>/dev/null | awk '/^Block count/{print $3}')
resize2fs $OUT $((B+8192)) >/dev/null 2>&1      # 32 MB spare
truncate -s $(((B+8192)*4096)) $OUT
e2fsck -fn $OUT | tail -1

ls -la $OUT
