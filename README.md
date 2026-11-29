# StreamBridge TV

> **Your Media, Your Way**

Open-source Android TV streaming, media-server, and addon client built on [NuvioTV](https://github.com/NuvioMedia/NuvioTV) (GPL-3.0).

## Features

- **Android TV / Google TV UI:** Leanback-ready Compose TV interface with multi-profile support, custom home layouts, catalog management, and Focus/Launcher artwork customization.
- **Playback Engines:** Built-in Media3 ExoPlayer (with FFmpeg, AV1, MPEG-H, Dolby Vision / `libdovi` native support) and experimental `libmpv` playback, AFR matching, and subtitle auto-sync.
- **Addons & Plugins:** Stremio-compatible addon manager, JavaScript scrapers (`quickjs-android`), and in the `full` flavor, optional CloudStream `.cs3` extensions protected by explicit per-repository trust authorization and archive/SHA-256 validation.
- **Media Servers & Debrid:** Plex, Jellyfin, Emby, Real-Debrid, AllDebrid, Premiumize, TorBox, and Usenet streaming.
- **Tracking & Metadata:** TMDB, Trakt, Simkl, MDBList, IntroDB, and IMDb dataset integration.
- **Local Web Companion:** Manage addons, plugin repositories, custom posters, subtitle fonts, Usenet sources, and debrid formatting from your phone over LAN via QR code.

## Product Flavors

| Flavor | Application ID | Purpose |
| --- | --- | --- |
| `full` | `com.streambridge.tv` | Full sideload APK with JS/CloudStream plugins, in-app trailers, and SHA-256/signature-verified GitHub Releases updater (`sascio/StreamBridgeTV`). |
| `playstore` | `com.streambridge.tv.playstore` | Store-compliant build without external plugin execution or in-app APK self-updating. |

## Security & Fork Hardening

- **Independent Identity & Secrets:** Separate `com.streambridge.tv` application ID, `streambridge://` deep links, `StreamBridgeTV` client/User-Agent headers, and build-time / custom-server backend configuration with safe unconfigured guards.
- **Verified In-App Updates (`full`):** Enforces HTTPS-only GitHub Releases downloads, mandatory SHA-256 checksum validation, atomic `.part` file writes, and APK package name + signing-certificate verification before install.
- **Hardened CloudStream `.cs3` Loader (`full`):** Requires explicit per-repository user confirmation before downloading or loading `.cs3` bytecode, validates HTTPS transfers, SHA-256 checksums, ZIP bounds/Zip-Slip safety, `manifest.json` + `classes.dex`, and wipes disk artifacts on trust revocation.

## Building Locally

1. Copy `local.example.properties` to `local.properties` and fill in any optional API keys (`TMDB_API_KEY`, `TRAKT_CLIENT_ID`, `TRAKT_CLIENT_SECRET`, `SIMKL_CLIENT_ID`, etc.).
2. Fetch or verify native Usenet sidecar binaries if needed:
   ```bash
   python3 native/usenet/scripts/fetch_prebuilts.py
   python3 native/usenet/scripts/check_prebuilts.py
   ```
3. Run unit tests and build APKs:
   ```bash
   ./gradlew :app:testFullDebugUnitTest :app:testPlaystoreDebugUnitTest
   ./gradlew :app:assembleFullDebug :app:assemblePlaystoreDebug
   ```

## License & Attribution

StreamBridge TV is licensed under the **GNU General Public License v3.0 (GPL-3.0)** — see [LICENSE](LICENSE) and [NOTICE](NOTICE).  
Upstream core derived from [NuvioMedia/NuvioTV](https://github.com/NuvioMedia/NuvioTV) by Tapframe and contributors. See [Privacy Policy](docs/PRIVACY_POLICY.md) and [Branding](branding/README.md) for details.
