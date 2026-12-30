# Releasing MyTVPlayer

Releases are built and published by GitHub Actions (`.github/workflows/release.yml`). Each one is a GitHub Release with:
- `MyTVPlayer-<version>.apk`: for sideloading onto a TV box.
- `SHA256SUMS.txt`: the APK's checksum.

The app bundle Google Play wants (`MyTVPlayer-<version>.aab`) isn't published with the release. It is uploaded to Google Play's closed testing track (see **Google Play** below) and kept on the workflow run's page under **Artifacts** for 90 days.
- Release notes taken from this version's section of `CHANGELOG.md`, plus those of any versions since the last release
  that weren't released on their own.

## One-time setup: your own signing key

Android only installs an update if it is signed with the same key as the installed app. Development builds use a public key that is checked into the repo, so a real release needs a private key that only you hold.

1. **Create the key on your own computer.** You need Java's `keytool`, which comes with Android Studio or any JDK.
   ```sh
   keytool -genkeypair -v -keystore mytvplayer-release.jks -alias mytvplayer \
     -keyalg RSA -keysize 4096 -validity 10000
   ```
   It asks for a password and your name. **Back up the `.jks` file and the password somewhere safe.** Without them you can never update the app again.
2. **Add the key as two organisation secrets** under GitHub › TheITGuyGlobal › Settings › Secrets and variables ›
   Actions › New organization secret. Give each one access to the repositories of the apps that use this key.

   | Secret | Value |
   |---|---|
   | `RELEASE_KEYSTORE_1_BASE64` | the output of `base64 -w0 release.jks` (macOS: `base64 -i release.jks \| tr -d '\n'`) |
   | `RELEASE_KEYSTORE_1_PASSWORD` | the keystore password |

   This key is shared: MyTVPlayer and MyTVLauncher use key 1, and MyPlexPlayer uses key 2. The release finds the key's alias by itself. The keystore must hold one key, and
   the key's password must be the keystore password (which is what `keytool` makes).

Until these secrets exist, releases still build, but they are signed with the public development key and marked as test pre-releases.

> **Switching keys:** the first release signed with your key won't install over a build signed with the development key. Uninstall the old build once, then install the new one. That clears the app's settings and playlists, so add them again afterwards.

## Each release

1. **Bump the version** in `app/build.gradle.kts`: `versionCode` goes up by 1, and `versionName` gets the new number (e.g. `0.3.0`).
2. **Describe the changes** in a new `## 0.3.0` section at the top of `CHANGELOG.md`, written for the people using the app.
3. **Commit and push.**
4. **Start the release**, in either of these ways:
   - GitHub › Actions › **Release** › **Run workflow**, then pick the branch. This tags the commit `v0.3.0` for you.
   - Push the tag yourself: `git tag v0.3.0 && git push origin v0.3.0`. The tag must match `versionName`.
5. After about 10 minutes, the release appears under **Releases** on the repo page.

Versions starting with `0.` are marked as pre-releases. From `1.0.0` they are full releases.

## Sync between TVs: the Google client (one-time setup)
Settings › Sync between TVs signs in with Google and keeps watch progress in a MyTVPlayer folder in the user's own
Google Drive. The app needs a Google OAuth client for this. Without one, the app hides the setting.

1. **Google Cloud** ([console.cloud.google.com](https://console.cloud.google.com/)): create a project with a neutral
   name, so that MyPlexPlayer can later use the same one (with `drive.file`, Drive gives the app's files to the project, not to one app).
   Enable the **Google Drive API**.
2. **OAuth consent screen:** the app's name, a support email, the home page
   (`https://theitguyglobal.github.io/MyTVPlayer/`) and the privacy policy (`https://theitguyglobal.github.io/MyTVPlayer/privacy.html`).
   Add the scopes `openid`, `email` and `.../auth/drive.file`. Google refuses `drive.appdata` (the hidden app folder)
   for a TV sign-in, with `invalid_scope`. Google classes `drive.file` as non-sensitive, so only basic verification is
   needed. Publish the app ("In production"): while it is in "Testing", only test users can
   sign in, and their sign-in ends after 7 days.
3. **Credentials** › *Create credentials* › *OAuth client ID*, of type **TVs and Limited Input devices**.
4. **GitHub** › *Settings* › *Secrets and variables* › *Actions*: the secrets `MYTV_GOOGLE_CLIENT_ID` and
   `MYTV_GOOGLE_CLIENT_SECRET`. Google does not treat a TV client's secret as secret (it is in every copy of the app),
   but secrets keep it out of the repository.
5. **Play Console** › *App content* › *Data safety*: the app now shares "App activity: other actions" (watch progress)
   and the email address, only when the user turns on the sync, sent to the user's own Google Drive, encrypted in
   transit, and deletable by the user. Since 1.68.0, "Sync playlists too" (off by default) also sends the playlists with
   their logins there: check that the form still covers it.

For a debug build on your own computer, put `google.clientId=...` and `google.clientSecret=...` in `local.properties`.

## Google Play
Each release uploads its `.aab` to the closed testing track (**Closed testing - Alpha**), with its notes, cut to Play's 500-character limit, as "What's new". Play re-signs it with its own app-signing key, so Play installs and GitHub APK installs can't update each other. Pick one channel per device.

### One-time setup
1. **Google Cloud** (free, no billing needed): at [console.cloud.google.com](https://console.cloud.google.com/), create a project, enable the **Google Play Android Developer API**, create a service account (no roles) and download a **JSON key** for it.
2. **Play Console** › *Users and permissions* › *Invite new users*: the service account's email, with MyTVPlayer under *App permissions*, with **Release apps to testing tracks** and **Manage store presence** (for the Play listing workflow, see `store/README.md`).
3. **GitHub** › TheITGuyGlobal › *Settings* › *Secrets and variables* › *Actions*: an organisation secret
   `PLAY_SERVICE_ACCOUNT_JSON` holding the whole JSON file, which the apps share.

Without the secret (or for a build signed with the development key) the upload is skipped; upload the `.aab` from the run's Artifacts by hand instead.

If the upload fails after the GitHub release is published (e.g. Play answers "The service is currently unavailable"), run the **Play upload** workflow from the Actions tab with the release's tag (e.g. `v1.2.2`). It uploads that release's own bundle again, from its run's Artifacts (kept 90 days), with its "What's new"; the Release workflow itself won't run again for a version already released. If Play answers that the version code has already been used, the first upload did go through: check the release in Play Console instead.

### Repository variables (optional, same settings page, *Variables* tab)
- `PLAY_RELEASE_STATUS`: unset, each release goes to testers once Play has reviewed it. Set it to `draft` to check each one in Play Console and send it from there instead.
- `PLAY_NOTES_LANGUAGE`: the language of "What's new", `en-GB` unless set. It must be one of the store listing's languages.

A release reaches testers once Google has reviewed it, usually within a few hours. On a device, opening the Play Store
(or the app's page) makes it check for the update.

Moving a release from closed testing to production is done in Play Console.

## Amazon Appstore (Fire TV)
Amazon takes the release's APK (`MyTVPlayer-<version>.apk`, from the GitHub release), not the `.aab`. The **Amazon
upload** workflow (`amazon-upload.yml`, input `tag`, run on `main`) sends it with Amazon's App Submission API
(`.github/scripts/amazon-upload.py`, from MyPlexPlayer). The release does not run it.
- It replaces the APK's file in a new edit, which keeps the device list and the DRM answer. If Amazon refuses that, the
  run stops. "New file" then deletes the old APK from the edit and uploads the new one, but only the owner decides that.
  Amazon needs it for an APK whose minSdk is lower than the old one's: 1.71.0 (minSdk 25, for Fire OS 6) after version
  code 72 (minSdk 28), approved by the owner on 2026-12-30. The DRM question can then need an answer in the Developer
  Console (No), as the API cannot set it.
- Amazon makes a new file's device list itself, and turns on two car screens. "Devices off" turns them off again:
  `BMW 7 Series Theatre Screen; Stellantis (Jeep) - Wagoneer/Grand Wagoneer`. A replaced file keeps its list.
- It puts the same short notes as Play's "What's new" in each English listing's "Recent changes".
- "Update the listing" also sends the text in `store/listing`, and puts the pictures in `store/screenshots` in the
  place of all the listing's Fire TV screenshots.
- It submits the edit for Amazon's review. Untick "Submit for review" to leave the edit open, and check it in the
  Developer Console first. Then submit it there, or run the workflow again with "Use open edit" ticked.
- **The testing instructions for the reviewers are only in the Developer Console.** The API does not have them. The text
  is in `store/README.md`.

It needs three repository secrets, from the Developer Console's Apps & Services › API Access (a security profile for the
App Submission API): `AMAZON_CLIENT_ID`, `AMAZON_CLIENT_SECRET` and `AMAZON_APP_ID` (this app's own
`amzn1.devportal.mobileapp.…` id). Amazon re-signs the app, so an Amazon install and a GitHub or Play install cannot
update each other.
