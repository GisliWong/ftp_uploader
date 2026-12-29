# FTP Uploader for Sony A7R II

**English** · [简体中文](README_zhs.md) · [Camera 1.8 release notes](RELEASE-1.8.md) · [1.7 / 1.5 release notes in Chinese](RELEASE-1.7-1.5.md)

Send original JPEG and Sony ARW files from a Sony A7R II to an Android phone over local Wi-Fi. Select individual files, whole card folders or every photo matching the format filter. You can send photos again at any time. The camera leaves the originals on the card untouched.

| App | Environment | Build output |
| --- | --- | --- |
| [FTP Uploader 1.8](app/src/main) | Sony A7R II (ILCE-7RM2) with PlayMemories Camera Apps (PMCA), API 10 | `dist/CameraUploader.apk` |
| [Photo Inbox 1.5](phone/src/main) · 相机收片 | Android 8.0 and later, API 26+ | `dist/PhotoInbox.apk` |

Both interfaces use Simplified Chinese. The camera's bitmap font covers its menus even on firmware with limited Chinese glyphs. Other camera models and firmware versions may behave differently.

**Use a trusted private network.** FTP sends the pairing code and photos in clear text. Keep the receiver off the public internet and stop reception when you finish.

## First transfer

1. Build the two APKs below. Install `PhotoInbox.apk` on the phone. Use a data USB cable and a compatible [Sony-PMCA-RE](https://github.com/ma1co/Sony-PMCA-RE) installer to install `CameraUploader.apk` on the camera. Check that your camera and firmware support app installation first.
2. Connect both devices to the same Wi-Fi network or connect the camera to a **2.4 GHz** phone hotspot. If the camera cannot find it, register it in the camera's **Access Point Set.** menu and reopen the app.
3. Open **相机收片** on the phone. The setup guide lets you choose a local folder or keep the private inbox. Allow notifications to see progress and a stop button while another app is open. On **传输** (Transfer), use **切换网络** to select the address reachable from the camera if several are available. Tap **开启接收** (Start receiving).
4. On the camera, open **FTP Uploader** from the application list. Use **C1** for the phone IP, **C2** for the six-digit code and **Fn** to save each entry. The Wi-Fi row shows the camera's own address.
5. Use **C3** to select JPEG, RAW or both. Choose **开始上传** (Start upload), select a mode and review the batch. Select **开始上传** again and press the center button to send. The same code works for multiple batches until you restart reception.
6. Open **相册** (Album) to filter by JPEG or RAW while reception continues. Tap a photo to view it, swipe to browse, double-tap or pinch to zoom, and use **导出原图** to export an original. Some RAW files have no preview. Back closes the viewer and then returns from the album to **传输**.

## Camera controls

The camera app handles its own navigation, selection and shortcuts. It consumes unused button events on every screen, including the Sony Playback button (scan code 207) and MOVIE button (scan code 515). These keys are not passed to the Android window's default handler. The camera firmware continues to manage its physical power controls and safety behavior. This fix addresses the reported A7R II behavior where pressing Playback or MOVIE in the app blanks the screen, displays a data recovery message and restarts the camera. Please verify the update on the intended camera.

| Screen | Controls |
| --- | --- |
| Home | Use the wheel or arrows to move and the center button to confirm. **Fn** rescans. **C4** opens help. **MENU** asks before exiting. |
| Keypad | Arrows select keys, center enters a character, **C1/C2** move the cursor, **C4** deletes the preceding character, **Fn** saves and **MENU** discards edits. |
| 选图上传 · Select files | Left/right or dial moves between photos. Up/down changes pages. Center toggles each file. JPEG and ARW count separately. You can select a file by name even without a preview. |
| 按文件夹上传 · Select folders | Up/down or dial selects a card folder. Left/right changes pages. Center marks one or more folders. Date-based Sony folders show month and day. |
| 全部上传 · Upload all | Review all matching files, including photos you have already sent. |
| Review | **Fn** reviews marked files or folders. **C3** or left/right changes how the phone handles matching names. Back returns to the selection and resets the policy to keep a copy. |

**Change the preview.** In **选图上传**, press the grid button at the center of the AF/MF/AEL lever ([control 10 in Sony's diagram](https://helpguide.sony.net/ilc/1520/v1/zh-tw/contents/TP0001100330.html)) or **C1** to cycle through six thumbnails, a large preview and twelve thumbnails. **C3** toggles between the large preview and your previous grid. The cursor and selections stay in place. Moving the outer lever has no effect. The app recognizes [the shared button's scan code 638](https://github.com/ma1co/OpenMemories-Framework/blob/master/stubs/src/main/jasmin/com/sony/scalar/sysutil/ScalarInput.j#L65-L69) as well as 532 and 533.

## Repeat uploads and stopping a batch

Update both apps for all three options. The choice on the review screen applies only to the current batch.

| Review screen option | What happens when the destination already has that filename |
| --- | --- |
| 保留副本 · Keep a copy (default) | The phone adds a number, for example `DSC01234_1.JPG`, then `DSC01234_2.JPG`. |
| 覆盖 · Replace | The phone checks the incoming file before replacing the old one. In a selected folder, the app may keep both copies if the storage provider cannot safely replace the file. |
| 跳过 · Skip | The phone checks the destination folder before the camera sends the photo. **A matching name is enough**, even when the size or contents differ. The phone counts skipped files separately. |

To finish the current photo before stopping, press **MENU** or the center button **on the camera**. Uploads continue while the prompt is open. Choose **停止并返回** (stop and return) or **停止并退出** (stop and exit). Wait for the phone to save the file and acknowledge it before turning off reception. Stopping on the phone or losing power or Wi-Fi can interrupt the current file. Check the album and select any remaining files again. Transfers do not resume automatically.

## Storage and progress

- **Private inbox** stores files in app data. Export important photos before uninstalling or clearing app data. While reception is stopped, **保存位置** changes the destination for future transfers. Existing files stay where they are.
- **Selected folder** uses Android's folder picker. Choose a writable local directory that supports renaming. Sony date folders such as `10161228` keep their names. For a standard folder, `100MSDCF/DSC01234.JPG` shot on 28 December 2026 becomes `10061228/DSC01234.JPG`. The date comes from EXIF, then the camera file date, then the receiving day. The gallery includes the private inbox and date folders under the current selection.
- One receiver accepts one camera at a time on passive FTP port `2121`. The username is `camera`, the temporary code is the password and the remote directory is `/`. The camera saves the phone IP and code locally. Keep the code private.
- Only final confirmation submits a batch. The phone advertises `BATCH/1`. The camera sends `XBATCH` with an ID, count and byte total, waits for `READY`, then sets `XPOLICY` to `COPY`, `REPLACE` or `SKIP`. It announces files with `XFILE` and can end a batch between files with `XSTOP`. Older receivers may support only basic FTP or limited conflict handling.
- The phone checks the length of each upload before acknowledging the save. Batch progress resets for each task. The phone's session count includes saved photos across batches until reception stops.

## Build and test

Use Python 3, JDK 21, Android SDK Platform 36 and Android SDK Build-Tools 36.0.0. Set `ANDROID_HOME` to the SDK directory and `JAVA_HOME` to the JDK, or put `adb` and the JDK tools on your PATH.

For the phone, install **Gradle 9.4.1** on your PATH or set `GRADLE_EXECUTABLE` to its executable. The [phone project](phone/build.gradle) uses Android Gradle Plugin 9.2.1, the Kotlin Compose compiler plugin, Jetpack Compose and Material 3. The first build needs Google Maven and Maven Central. Once the dependencies are cached, set `GRADLE_OFFLINE=1` to build offline.

Run these commands from the repository root. On systems with `python3`, substitute that command for `python`.

~~~sh
python build.py
python tools/run_tests.py
~~~

Use `python build.py app` for the camera alone. It uses the installed Android tools directly and needs no Gradle. Use `python build.py phone` to assemble the unsigned release under `phone/build` and sign it locally. The script checks package metadata, signatures and alignment before writing each APK to `dist/`.

**Keep `.keys/` private.** The first build generates `local.p12` and `local.pass`. Back up both outside Git and reuse them for updates. A build with another key cannot update an existing installation in place. Export private photos before any uninstall.

The [desktop checks](tests) require only Python and the JDK. They cover camera controls, thumbnail extraction, date folders, loopback transfers, repeat uploads, name conflicts, stops and retries. With a connected Android device or emulator, run `gradle -p phone connectedDebugAndroidTest` for the [Compose UI tests](phone/src/androidTest). The debug application ID ends in `.debug`. Power management, Wi-Fi, physical controls and storage permissions still need checks on the intended devices.

The generated artwork is included. After changing Chinese camera text, regenerate the font sheet and glyph table together with `python tools/camera_sheet.py`. Use `python tools/icons.py` for launcher artwork. Regeneration requires Pillow, fontTools and ImageMagick with the `magick` executable. See [artwork sources and licenses](tools/ui-source/README.md).

## Troubleshooting

- **No connection** — Check that the address belongs to the phone, both devices are reachable and the hotspot allows local traffic. Reopen reception after a network change and update the pairing code.
- **Background reception stops** — Allow background activity for Photo Inbox and check hotspot shutdown settings. Notifications make the service visible. Battery management can still interrupt it. The camera requests wakefulness during upload. For long sessions, check its power supply and power-save timer.
- **Save failed** — Check folder permissions and available space. Leave room for one staged original as well as its destination copy. The per-file limit is 512 MiB. If a replacement failed, look for a file beginning with `backup-` in the date folder. Stop reception to replay setup under **帮助与关于 → 重新设置**.

## Project and licenses

Maintained by [Gisli](https://github.com/GisliWong). This independent project is free to use and unaffiliated with Sony. The maintainer receives no payment or benefit from sales. If you paid for the app, contact the seller.

Original code and artwork are under the [MIT License](LICENSE). The camera font uses [Noto Sans SC under SIL OFL 1.1](app/src/main/res/raw/font_license.txt). The [Lucide and Feather notices](app/src/main/res/raw/lucide_license.txt) cover the bundled icons. Thanks to [OpenMemories](https://github.com/ma1co/OpenMemories-Framework) and the [Sony PMCA community](https://github.com/ma1co/Sony-PMCA-RE) for the camera platform references.
