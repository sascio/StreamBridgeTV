# StreamBridge TV Brand Assets

Each generated asset has a specific surface role. Do not reuse an opaque plate asset on transparent UI overlays or splash layers.

## Master Assets (`branding/`)

| File | Purpose |
| --- | --- |
| `streambridge-launcher-1024.png` | Store / marketing launcher icon (rounded plate, full RGB). |
| `streambridge-mark-transparent.png` | Transparent icon glyph for overlays, splash, and adaptive foregrounds. |
| `streambridge-wordmark-1600.png` | Wide horizontal StreamBridge TV wordmark lockup (`1600x400`, transparent). |

## Android Drawable & Mipmap Assets (`app/src/main/res/`)

- `drawable-nodpi/app_logo_wordmark*.png` — In-app About, Home hero/header wordmarks and local web-config server header (`/logo.png`), plus theme variants (`gold`, `jade`, `rose_gold`, `arctic_blue`, `graphite`).
- `drawable-nodpi/app_logo_mark.png` — Android 12+ splash icon & transparent brand mark glyph.
- `mipmap-xhdpi/banner*.png` — Android TV leanback launcher banners (`320x180`, proportional icon + wordmark) plus theme variants.
- `mipmap-*/ic_launcher*.png` — Launcher icons & Appearance icon switcher previews across `mdpi`–`xxxhdpi` and theme variants.
- `drawable/ic_notification_streambridge.xml` — Monochrome notification small icon.
