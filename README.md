# TV Air Mouse

A minimal native Android TV starter project using Kotlin and an AccessibilityService.

## Features in this first prototype
- D-pad moves an on-screen cursor.
- Held directional keys accelerate movement (subject to the remote's key-repeat behavior).
- OK/Enter performs an accessibility tap at the cursor.
- Holding OK performs a long-press gesture.
- Back, Home, volume and unrelated remote keys are passed through.

## Important limitations
- Android accessibility gestures are not identical to a hardware mouse. Some apps, protected screens, video players, and DRM interfaces may block or ignore them.
- A long press is not a guaranteed right-click; the target app decides how it responds.
- Key filtering and overlay behavior vary by TV manufacturer and Android build. Test on the actual TV.
- This prototype does not yet include an in-app speed slider, cursor hide/show toggle, or boot auto-start.

## Build
1. Install Android Studio (free) with Android SDK Platform 35 and JDK 17.
2. Open this folder in Android Studio and allow Gradle sync.
3. Build > Build Bundle(s) / APK(s) > Build APK(s).
4. Install the generated APK on the Android TV.

## Enable
1. Launch TV Air Mouse.
2. Choose "Enable Air Mouse".
3. Find TV Air Mouse in Accessibility settings and enable it.
4. Return to the home screen. Use the D-pad to move and OK to tap.

Package: `dz.kadri.tvairmouse`
