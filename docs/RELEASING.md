# Releasing SemaPod

A release is a tag `vX.Y.Z` on GitHub. The workflow `.github/workflows/release.yml` checks the project, builds the
signed APK and publishes it with the notes from `docs/releases/vX.Y.Z.md`. Versions below 1.0 are marked as pre-releases.

## Once: the release key
The key signs every version; Android installs an update only with the same key. Keep it and its passwords safe and
outside Git (`*.jks` and `secrets.properties` are ignored). Losing it means users have to uninstall to update.

```bash
keytool -genkeypair -v -keystore semapod-release.jks -alias semapod -keyalg RSA -keysize 4096 -validity 10000
```

Locally, `secrets.properties` names it (see `secrets.defaults.properties`):

```properties
SEMAPOD_KEYSTORE=../keys/semapod-release.jks
SEMAPOD_KEYSTORE_PASSWORD=…
SEMAPOD_KEY_ALIAS=semapod
SEMAPOD_KEY_PASSWORD=…
```

On GitHub (Settings → Secrets and variables → Actions), as repository secrets:

| Secret | Value |
|---|---|
| `SEMAPOD_KEYSTORE_BASE64` | `base64 -i semapod-release.jks` |
| `SEMAPOD_KEYSTORE_PASSWORD`, `SEMAPOD_KEY_ALIAS`, `SEMAPOD_KEY_PASSWORD` | as above |
| `PODCAST_INDEX_API_KEY`, `PODCAST_INDEX_API_SECRET` | optional: without them the release has no Podcast Index search |

A key in an APK can be read out of it. Podcast Index keys are free and per app; use one made for the public release.

## Once: the repository
GitHub starts with one commit of the public copy (ADR-026); the private history stays where it is.

```bash
scripts/public_copy.sh ../semapod-public      # stops if anything private is left
cd ../semapod-public && git init -b main && git add -A && git commit -m "SemaPod 0.1.0"
git remote add origin git@github.com:<owner>/SemaPod.git && git push -u origin main
```

Later versions: make a new public copy and commit it over the previous one in that repository, so its history has
only public commits.

## Each release
1. `versionCode` +1 and `versionName` in `app/build.gradle.kts`; write `docs/releases/vX.Y.Z.md`.
2. Full check: `./gradlew assembleDebug test lint detekt ktlintCheck checkLicenseHeaders`.
3. Public copy and commit as above, then in the public repository: `git tag vX.Y.Z && git push origin vX.Y.Z`.
4. The workflow publishes the release; check the APK's certificate in its log and install it once on a phone.

## Support and source links
`gradle.properties`: `semapod.supportUrl` shows "Support SemaPod" in the app; `semapod.sourceUrl` the source link (the
release workflow sets it to the GitHub repository). `.github/FUNDING.yml` shows GitHub's "Sponsor" button.
