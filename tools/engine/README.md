# Engine pack (signed yt-dlp updates)

The app bundles a yt-dlp engine (youtubedl-android 0.18.1). The bundled copy ages quickly, so the app can replace
just the yt-dlp file with a newer one, but only when it is signed by a key that only the owner holds (D-037).

## Pieces

| Piece | Where | Role |
|---|---|---|
| `gen_keys.sh` | this folder | One-time: creates the ECDSA P-256 key pair on the owner's computer. |
| `engine_pubkey.pem` | `app/src/main/assets/` | Public key compiled into the APK. Currently a PLACEHOLDER, so engine updates are rejected until it is replaced. |
| `ENGINE_SIGNING_KEY` | GitHub secret | The private key text. Never committed, never pasted in a chat. |
| `engine-pack.yml` | `.github/workflows/` | Daily: takes the latest official yt-dlp stable release, checks it against the SHA2-256SUMS that yt-dlp publishes, runs `--version` in a clean environment, signs a small manifest, and publishes it. |
| Release `engine` | GitHub Releases (pre-release, never "latest") | Holds three assets: `yt-dlp`, `engine.json`, `engine.json.sig`. The in-app APK updater reads only `/releases/latest`, so this release never triggers an app update. |
| `EnginePack`, `EnginePackStore` | `app/src/main/java/com/hapiptube/app/data/engine/` | On the phone: download, verify, install, roll back. |

## What the app checks before installing

1. The signature over `engine.json` is valid for the public key inside the APK.
2. The version is newer than the engine that is actually running (an old signed pack replayed later is refused).
3. Size and SHA-256 of the downloaded file match the manifest.
4. After install, the engine runs and reports the same version; otherwise the previous copy is restored and that version is blocked.

Updates wait while a download is running, and one previous copy is kept for a manual rollback from Settings.

## Setup

Follow `ENGINE-KEY-SETUP.md` in the project root. Until it is done the engine stays at the bundled version.

## Trust note

The accepted risk is trusting official yt-dlp releases; the workflow verifies only the checksum yt-dlp publishes with them.
