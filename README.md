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

`BluetoothInput` is new, not from CyanogenMod: it makes the phone a Bluetooth keyboard, touchpad and media remote. It only uses public Android 9+ APIs. The phone needs the Bluetooth HID Device profile (`profile_supported_hid_device`), and Android ends the connection when the app leaves the screen. Pair from the other device while the app is open.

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
- Theme is chosen right on the settings page: System default (the default; dark while the system's dark theme is on), Light or Dark, instead of the swipe-through theme picker on a page of its own. The launch window follows the system's dark theme too, so the app no longer opens with a light flash.
- Renamed to CM Files. Icons are 4.3's (cm-10.2): the glossy teal app, editor, settings and folder icons, which 4.4 had replaced with flat blue ones. The adaptive launcher icon is the 4.3 icon laid out like the stock Files icon: enlarged, running off the right and bottom with the ring whole, on teal. The title bar shows the plain 4.3 icon. All of these are exported at every density, up to xxxhdpi, from a vector redraw of the 4.3 icon kept in `CMFileManager/art/`. The settings, delete and print action icons 4.4 added are redrawn in the 4.3 Holo style the same way. 4.4's key and cloud (secure and remote storage) stay, with their folder badges centred on the folder and sized to it at every density.
- Settings pages open as screens of their own and slide in from the right, as in 4.4. Since Android 5 they were swapped in with a cross-fade, which drew two settings lists over each other.
- Version 2.1.0, with a changelog entry and About line for this port.
- Ported from CM 12.0/12.1 (Android 5.0/5.1), kept in the 4.4 look:

  | Upstream | Change |
  |---|---|
  | `87ae08de` `a52acddd` | Shell console without su: non-root devices get the shell console; root mode needs su (our run-time su lookup kept) |
  | `96f8e4ee` | `WRITE_MEDIA_STORAGE` for devices without root |
  | `e6dee74c` `879985ef` | Folder picking for other apps |
  | `010d820a` `ac0280f3` | Sort by size and by type |
  | `fe4789b4` | Don't copy a folder into itself |
  | `e3922e43` | USB OTG: follow media mounts, skip unmounted volumes |
  | `ac44c199` | Say when a copy fails for lack of space |
  | `7e13ec2f` `2ed5f893` `5911442c` `bd79d582` `2444ef32` | Cancel copies (faster nio copy); no partial file left behind |
  | `d0d367d2` | Right-to-left layouts; our older layouts converted the same way |
  | `58395bbe` and CM 12.1's search | Search results stream in while searching, with a file type tag and filter |
- Fixes from CM 13.0 and 14.1 (Android 6.0/7.1; 14.1 was the last branch):

  | Upstream | Change |
  |---|---|
  | `26fd0d7e` and its follow-ups | Runtime storage permission: setup waits for it; a denial offers to ask again or opens the app's settings (a Holo dialog, not CM 13's Snackbar) |
  | `56d14850` `65db0406` | toybox: `df -h` and its parser, so Disk usage reads right; our Android 10 command list kept |
  | `0c04e1da` | Mount lines with or without `on`/`type`; dump and pass read from `/proc/mounts` |
  | `358590de` `dd4956d3` `5d690ddc` `70addacb` `faa6c468` | CM 13.0's file type table (Opus, APE, MS Office, 7z, AMR, 3GP icon; unknown files are generic data) |
  | `e337edcb` `d027047f` `1ebecf92` `de3fb3d0` `2274d21b` | Rename on FAT storage; search fixes (bad results, Cyrillic names, spinner on failure) |
  | `a836aa8e` `901e396c` `740efc63` | Shell deadlock, null checks, editor race |
  | `5afe58bb` `825c86e9` `5042221d` `80077de4` `d686360e` | One actions dialog at a time; icon view and popups after rotation; popup height; word-wrap message |
  | `bbf22661` `029bcc59` `83abccb0` | Folder/file picker: read grant, permission request, no cursor types |
  | `a0cd1eeb` `bb9e0c53` and secure-storage menu fixes | No access-mode setting without root; settings refresh on return |
  | `52f0f09d` `1aea5a87` | Saved history: the drawer's History list survives quitting (folders, newest first, 50 kept; searches for the session), apart from the back stack |
  | `486c19ad` `d629b5aa` `7c7584cd` `59c9f191` `b0829d61` `85bde2ea` | Disk usage by file type: a background index of each storage volume colours the graph, with a legend ("Other" for files of no known type) |
  | `92ac0ff6` `95c92cbf` `ebddaa95` | Send is left out when no app takes the file (written into our 4.4 sharing code) |
  | `037d6356` `967dc870` `df97de0c` | Media scan covers a moved folder's contents; FAT renames ("foo." saved as "foo") and case-only renames |

  Left out: CM 13's Material styles and the modal loading dialog (4.4's inline spinner kept).
- Newer file types on top of CM 13.0's table: webp, heic/heif, avif, jxl; camera RAW (dng, arw, cr2/cr3, nef, raf, orf, rw2); dsf/dff, wv, mpc; mobi, azw3, fb2, cbz, cbr; subtitles (srt, vtt, ass/ssa, sub); md, yaml, toml, ini, sql and more source code; split APKs (apks, xapk, apkm), aab, obb; zst, lz4, br; gpx, kml/kmz, torrent, woff/woff2, sqlite, ovpn, pem, kdbx, odg. `ts` stays MPEG transport stream video.

- Network shares (Remote storage in the drawer): Windows shares (SMB 2/3), FTP, FTPS, SFTP and WebDAV over HTTP or HTTPS, to browse, copy, edit and open files in other apps. Each kind is a `RemoteBackend` in `console/remote`. A server whose certificate no authority vouches for can be trusted by its fingerprint, which is then the only one accepted.
- FTP server (Settings > FTP server): shares a folder with one login, on local networks only (never over mobile data), passive mode only, not encrypted.
- Archives are read and made by the app itself where it can reach the files: zip, jar, apk, 7z, tar with gzip/bzip2/xz/lzma/Z, and single compressed files. It can look inside them (apk too), open or extract single files, and use passwords: AES and old-style zips, 7z, and making AES-256 zips. The shell commands are kept for root's folders and rar.
- File properties show the SELinux context.

**Live wallpapers:**
- RenderScript graphics: Android 10's compiler rejects `#pragma stateStore/stateVertex(parent)`, so scripts ran with the default no-blend state (black squares around particles). Galaxy4, NoiseField and PhaseBeam now pass their `ProgramStore`/`ProgramRaster` to the script and bind them in `root()`.
- Phase Beam's colour settings: updated for the new `IWallpaperService.attach` and `IWallpaperConnection` methods, and given a dark theme parent (the labels were dark on dark).
- Basic (Polar Clock) is renamed to `com.android.wallpaper.classic`. `com.android.wallpaper` is ThemePicker now, and the clash hid it. Polar Clock is enabled.
- Polar Clock uses `Color.HSVToColor` (`HSBtoColor` is gone).
- Music visualisations 2–5 are enabled. 1 stays off, as Google's comment says.
- Magic Smoke isn't included: Google disabled it in 2014 (hidden APIs).
