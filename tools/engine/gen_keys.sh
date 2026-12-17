#!/usr/bin/env bash
# One-time: creates the ENGINE signing key pair (ECDSA P-256). Separate from the connector key and from the APK keystore.
#  - engine_private.pem -> KEEP SECRET, never commit, never paste in a chat. Store it ONLY as the GitHub secret ENGINE_SIGNING_KEY.
#  - engine_pubkey.pem  -> copy to app/src/main/assets/engine_pubkey.pem and rebuild the APK (public: safe to share/commit).
set -euo pipefail
[ -e engine_private.pem ] && { echo "engine_private.pem already exists; refusing to overwrite"; exit 1; }
umask 077
openssl ecparam -name prime256v1 -genkey -noout -out engine_private.pem
openssl ec -in engine_private.pem -pubout -out engine_pubkey.pem
echo "Done."
echo "1) Copy engine_pubkey.pem into app/src/main/assets/ (replace the placeholder) and push."
echo "2) Add the full text of engine_private.pem as a repository secret named ENGINE_SIGNING_KEY."
echo "3) Delete engine_private.pem from this computer after you have a safe backup (a password manager)."
