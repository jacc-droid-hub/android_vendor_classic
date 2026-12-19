# vendor/classic

CyanogenMod-era apps brought back on LineageOS 17.1 (Android 10), with the changes they need to build and run there. Include `config.mk` from a product makefile (`$(call inherit-product-if-exists, vendor/classic/config.mk)`).

## Sources

| Directory | Upstream | Branch | Commit |
|---|---|---|---|
| `CMFileManager` | LineageOS/android_packages_apps_CMFileManager | cm-11.0 | 13665f285f60 |
| `libtruezip` | LineageOS/android_external_libtruezip | cm-11.0 | 45ac3d07b5a4 |
| `wallpapers/Basic` | LineageOS/android_packages_wallpapers_Basic | cm-13.0 | 965a0e24679d |
| `wallpapers/Galaxy4` | LineageOS/android_packages_wallpapers_Galaxy4 | cm-13.0 | 658da6ef3bd9 |
| `wallpapers/HoloSpiral` | LineageOS/android_packages_wallpapers_HoloSpiral | cm-13.0 | d37146a5e3d8 |
| `wallpapers/MusicVisualization` | LineageOS/android_packages_wallpapers_MusicVisualization | cm-13.0 | 45b631d520de |
| `wallpapers/NoiseField` | LineageOS/android_packages_wallpapers_NoiseField | cm-13.0 | 0440cbe8d951 |
| `wallpapers/PhaseBeam` | LineageOS/android_packages_wallpapers_PhaseBeam | cm-14.1 | 623a3f89d7a1 |
| `wallpapers/PhotoPhase` | LineageOS/android_packages_wallpapers_PhotoPhase | cm-14.1 | d3e978f63341 |

All Apache 2.0; each directory keeps its own NOTICE/licence files.

## Changes for Android 10

**All:** `LOCAL_PRIVATE_PLATFORM_APIS := true` where no `LOCAL_SDK_VERSION` was set.

**CM File Manager** (the 4.4 version):
- Commands moved from `/system/xbin` (busybox) to `/system/bin` (toybox); `busybox ls` became `ls`.
- `id` runs without `-Gn`. Toolbox ignored the flags; toybox honours them and prints only group names.
- `su` is found at run time (`/sbin/su`, `/debug_ramdisk/su`, `/system/xbin/su`, `/system/bin/su`, then `$PATH`), so Magisk's root works.
- The shell's stdin is flushed after each write: `Process` streams have been buffered since Android 7.
- XML attributes are read by name (`util/XmlAttributes.java`). aapt2 sorts `R.styleable` indexes, so they're no longer attribute positions.
- System properties come from `SystemProperties`: apps can't read `/system/build.prop`.
- `targetSdkVersion` 23, which avoids the "built for an older version of Android" warning. A `default-permissions` file grants storage access.
- Unused `org.apache.http` import dropped; tests not built.
- Mount points come from `/proc/mounts`. Toybox `mount` prints `dev on dir type t (opts)`, which the parser (written for `/proc/mounts` lines) rejected, so nothing on a read-only mount could be changed.
- Mount points match whole path components. On system-as-root `/system` is part of `/`, and a plain prefix match put `/system/...` under `/sys`.
- Theme is a list: System default (the default; dark while the system's dark theme is on), Light or Dark, instead of the swipe-through theme picker. The launch window follows the system's dark theme too, so the app no longer flashes light when it opens.
- Renamed to CM Files, with an adaptive launcher icon (the folder redrawn as a vector).

**Live wallpapers:**
- RenderScript graphics: Android 10's compiler rejects `#pragma stateStore/stateVertex(parent)`, so scripts ran with the default no-blend state (black squares around particles). Galaxy4, NoiseField and PhaseBeam now pass their `ProgramStore`/`ProgramRaster` to the script and bind them in `root()`.
- Phase Beam's colour settings: updated for the new `IWallpaperService.attach` and `IWallpaperConnection` methods, and given a dark theme parent (the labels were dark on dark).
- Basic (Polar Clock) is renamed to `com.android.wallpaper.classic`. `com.android.wallpaper` is ThemePicker now, and the clash hid it. Polar Clock is enabled.
- Polar Clock uses `Color.HSVToColor` (`HSBtoColor` is gone).
- Music visualisations 2–5 are enabled. 1 stays off, as Google's comment says.
- Magic Smoke isn't included: Google disabled it in 2014 (hidden APIs).
