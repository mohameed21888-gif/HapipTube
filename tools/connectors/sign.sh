#!/usr/bin/env bash
# Usage: sign.sh path/to/connector_private.pem path/to/connector.json
# Writes <connector.json>.sig (base64 DER ECDSA over the exact bytes of the file).
set -euo pipefail
key="$1"; file="$2"
openssl dgst -sha256 -sign "$key" "$file" | base64 -w0 > "$file.sig"
echo "Signed: $file.sig"
