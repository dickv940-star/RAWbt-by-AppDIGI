# RAWbt by AppDIGI

RAWbt is a browser-based thermal receipt/label editor and ESC/POS sender.

## Deploy
This repository is connected to Cloudflare Pages project `rawbt-appdigi`.
- Build command: none (static site)
- Output directory: repository root
- Production branch: `main`

## Browser and printer requirements
- The Bluetooth connection uses the Web Bluetooth API and therefore requires HTTPS and a compatible browser (typically Chrome/Edge on supported desktop or Android devices).
- Printer compatibility depends on the device exposing a supported BLE GATT service/characteristic and accepting ESC/POS raster commands. Not every Bluetooth printer uses the same protocol.
- iPhone/iPad Safari does not provide the Web Bluetooth API used by this app.
- USB, classic Bluetooth SPP, Wi-Fi and vendor-specific printer protocols are not implemented by this app.

## Offline notes
The application shell and same-origin JavaScript are cached by the service worker. PDF rendering and canvas export currently load PDF.js and html2canvas from cdnjs, so those functions require a network connection unless those libraries are later bundled locally.

## Privacy and cost
Image/PDF selection and canvas rendering are performed in the browser. The app does not require a paid printer API or a server-side printing service. Hosting uses the Cloudflare Pages free tier, subject to its current usage limits.
