#!/usr/bin/env bash
# One-time: creates the connector signing key pair (ECDSA P-256).
#  - connector_private.pem  -> KEEP SECRET, never commit, back it up (separate from the APK keystore)
#  - connector_pubkey.pem   -> copy to app/src/main/assets/connector_pubkey.pem and rebuild the APK
set -euo pipefail
[ -e connector_private.pem ] && { echo "connector_private.pem already exists; refusing to overwrite"; exit 1; }
openssl ecparam -name prime256v1 -genkey -noout -out connector_private.pem
openssl ec -in connector_private.pem -pubout -out connector_pubkey.pem
chmod 600 connector_private.pem
echo "Done. Copy connector_pubkey.pem into app/src/main/assets/ and rebuild the APK."
