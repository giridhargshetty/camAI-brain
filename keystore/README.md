# Signing key

`camlink.keystore` signs every CamLink build: local builds and GitHub Actions releases.
Android installs an update only if it is signed with the same key as the installed app,
so this key has to stay the same.

It is an Android **debug** key (store and key password `android`, alias `androiddebugkey`).
It is the key that signed the first builds you installed, so updates install over them.

**What keeping it in the repo means:** anyone who can read the repo can sign an APK that your
phone would accept as a CamLink update. In practice the app only downloads updates from this
repo's releases, so that matters only if someone can also publish releases here, or gets you to
install their APK by hand.

**To switch to a private key later:**
1. Create a new keystore.
2. Store it as GitHub Actions secrets.
3. Point `signingConfigs` in `app/build.gradle.kts` at it.
4. Uninstall and reinstall CamLink once.
