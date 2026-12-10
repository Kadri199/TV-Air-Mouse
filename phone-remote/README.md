# TV Air Mouse Remote (phone companion)

This is the first phone-side prototype for controlling the TV Air Mouse app over the local network.

## Current status
- Phone UI: TV IP, TCP port, pairing PIN, connection test, cursor/D-pad toggle, directional pad, OK, long OK, Back.
- Default TV address is prefilled as 192.168.100.6 for the current IRIS TV setup; it can be edited.
- The TV-side TCP bridge is **not implemented yet**, so this app cannot control the currently installed TV APK until a compatible TV-app update is installed.
- The current TV is in Android Recovery, so this companion APK alone cannot recover it.

## Wire protocol
The phone opens a TCP connection to the TV on port 37891, sends one UTF-8 JSON line:
`{"pin":"123456","command":"PING"}`
and expects one response line (`OK`, `ERR`, or a status message).

Commands planned: PING, TOGGLE_MODE, UP, DOWN, LEFT, RIGHT, OK, LONG_OK, BACK.

The TV app must generate/display a pairing PIN and validate it before accepting commands. The bridge should bind only to the local network and must not expose unauthenticated control.
