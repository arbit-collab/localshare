# Changelog

## v1.1.2 - 2026-03-07
- Improved hotspot/offline reliability for join and reconnect.
- Stabilized multi-file transfer behavior.
- Fixed duplicate upload issue where one file could be sent multiple times.
- Fixed interrupted/incomplete downloads that caused preview/save failures.
- Increased transfer timeouts and added retry handling for upload/download.
- Host ending session now disconnects joiners cleanly with a prompt.
- File UI now uses Save-first behavior (Download button removed in chat/files views).
- Added GitHub Release asset for easy APK download.

Release:
- https://github.com/arbit-collab/localshare/releases/tag/v1.1.2

APK:
- https://github.com/arbit-collab/localshare/releases/download/v1.1.2/localshare-v1.1.2-hotspot-debug.apk

## v1.1.1 - 2026-03-07
- Hotspot join reliability improvements.
- Better host IP detection and fallback candidates.
- Join flow Wi-Fi checks and better connection retry behavior.
- Added chat actions (copy/reply/react) and upload progress UI.

## v1.1.0
- Initial shared build line for local hotspot messaging and file transfer.
