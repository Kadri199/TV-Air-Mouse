# TV Air Mouse — TV + Phone Remote

Two Android applications are being developed in this repository:

- `:app` — TV receiver / Air Mouse for Android TV.
- `:phone` — phone remote with touchpad, D-pad, cursor controls and text entry.

## Current development branch
`feature/two-app-remote-cast`

## Planned connection
Both devices use the same local Wi-Fi network. The phone connects to the TV receiver on TCP port 47621. Pairing/authentication and automatic discovery are required before production use.

## Important
The current phone module is an early UI and TCP-client scaffold. It is not yet a finished remote: the TV-side network receiver, secure pairing, reliable D-pad/text injection and media/screen casting still need implementation and device testing. Android does not permit a normal app to silently inject arbitrary keyboard events into other apps; accessibility/IME integration and user-granted permissions are required.

## Casting plan
- DLNA/HTTP media casting can be implemented as a receiver feature.
- Full phone screen mirroring requires a MediaProjection consent flow and a compatible TV-side streaming receiver; it is a separate milestone from remote control.
