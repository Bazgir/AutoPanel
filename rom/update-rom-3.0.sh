#!/bin/bash
# AutoPanel OS 2.1 image -> 3.0 image. Run as root.
set -euo pipefail
cd "$(dirname "$0")"
OLD=autopanel-system-2.1.img; NEW=autopanel-system-3.0.img; M=$PWD/mnt; S=$M/system; WHEN='2026-12-28 00:00:00 UTC'
cp --sparse=never $OLD $NEW; mkdir -p $M; mount -o loop,rw,noatime $NEW $M; trap 'umount $M 2>/dev/null || true' EXIT
drop() { for x in "$@"; do [ -e "$S/$x" ] || { echo "missing $x"; exit 1; }; rm -rf "${S:?}/$x"; done; }
edit() { local f=$1; shift; local t; t=$(sed "$@" "$f"); printf '%s\n' "$t" > "$f"; touch -d "$WHEN" "$f"; }   # keeps owner, mode and label
new() { cat "$1" > "$S/$2"; chmod $3 "$S/$2"; chown 0:$4 "$S/$2"; setfattr -n security.selinux -v 'u:object_r:system_file:s0' "$S/$2"; touch -d "$WHEN" "$S/$2"; }

cat ../ap/AutoPanel.apk > $S/priv-app/AutoPanel/AutoPanel.apk
cat ../link/AutoPanelLink.apk > $S/app/OpenHeadunit/OpenHeadunit.apk
touch -d "$WHEN" $S/priv-app/AutoPanel{,/AutoPanel.apk} $S/app/OpenHeadunit{,/OpenHeadunit.apk}

# Android's file app is replaced by ours. The other two are always running for chips and networks this tablet lacks.
drop priv-app/DocumentsUI etc/permissions/com.android.documentsui.xml app/SecureElement priv-app/ONS app/HTMLViewer

edit $S/etc/permissions/privapp-permissions-se.autopanel.xml -e 's#^    </privapp-permissions>#        <permission name="android.permission.MANAGE_USB"/>\n        <permission name="android.permission.MANAGE_USERS"/>\n        <permission name="android.permission.WRITE_MEDIA_STORAGE"/>\n        <permission name="android.permission.MODIFY_PHONE_STATE"/>\n&#'
# USB sticks: the groups that own them, and the SELinux right to look where they are mounted
edit $S/etc/permissions/platform.xml -e '0,/<permission name="android.permission.ACCESS_MTP" >/s##<permission name="android.permission.WRITE_MEDIA_STORAGE" >\n        <group gid="media_rw" />\n        <group gid="external_storage" />\n    </permission>\n\n    &#'
printf '; AutoPanel: its own file manager reads USB sticks where Android mounts them\n(allow priv_app mnt_media_rw_file (dir (ioctl read getattr lock open search)))\n' >> $S/etc/selinux/plat_sepolicy.cil
edit $S/etc/default-permissions/autopanel.xml -e '0,/<exception package="se.autopanel">/s##&\n        <permission name="android.permission.READ_EXTERNAL_STORAGE" fixed="false"/>\n        <permission name="android.permission.WRITE_EXTERNAL_STORAGE" fixed="false"/>#'

# A computer has to be approved on the tablet before it may use USB debugging
for f in $S/etc/prop.default $S/build.prop $S/system_ext/build.prop; do edit $f -e 's/^ro.adb.secure=0/ro.adb.secure=1/'; done
edit $S/product/build.prop -e 's/^ro.product.product.model=.*/ro.product.product.model=AutoPanel/' -e 's/^ro.product.product.manufacturer=.*/ro.product.product.manufacturer=AutoPanel/'
edit $S/build.prop -e 's/^ro.autopanel.version=.*/ro.autopanel.version=3.0/' -e 's/^ro.build.display.id=.*/ro.build.display.id=AutoPanel OS 3.0 (AOSP 11, phh v313)/' \
  -e '/^ro.autopanel.version=/a pm.dexopt.install=speed\npersist.traced.enable=0'

cat > /tmp/ap.rc <<X
service autopanel_boot /system/bin/autopanel-boot.sh
    user root
    group root
    seclabel u:r:phhsu_daemon:s0
    disabled
    oneshot

on property:sys.boot_completed=1
    start autopanel_boot
X
new autopanel-boot.sh bin/autopanel-boot.sh 755 2000
new /tmp/ap.rc etc/init/autopanel.rc 644 0

grep -rh "adb.secure" $S/etc/prop.default $S/build.prop $S/system_ext/build.prop $M/default.prop
for x in $S/etc/permissions/{platform,privapp-permissions-se.autopanel}.xml $S/etc/default-permissions/autopanel.xml; do python3 -I -c "import sys,xml.dom.minidom as m;m.parse(sys.argv[1])" $x; done
cp $S/etc/selinux/plat_sepolicy.cil $S/system_ext/etc/selinux/system_ext_sepolicy.cil /tmp/; secilc -N -m -M true -G -c 30 -o /tmp/pol -f /dev/null /tmp/plat_sepolicy.cil /tmp/system_ext_sepolicy.cil && echo "policy compiles"
sync; umount $M; trap - EXIT; e2fsck -fn $NEW | tail -1
