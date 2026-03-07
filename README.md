# LocalShare (Offline Hotspot LAN)

Android app for file sharing, room chat, and JSON note exchange over a **local Wi-Fi hotspot network** with **no internet required** and **no Bluetooth**.

## Latest Release
- Version: **v1.1.2**
- Release: https://github.com/arbit-collab/localshare/releases/tag/v1.1.2
- APK: https://github.com/arbit-collab/localshare/releases/download/v1.1.2/localshare-v1.1.2-hotspot-debug.apk
- Release notes are also tracked in CHANGELOG.md.

## Stack
- Kotlin + Jetpack Compose
- Min SDK 26, target SDK 35
- Ktor embedded server (Host mode)
- Ktor client + WebSocket (Join mode)
- Room database (messages, notes, files, transfer metadata)
- Foreground Service for hosting

## Features Implemented
- Session name lock at startup (name is fixed for that app session)
- One-to-one peer messaging and file sharing (target specific peer)
- Group messaging/file sharing to all connected peers
- Host duplicate-message guard via envelope-id dedupe
- Host/Join roles
- Pairing via QR payload (`LOCALSHARE|http://<ip>:<port>|<token>`) and manual IP/port/token
- Host helper for likely LAN IP suggestions
- Room chat over WebSocket (`/ws/chat`)
- Local chat persistence in Room
- File upload/download endpoints:
  - `POST /upload`
  - `GET /files`
  - `GET /files/{id}` (with HTTP Range support)
- Transfer list with progress/speed/ETA metadata
- JSON notes endpoints:
  - `POST /notes`
  - `GET /notes`
- Pair-token auth via `X-PAIR-TOKEN`
- Foreground host notification: "Local Share is hosting"
- SAF support:
  - pick files (`OpenDocument`)
  - save received file to user-selected destination (`CreateDocument`)

## Project Structure
- `app/src/main/java/com/example/localshare/data/network`: Ktor host/client, QR and network helpers
- `app/src/main/java/com/example/localshare/data/db`: Room entities/DAO/database
- `app/src/main/java/com/example/localshare/data/repo`: app repository + host manager
- `app/src/main/java/com/example/localshare/service`: foreground host service
- `app/src/main/java/com/example/localshare/ui`: nav + viewmodel + Compose screens

## Build / Run
1. Open `localshare` in Android Studio (Hedgehog+ recommended).
2. Let Gradle sync and download dependencies.
3. Run on Android 8.0+ devices.

## Two-Phone Hotspot Test
1. Phone A: enable **Mobile Hotspot**.
2. Phone B: connect to Phone A hotspot (ignore internet status).
3. Launch app on both phones.
4. On Phone A:
   - Home -> Host
   - Keep default port `8080` or choose another
   - Set token
   - Tap **Start Host**
   - Show QR on screen
5. On Phone B:
   - Home -> Join
   - Scan QR or manually enter host IP + port + token
   - Tap **Connect**
6. Verify:
   - Chat messages appear in room `main`
   - Send JSON notes in Notes screen
   - Upload from Files screen and download on the other device
   - Use "Save to Downloads" (SAF destination picker)

## Manifest / Permissions
Declared in `AndroidManifest.xml`:
- `INTERNET`
- `ACCESS_NETWORK_STATE`
- `ACCESS_WIFI_STATE`
- `CHANGE_WIFI_STATE`
- `FOREGROUND_SERVICE`
- `FOREGROUND_SERVICE_DATA_SYNC`
- `POST_NOTIFICATIONS`
- `CAMERA` (QR scan)

## Notes
- Transport security currently uses pairing token auth.
- AES-GCM encryption is not enabled yet, but architecture isolates networking so encryption can be layered later.
- Host reliability is tied to foreground service lifecycle.



