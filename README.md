# TV Air Mouse — TV + Phone

This repository is being developed as two separate Android applications:

- `:app` — TV receiver / Air Mouse for Android TV.
- `:phone` — phone controller with touchpad, directional controls and mouse ON/OFF.

## Device target
TV: Iris 43Q4030, Android TV 14.
Phone: Android.

## Required behaviour
1. Pointer input is restricted to the registered TV remote or the paired phone. External keyboards must continue controlling Android TV normally.
2. Mouse ON/OFF from the phone; holding the TV remote OK for 5 seconds toggles mouse mode.
3. Phone screen casting in portrait and landscape.
4. Camera casting fullscreen in portrait and landscape.
5. TV-to-phone screen mirroring with touch input relayed back to the TV.
6. Remote directional hold moves the pointer at constant speed; a short OK press performs one click.

## Current implementation status
- TV remote registration and input-device filtering: implemented in the TV prototype; requires testing on the actual Iris remote.
- Constant-speed remote movement: implemented in the TV prototype.
- Five-second OK toggle and single-click short press: implemented in the TV prototype.
- Phone app: pairing discovery (UDP 47622), TCP pairing/control (port 47621), touchpad, D-pad, mouse ON/OFF and updater are implemented. The TV receiver starts when the TV Accessibility Service is enabled; this end-to-end flow still needs real-device testing.
- Phone screen casting: initial MediaProjection capture and JPEG-over-TCP receiver implemented on a dynamically negotiated TCP port (discovered over the existing UDP 47622 pairing channel); portrait/landscape follows the phone display. Requires real-device validation, especially Android background/projection restrictions.
- Phone camera casting: initial Camera2 JPEG stream for front/rear camera implemented over the same dynamically negotiated TCP receiver. Requires validation against the phone camera HAL; continuous JPEG output varies by device.
- Reverse TV mirroring and touch relay: not implemented.

## APK signing
Both applications are configured to use one permanent signing key whenever the four GitHub Actions secrets below are present:

- `ANDROID_KEYSTORE_BASE64`
- `ANDROID_KEYSTORE_PASSWORD`
- `ANDROID_KEY_ALIAS`
- `ANDROID_KEY_PASSWORD`

The keystore must remain private and backed up. Never commit it to this repository. GitHub Actions fails rather than publishing a newly signed APK if the secrets are missing.

Older APKs from the early prototype may have been signed with a temporary debug key and may require one uninstall before switching to the permanent key. Current release APKs are signed with the permanent key. Later builds can update in place as long as the package IDs and signing key remain unchanged and versionCode increases.

## Build
GitHub Actions builds signed release APKs after the signing secrets are configured. Install the TV APK on the television and the Phone APK on the phone only after the receiver and protocol milestones are complete and tested.
