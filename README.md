# FTP Uploader for Sony A7R II

**English** · [简体中文](README_zhs.md)

Send original JPEG and Sony ARW files from a Sony A7R II to an Android phone over local Wi-Fi. After shooting, open FTP Uploader on the camera and select individual files, whole card folders, or everything still pending. Browse the received photos on the phone while the next batch arrives.

| App | Environment | Build output |
| --- | --- | --- |
| [FTP Uploader 1.6](app/src/main) | Sony A7R II (ILCE-7RM2) with PlayMemories Camera Apps (PMCA), API 10 | `dist/CameraUploader.apk` |
| [Photo Inbox 1.4](phone/src/main) · 相机收片 | Android 8.0 and later, API 26+ | `dist/PhotoInbox.apk` |

Both interfaces use Simplified Chinese. The camera's bitmap font covers its menus even on firmware with limited Chinese glyphs. Other camera models and firmware versions may behave differently.

**Use a trusted private network.** FTP sends the pairing code and photos in clear text. Keep the receiver off the public internet and stop reception when you finish.

## Phone layout in 1.4

The phone IP and pairing code each have their own row. The numbers adapt to the available width, and the receiver panel scrolls on short screens. On wider windows the photo gallery appears beside the controls. Tap **相册** to browse full screen and **接收** to return. During a transfer the receiver displays batch progress.

## First transfer

1. Build the two APKs below. Install `PhotoInbox.apk` on the phone. Use a data USB cable and a compatible [Sony-PMCA-RE](https://github.com/ma1co/Sony-PMCA-RE) installer to install `CameraUploader.apk` on the camera. Check that your camera and firmware support app installation first.
2. Connect both devices to the same Wi-Fi network or connect the camera to a **2.4 GHz** phone hotspot. If the camera cannot find it, register it in the camera's **Access Point Set.** menu and reopen the app.
3. On the phone, choose a local folder or keep the private inbox. Enable notifications if you want progress and a stop button while another app is open. Tap **开启接收** (Start receiving). If several IPs are available, select the one reachable from the camera using **切换网络** before starting.
4. On the camera, open **FTP Uploader** from the application list. Use **C1** for the phone IP, **C2** for the six-digit code and **Fn** to save each entry. The Wi-Fi row shows the camera's own address.
5. Use **C3** to select JPEG, RAW or both. Choose **开始上传** (Start upload), select a mode, then confirm the batch. Leave the phone receiver on to send more batches with the same code. A new code is generated when you restart reception.
6. Tap a photo to view it, swipe to browse, pinch to zoom, or use **导出原图** to export a copy. RAW preview availability depends on the embedded JPEG. The camera keeps the original even when a preview is unavailable.

## Camera controls

| Screen | Controls |
| --- | --- |
| Home | Use the wheel or arrows to move and the center button to confirm. **Fn** rescans. **C4** opens help. **MENU** asks before exiting. |
| Keypad | Arrows select keys, center enters a character, **C1/C2** move the cursor, **C4** deletes the preceding character, **Fn** saves and **MENU** discards edits. |
| 选图上传 · Select files | Left/right or dial moves between the six thumbnails. Up/down changes pages. Center toggles each file. JPEG and ARW count separately. |
| 按文件夹上传 · Select folders | Up/down or dial selects a card folder. Left/right changes pages. Center marks one or more folders. Date-based Sony folders show month and day. |
| 全部待传 · All pending | Review every pending file matching the current format filter. |
| Review and transfer | **Fn** reviews marked files or folders. Confirm **开始上传** to send. **MENU** or center during transfer offers continue, stop, or stop and exit. Transfer continues while the prompt is open. |

## Storage and progress

- **Private inbox** stores files in app data. Export important photos before uninstalling or clearing app data. **保存位置** changes the destination for future transfers while reception is stopped.
- **Selected folder** uses Android's folder picker. Choose a writable local directory that supports renaming. Sony date folders such as `10161228` keep their names. For a standard folder, `100MSDCF/DSC01234.JPG` shot on 28 December 2026 becomes `10061228/DSC01234.JPG`. The date comes from EXIF, then the camera file date, then the receiving day. The gallery includes the private inbox and date folders under the current selection.
- One receiver accepts one camera at a time on passive FTP port `2121`. The username is `camera`, the temporary code is the password and the remote directory is `/`. The camera saves the phone IP and code locally. Keep the code private.
- Only final confirmation submits a batch. The two apps negotiate `BATCH/1`. The camera sends `XBATCH` with an ID, count and byte total, waits for `READY`, then announces each file with `XFILE`. The phone checks the length and reports the saved count and cumulative bytes after committing each file. Older peers can use the original FTP flow with less progress detail.
- Batch progress resets for each task. The phone's session count continues until reception stops. Interrupted files can be retried. Completed files are remembered on the camera and skipped on later scans, including when the phone or folder changes. A conflicting name stops the batch. Check both devices if the connection drops during the final acknowledgment.

## Build and test

Use Python 3.11, JDK 21, Android SDK Platform 36 and Android SDK Build-Tools 36.0.0. Set `ANDROID_HOME` to the SDK directory and `JAVA_HOME` to the JDK, or put `adb` and the JDK tools on your PATH. Run these commands from the repository root. On systems with `python3`, substitute that command for `python`.

~~~sh
python build.py
python tools/run_tests.py
~~~

Use `python build.py app` or `python build.py phone` to build one APK. The build uses the installed Android tools directly and checks package metadata, signatures, alignment, and camera compatibility. It runs offline once prerequisites are installed.

**Keep `.keys/` private.** The first build generates `local.p12` and `local.pass`. Back up both outside Git and reuse them for updates. A build with another key cannot update an existing installation in place. Export private photos before any uninstall.

The [desktop checks](tests) cover phone layout sizing, camera controls, thumbnail extraction, date folders, real loopback transfers, cancellations, retries and multiple tasks per pairing. They require Python and the JDK only. Device-specific power management, Wi-Fi, keypad behavior and Android folder permissions still need hardware checks.

The generated artwork is included. After changing Chinese camera text, regenerate the font sheet and glyph table together with `python tools/camera_sheet.py`. Use `python tools/icons.py` for launcher artwork. Regeneration requires Pillow, fontTools and ImageMagick with the `magick` executable. See [artwork sources and licenses](tools/ui-source/README.md).

## Troubleshooting

- **No connection** — Check that the address belongs to the phone, both devices are reachable and the hotspot allows local traffic. Reopen reception after a network change and update the pairing code.
- **Background reception stops** — Allow background activity for Photo Inbox and check hotspot shutdown settings. Notifications make the service visible. Battery management can still interrupt it. The camera requests wakefulness during upload. For long sessions, check its power supply and power-save timer.
- **Save failed** — Check for duplicate names, folder permissions and available space. Leave room for one staged original as well as its destination copy. The per-file limit is 512 MiB. Replay setup under **帮助与关于 → 重新设置**.

## Project and licenses

Maintained by [Gisli](https://github.com/GisliWong). This independent project is free to use and unaffiliated with Sony. The maintainer receives no payment or benefit from sales. If you paid for the app, contact the seller.

Original code and artwork are under the [MIT License](LICENSE). The camera font uses [Noto Sans SC under SIL OFL 1.1](app/src/main/res/raw/font_license.txt). The [Lucide and Feather notices](app/src/main/res/raw/lucide_license.txt) cover the bundled icons. Thanks to [OpenMemories](https://github.com/ma1co/OpenMemories-Framework) and the [Sony PMCA community](https://github.com/ma1co/Sony-PMCA-RE) for the camera platform references.
