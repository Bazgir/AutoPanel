#!/bin/bash
# AutoPanel OS 2.1 image -> 2.1 image, changing only what is needed so the patch stays small. Run as root.
set -euo pipefail
cd "$(dirname "$0")"
OLD=autopanel-system-2.0.img; NEW=autopanel-system-2.1.img; M=$PWD/mnt; S=$M/system; WHEN='2026-12-27 00:00:00 UTC'
cp --sparse=never $OLD $NEW; mkdir -p $M; mount -o loop,rw,noatime $NEW $M; trap 'umount $M 2>/dev/null || true' EXIT
cat ../ap/AutoPanel.apk > $S/priv-app/AutoPanel/AutoPanel.apk
: # the link app is unchanged
rm -rf $S/product/overlay/AutoPanelOverlay; cat ../ovl/AutoPanelOverlay.apk > $S/product/overlay/AutoPanelOverlay.apk
cat > $S/etc/permissions/privapp-permissions-se.autopanel.xml <<X
<?xml version="1.0" encoding="utf-8"?>
<permissions>
    <privapp-permissions package="se.autopanel">
        <permission name="android.permission.WRITE_SECURE_SETTINGS"/>
        <permission name="android.permission.REBOOT"/>
        <permission name="android.permission.SHUTDOWN"/>
        <permission name="android.permission.STATUS_BAR"/>
        <permission name="android.permission.INSTALL_PACKAGES"/>
        <permission name="android.permission.READ_LOGS"/>
        <permission name="android.permission.BLUETOOTH_PRIVILEGED"/>
        <permission name="android.permission.MODIFY_DAY_NIGHT_MODE"/>
    </privapp-permissions>
</permissions>
X
cat > $S/etc/sysconfig/autopanel.xml <<X
<?xml version="1.0" encoding="utf-8"?>
<config>
    <allow-in-power-save package="com.andrerinas.headunitrevived"/>
    <allow-in-power-save package="se.autopanel"/>
    <hidden-api-whitelisted-app package="se.autopanel"/>
</config>
X
T=$(sed -e 's/^persist.sys.phh.mainkeys=.*/persist.sys.phh.mainkeys=1/' -e 's/^ro.autopanel.version=.*/ro.autopanel.version=2.1/' \
  -e 's/^ro.build.display.id=.*/ro.build.display.id=AutoPanel OS 2.1 (AOSP 11, phh v313)/' $S/build.prop); printf '%s\n' "$T" > $S/build.prop
O=$S/product/overlay/AutoPanelOverlay.apk; L=$(getfattr --only-values -n security.selinux $S/product/overlay/treble-overlay-webview.apk | tr -d "\0")
chmod 644 $O; chown 0:0 $O; setfattr -n security.selinux -v "$L" $O
# Newer than anything the running system has cached about these files
touch -d "$WHEN" $S/priv-app/AutoPanel/AutoPanel.apk $S/priv-app/AutoPanel $O $S/etc/permissions/*autopanel* $S/etc/sysconfig/autopanel.xml $S/build.prop
echo "overlay label $L"; grep -c . $S/build.prop; grep "mainkeys\|autopanel" $S/build.prop; stat -c '%a %n' $S/build.prop $O
sync; umount $M; trap - EXIT; e2fsck -fn $NEW | tail -1
