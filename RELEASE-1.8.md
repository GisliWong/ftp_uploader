# FTP Uploader 1.8

## Camera key safety

- Consume unused camera key events inside FTP Uploader on every screen, including the down, up and repeat events. They no longer reach Android's default window key handler.
- Explicitly leave the Sony playback button (scan code 207) and MOVIE button (scan code 515) without an app action.
- Preserve the existing navigation, selection, shortcut, photo browsing and upload controls.
- Increment the camera app version to 1.8 so it can be installed as an update over version 1.7 signed with the same key.

This release addresses the reported A7R II behavior where pressing Playback or MOVIE inside FTP Uploader blanks the screen, displays a data recovery message and restarts the camera. Test the update on the intended camera before relying on the affected buttons. Physical power controls and firmware safety handling remain under camera firmware control.
