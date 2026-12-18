# RAWbt by AppDIGI

RAWbt is a browser-based thermal receipt/label editor and ESC/POS sender, with a native Android companion app.

## Web deployment
- Cloudflare Pages project: `rawbt-appdigi`
- Build command: none (static site)
- Output directory: repository root
- Production branch: `main`
- Web URL: https://rawbt-appdigi.pages.dev

## Android app
The `android/` directory contains the native Android host.
- Receives PDF and image files through Android Share / Open With intents.
- Uses Android BLE APIs for compatible ESC/POS Bluetooth LE printers (the embedded WebView does not provide Web Bluetooth).
- Registers a RAWbt Thermal Printer target with Android Print Service. After installation, enable **RAWbt Thermal Print Service** in Android Settings → Connected devices (or Connection preferences) → Printing. Connect a supported printer once in RAWbt before selecting RAWbt in the system print dialog.
- PDF and image files shared from marketplace apps are handed into the RAWbt editor as the selected file.
- Minimum Android: 8.0 (API 26).
- GitHub Actions builds a debug APK for direct testing and a release AAB artifact. The release AAB from this workflow is unsigned; Play Store upload requires signing with the developer's private upload key.

## Build artifacts
Open GitHub Actions → **Build RAWbt Android** → latest successful run → Artifacts → `rawbt-android-build`.

## Browser and printer requirements
- The web version uses Web Bluetooth and therefore requires HTTPS and a compatible browser (typically Chrome/Edge on supported desktop or Android devices).
- The Android version uses native BLE APIs. Printer compatibility depends on a BLE GATT write characteristic and ESC/POS raster support. Not every Bluetooth printer uses the same protocol.
- iPhone/iPad Safari does not provide the Web Bluetooth API used by the web app.
- Bluetooth Classic/SPP, USB, Wi-Fi and vendor-specific protocols are not automatically supported.

## Offline notes
The application shell and same-origin JavaScript are cached by the service worker. PDF rendering and canvas export currently load PDF.js and html2canvas from cdnjs, so those functions require a network connection unless those libraries are later bundled locally.

## Privacy and cost
File selection and image/PDF rendering are performed on the device/browser. No paid printer API or server-side printing service is required. Hosting/builds use free tiers and GitHub Actions free allowance, subject to current usage limits.
