#!/bin/bash
# Runs update-to-3.0.ps1 against a simulated tablet. Usage: test-script-3.0.sh <new empty folder>
set -u
export T=$1 O=/home/claude/out/update-3.0 ROM=/home/claude/rom
mkdir -p $T/bin $T/home/.android $T/home/Downloads/moved/apos $T/home2/.android $T/a $T/b $T/c $T/d
echo KEY > $T/home/.android/adbkey.pub; echo KEY > $T/home2/.android/adbkey.pub
head -c 3000000 /dev/urandom > $T/sys
cat > $T/bin/adb <<'EOF'
#!/bin/bash
echo "adb $*" >>$T/log
case "$1" in
devices) [ -f $T/fb ] || printf 'List of devices attached\nX\tdevice\n';;
pull) case $2 in */system) cp $T/sys "$3";; *) echo x >"$3";; esac;;
reboot) touch $T/fb;;
shell) case "$2" in *autopanel.version*) echo 2.1;; *capacity*|*battery*) echo 80;; "id -u") echo 0;; sha256sum*) sha256sum $T/sys;; K=*) echo ${KEYN-1};; *boot_completed*) echo 1;; *MemAvail*) printf 'MemAvailable: 700000 kB\n180\n';; esac;;
esac
exit 0
EOF
cat > $T/bin/fastboot <<'EOF'
#!/bin/bash
echo "fastboot $*" >>$T/log
case "$1 ${2-}" in
"devices ") [ -f $T/fb ] && printf 'X\tfastboot\n';;
"getvar is-userspace") echo "is-userspace: yes" >&2;;
"flash system") n=OTHER; for v in 2.1 3.0; do cmp -s "$3" $ROM/autopanel-system-$v.img && n=$v; done; cmp -s "$3" $T/sys && n=saved; echo "IMG=$n" >>$T/log;;
"reboot ") mv $T/fb $T/fb.done;;
esac
exit 0
EOF
chmod +x $T/bin/*
export PATH=$T/bin:$PATH DOTNET_SYSTEM_GLOBALIZATION_INVARIANT=1
run() { d=$1; shift; timeout 500 /home/claude/t/ps/pwsh -NoProfile -File $T/$d/update-to-3.0.ps1 "$@" 2>&1 </dev/null | grep -v '^$'; }
mark() { echo; echo "=== $*"; : > $T/log; }
for d in a b c d; do cp $O/update-to-3.0.ps1 $T/$d/; done

export HOME=$T/home2
mark "A nothing to build from"; cp $O/autopanel-3.0.patch $T/a/; run a | tail -2; grep -c "flash" $T/log
mark "A undo with nothing"; run a -Undo | tail -1
mark "B full parts, no old image"; cp $O/*.part? $T/b/; run b | tail -45; grep "IMG\|pull.*system" $T/log
mark "B undo from saved system"; run b -Undo | tail -2; grep IMG $T/log
mark "C key refused"; ln $T/b/autopanel-system-3.0.img $T/c/; KEYN=0 run c | tail -1; grep -c "reboot fastboot" $T/log
export HOME=$T/home
mark "D old image moved elsewhere, patch"; cp $ROM/autopanel-system-2.1.img $T/home/Downloads/moved/apos/; cp $O/autopanel-3.0.patch $T/d/; run d | head -12; grep "IMG\|pull.*system" $T/log
mark "D undo"; run d -Undo | tail -1; grep IMG $T/log
mark "D resume from fastbootd"; touch $T/fb; run d -Resume | tail -3; grep IMG $T/log
