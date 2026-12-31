# Monolith

By TraceTec. It was called Tracegion until version 1.3.21, and still updates that app.

An Android TV home screen, modified from [Nuvio Launcher](https://github.com/Br0ck25/NuvioTVLauncher) by Br0ck25,
which is built on [NuvioPlusIPTV](https://github.com/homelessbrian/NuvioPlusIPTV) and
[NuvioTV](https://github.com/NuvioMedia/NuvioTV). Not affiliated with or endorsed by any of them.

It is a media player. It hosts nothing and comes with no channels, playlists or sources.

You can connect your own Google Drive so your TVs keep the same setup. The app only reaches its own files there.

[Privacy Policy](PRIVACY.md) · [Terms](TERMS.md)

## What was changed (from commit `51602ea`, December 29, 2026)

- Name, logo, icons, banners and start-up animation (`tools/tracegion/make_art.py` and `tools/tracegion/monolith` draw them)
- App ID `com.tracegion.launcher`, so it installs next to Nuvio and Nuvio Launcher
- The in-app updater looks at this repository's releases, never at Nuvio Launcher's. Builds made elsewhere have it off
- The Monolith theme, loading screen, sound effects and screensaver

Nuvio accounts, sync, add-ons and the sports data still come from the original projects' services.

## Build

- **On GitHub:** Actions, "Build Monolith", Run workflow. The APK is on the run's page.
- **On a computer:** `git submodule update --init --recursive`, then
  `./gradlew :app:assembleFullDebug -PdevAbi=arm64-v8a`. It needs a signing key: see `signingConfigs` in `app/build.gradle.kts`.

## License

GPL-3.0, like the original ([LICENSE](LICENSE)). If you give someone the APK, give them this source too.
Credits: [guide/credits.md](guide/credits.md). The previous README: [guide/archive](guide/archive/README-nuvio-launcher.md).
