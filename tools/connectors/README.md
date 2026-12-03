# Signed connectors

A connector is a JSON recipe (data, not code) the app's fixed engine interprets: `http`, `rematch`, `extract`, `json`, `transform`.
Bundled ones live in `app/src/main/assets/connectors/` and are trusted because they are inside the signed APK.

## Updating a connector without a new APK
1. Once: `./gen_keys.sh`, put `connector_pubkey.pem` into `app/src/main/assets/` and rebuild the APK. Keep `connector_private.pem` secret.
2. Edit the JSON, raise its `"version"`, and raise the same number in `index.json`.
3. `./sign.sh connector_private.pem app/src/main/assets/connectors/x.json` (creates `x.json.sig`).
4. Commit `index.json`, the JSON and the `.sig` to `main`. In the app: Settings > Connectors > Check for updates.

The app rejects: bad signatures, versions not higher than the installed one, files whose id/version differ from the index,
and recipes that need a newer engine (it then asks for an APK update). Every request is limited to the connector's `allowedHosts`, https only.
