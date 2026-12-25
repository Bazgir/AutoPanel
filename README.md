# AutoPanel OS

Turns a Lenovo Tab M10 HD Gen 2 (TB-X306X) into an Android Auto screen for the car: a very light Android 11 with its own launcher, files, settings and updates. Launcher 3.6, system 3.0.

## Updating a tablet

`update/` holds the newest launcher. On the tablet, set this update address once:

    https://raw.githubusercontent.com/Bazgir/AutoPanel/main/update/

The previous update file stays there for one version, because GitHub can serve the old list for some minutes.

To publish a new version: run `ap/make-update.sh`, copy the `.apu` and `autopanel-latest.json` it makes to `update/`, and push.

## Source


- `ap/`: the launcher. `ap/build.sh` compiles it. `ap/make-update.sh 3.7 14` makes an update file and `autopanel-latest.json` for the tablet's update page. The code number must rise each time.
- `link/`: Open Headunit 4.2.2 without its own screens. `link/manifest.py` points its main screen at `Home.java`, and `Seed.java` sets it up on first start. It takes commands only from apps signed with the same key. The rest of the app is unmodified; its source is https://github.com/andreknieriem/open-headunit, tag `v.4.2.2` (AGPL-3.0). `link/build.sh` needs `apktool.jar` 2.12.1 and `x/`, made with `java -jar apktool.jar d -s -o x ../rom/oh.apk`.
- `ovl/`: system overlay: no USB question, no lock screen. `ovl/build.sh` needs `fw.apk`, a copy of `/system/framework/framework-res.apk`.
- `rom/build-rom.sh` builds image 1.0 as root on Linux from:
  - `raw.img`: `system-roar-arm64-ab-vanilla.img.xz` from phhusson/treble_experimentations v313, unpacked with `xz -d` and `simg2img`
  - `oh.apk`: `com.andrerinas.headunitrevived_4.2.2.apk` from the Open Headunit release
  - `bootanimation.zip`: made by `boot.py`
- `rom/update-rom.sh` turns image 1.0 into 2.0, `rom/update-rom-2.1.sh` turns 2.0 into 2.1, and `rom/update-rom-3.0.sh` turns 2.1 into 3.0.
- `rom/autopanel-boot.sh` runs at every start: firewall and memory settings.
- `rom/make-script-3.0.py` writes `update-to-3.0.ps1`; `rom/test-script-3.0.sh` runs it against a simulated tablet.

The signing key, `ap/debug.keystore`, is not in this repository and must never be. The tablet accepts any update signed with it, and no others.

A new launcher permission of the system kind (`signature|privileged`) works only when the launcher in the system image has it too, so it needs a system update, not just an `.apu`.
- `rom/boost-test.ps1` measures a temporary processor boost.
