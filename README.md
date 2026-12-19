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
- Phone app: UI scaffold exists; it currently expects a TV TCP receiver on port 47621, which still needs to be implemented and tested.
- Screen/camera casting and reverse TV mirroring: not implemented yet. These need a MediaProjection-based streaming pipeline and touch-control bridge; they are not represented as finished features.

## APK signing
Both applications are configured to use one permanent signing key whenever the four GitHub Actions secrets below are present:

- `ANDROID_KEYSTORE_BASE64`
- `ANDROID_KEYSTORE_PASSWORD`
- `ANDROID_KEY_ALIAS`
- `ANDROID_KEY_PASSWORD`

The keystore must remain private and backed up. Never commit it to this repository. GitHub Actions fails rather than publishing a newly signed APK if the secrets are missing.

The current previously published APKs were CI debug builds signed with the runner's temporary debug key. Moving to the permanent key therefore requires a one-time uninstall/reinstall of those existing installs. After installing the first permanent-key APKs, later builds can update them in place, provided the package IDs remain unchanged and versionCode increases.

## Build
GitHub Actions builds signed release APKs after the signing secrets are configured. Install the TV APK on the television and the Phone APK on the phone only after the receiver and protocol milestones are complete and tested.
