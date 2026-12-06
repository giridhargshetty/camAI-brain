# Release signing

Release APKs are signed with a private key that is **not** in this repository.
It is stored only as GitHub Actions secrets and in the owner's own backup.

| Secret | Contents |
|---|---|
| `CAMLINK_KEYSTORE_BASE64` | The keystore file (`camlink-release.jks`), base64-encoded |
| `CAMLINK_KEYSTORE_PASSWORD` | Its password (the key uses the same password; alias `camlink`) |

`release-cert-sha256.txt` holds the fingerprint of the release certificate. It is public
information. The workflow refuses to publish an APK whose signature doesn't match it.

**Keep a backup of the keystore and its password.** Android only installs an update signed with
the same key as the installed app. If the key is lost, every user has to uninstall and reinstall.

Builds made without the secrets (local builds, forks) are signed with the standard Android debug
key. They work, but can't install over an official release.

History: builds 3–16 were signed with a debug key that was kept in this repository. Build 17 was
skipped (no signing secrets yet), so build 18 is the first signed with the private key. Installing
it over build 16 or earlier needs a one-time uninstall.
