# Reolink cameras without RTSP

Reolink's E1 and other small Wi-Fi cameras have no RTSP and no ONVIF. They only speak Reolink's own protocol, on TCP port 9000. `libnuvio_reolink.so` logs in to one camera on the home network and hands its H.264 or H.265 frames and AAC sound to `ReolinkPlayer.kt`, which decodes them. It is a program, not a library, like `native/dvr`: two Go libraries in one Android process crash, and the VPN (`vpn-android/native`) is one. Never load it into the app. It talks to nothing but the camera and writes no logs.

- `cam.go`: the connection, and what goes in and out (`ReolinkHelper`). The login goes in through its input, never the command line. When both of a camera's high-resolution places are taken it plays the low one.
- `sps/`: Reolink's H.264 header doesn't say that frames come in order, so decoders hold about seven back (0.45 s). This adds it.
- `baichuan/`: the protocol, unchanged from [reolinkproxy v0.2.10](https://github.com/shareed2k/reolinkproxy/tree/dc9ffd307721d576ad21904fc5f34a5371f25426/pkg/baichuan) (MIT, `licenses/`), without the files for functions we don't use. `devname.go` is ours: it asks for the camera's name (Find My Reolinks).

Tests: `go test ./...` here.
