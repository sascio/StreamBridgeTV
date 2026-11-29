# StreamBridge TV Privacy Policy

**Last updated:** 2026-11-29  
**Project repository:** [https://github.com/sascio/StreamBridgeTV](https://github.com/sascio/StreamBridgeTV)

StreamBridge TV is a local-first, open-source Android TV application forked from NuvioTV and licensed under the GNU General Public License v3.0.

## 1. Local Storage by Default
Your addons, plugin repositories, user profiles, watch history, library bookmarks, subtitle styling, player preferences, and third-party API/debrid keys are stored locally on your Android TV device unless you explicitly configure a self-hosted or custom sync backend.

## 2. Optional Custom Sync Backend
StreamBridge TV ships without hardcoded upstream telemetry or proprietary sync credentials. Sync, authentication, and Watch Party features only connect to a backend when you explicitly supply `SUPABASE_URL` / `SUPABASE_ANON_KEY` at build time or connect a custom server in Settings.

## 3. Third-Party Services & Integrations
When you choose to sign in or enable third-party integrations, your device communicates directly with those services under their respective privacy policies:
- **Metadata & ratings:** TMDB, IMDb public datasets, MDBList, IntroDB
- **Tracking & watch history:** Trakt, Simkl
- **Debrid & media servers:** Real-Debrid, AllDebrid, Premiumize, TorBox, Plex, Jellyfin, Emby, Usenet indexers/servers
- **User-configured Stremio addons & local JS scrapers**

## 4. CloudStream External Extensions (`.cs3`, `full` build only)
External CloudStream (`.cs3`) repositories provide compiled Android DEX plugins. StreamBridge TV:
- Never downloads or executes `.cs3` archives without your explicit per-repository authorization.
- Enforces HTTPS-only transfers, archive integrity / Zip-Slip / Zip-bomb checks, and SHA-256 verification (when hashes are published) before loading code.
- Deletes downloaded `.cs3` files when repository trust is revoked or the repository is removed.

## 5. In-App Self-Updater (`full` build only)
When checking for updates on the `full` distribution flavor, StreamBridge TV queries GitHub Releases for `sascio/StreamBridgeTV`. Release downloads require HTTPS, a published SHA-256 digest verification, and an Android package name and signing-certificate match before invoking installation.

## 6. No Hidden Analytics
StreamBridge TV includes no third-party advertising SDKs, behavioral analytics, or hidden telemetry.
