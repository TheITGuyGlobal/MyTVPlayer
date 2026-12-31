# Store listings

Everything for MyTVPlayer's Google Play and Amazon Appstore (Fire TV) listings: graphics, screenshots and the text to
paste in.

## Graphics

| File | Play Console field | Size |
|---|---|---|
| `graphics/icon-512.png` | App icon | 512 × 512, 32-bit PNG |
| `graphics/feature-graphic-1024x500.png` | Feature graphic | 1024 × 500, 24-bit PNG |
| `graphics/tv-banner-1280x720.png` | Android TV banner | 1280 × 720, 24-bit PNG |
| `screenshots/*.png` | Android TV screenshots (8 at most) | 1920 × 1080, 24-bit PNG |
| `screenshots-phone/*.png` | Phone screenshots (8 at most) | 1080 × 1920, 24-bit PNG |
| `screenshots-tablet/*.png` | 7-inch and 10-inch tablet screenshots (8 at most for each) | 2560 × 1440, 24-bit PNG |

For the **Amazon Appstore** (Fire TV):

| File | Amazon Developer Console field | Size |
|---|---|---|
| `graphics/tv-banner-1280x720.png` | Fire TV app icon | 1280 × 720 |
| `graphics/fire-tv-background-1920x1080.png` | Background image (shown behind the app's details, so no text) | 1920 × 1080 |
| `screenshots/*.png` | Fire TV screenshots (3 to 10) | 1920 × 1080 |
| `graphics/amazon-icon-114.png`, `graphics/amazon-icon-512.png` | Small and large icons, if the console asks for them | 114 × 114, 512 × 512 |

Every file is a 24-bit PNG (no transparency) except Play's `icon-512.png`, which is 32-bit as Play asks.

They're drawn by the app itself (`app/src/test/.../ui/StoreAssetsTest.kt`), with invented channels and programmes, so
they never show a real broadcaster or programme. The clock shows the evening, whenever they are made. The channel logos are original, drawn by `demo-logos.py`. The movies
and series are the Blender Foundation's open movies, with their posters and stills, which are licensed CC BY. If a store asks, or the
listing has room, credit them: "Movie and series art © Blender Foundation and the films' artists (Big Buck Bunny,
Elephants Dream, Sintel, Tears of Steel, Cosmos Laundromat, Charge, Caminandes), CC BY 3.0/4.0, cropped. Credits: https://github.com/TheITGuyGlobal/MyTVPlayer/blob/main/app/src/test/resources/demo-art/CREDITS.md". To make them again after the app's look changes:

```
./gradlew :app:cleanTestDebugUnitTest :app:recordRoborazziDebug --tests '*StoreAssetsTest*' -PstoreAssets --no-build-cache
```

Without `--no-build-cache`, Gradle can bring back the pictures of an earlier run.

## Send them to the stores

Start these workflows from the Actions tab, on `main`:

- **Play listing** (`play-listing.yml`) puts the TV, phone and tablet screenshots in the place of those in Play. The
  tablet set goes to both the 7-inch and the 10-inch field. Tick "text" to send the app name and the two descriptions too.
  - It writes en-GB, and the app's default language in Play Console if that is another. The other languages, the video
    and the graphics stay as they are.
  - Play reviews the change before it shows.
- **Amazon upload** (`amazon-upload.yml`), with "Update the listing" ticked: see RELEASING.md › Amazon Appstore.

## Privacy policy

`docs/privacy.html`, published with GitHub Pages at **https://theitguyglobal.github.io/MyTVPlayer/privacy.html**.

## Listing text

The text is in `listing/`, for Google Play and the Amazon Appstore:

| File | Field | Limit |
|---|---|---|
| `listing/title.txt` | App name (Amazon: title) | 30 characters |
| `listing/short-description.txt` | Short description | 80 characters |
| `listing/full-description.txt` | Full description (Amazon: long description) | 4000 characters |
| `listing/amazon-bullets.txt` | Amazon product feature bullets, one on each line | 5 bullets |
| `listing/amazon-keywords.txt` | Amazon keywords, with commas between them | single words |

**Category:** Play: Video Players & Editors. Amazon: Photos & Video › Video Player. (Amazon refused "Movies & TV - On-Demand Movie Streaming" on 2026-12-31: the app has no films of its own.)

**Art credit** (add it at the end of the full description if the store has room): see [Graphics](#graphics).

## Play Console answers

- **Data safety:** *No data collected* and *No data shared*.
  - Logins and history stay on the device.
  - The app talks directly to the services the user adds.
  - Nothing reaches the developer.
  - Play doesn't count data handled only on the device, or sent directly to services the user chooses, as
    "collected".
- **Ads:** No ads.
- **Content rating:** answer for a media player with no built-in content.
  - It shows whatever the user's own service provides.
  - It has no user-to-user features.
- **Target audience:** 18+ (or 13+), not directed at children.
- **App access:** reviewers need a playlist to test with. Tell them to choose **Add my TV provider** on the first
  screen. Give them an M3U playlist address to enter there.
- **Android TV:** the app declares `LEANBACK_LAUNCHER` and a TV banner, and doesn't require a touchscreen. Opt in to
  Android TV under *Advanced settings › Form factors*.

## Amazon Appstore answers

- **App file:** the APK from the latest GitHub release (https://github.com/TheITGuyGlobal/MyTVPlayer/releases/latest), for example `MyTVPlayer-1.8.16.apk`.
  - Amazon also accepts the `.aab`, but the `.aab` is only a run artifact, and only the owner can download it.
  - Amazon removes the developer's signature and signs the app with its own key.
- **Apply Amazon DRM:** No. The app is free and open source.
- **Supported devices:** Fire TV devices only. Untick the Fire tablets. Fire OS 6, 7 and 8 devices can run the app (Android 7.1 and later). Vega OS devices cannot run Android apps.
- **Pricing and availability:** free, in all countries that the console offers.
- **In-app items and ads:** none.
- **Content rating:** "None" for each subject.
  - The app is a media player with no content of its own.
  - It shows only what the user's own service provides.
  - It has no user-to-user features, no purchases and no location sharing.
- **Privacy labels:** no data collected and no data shared. Logins and history stay on the device.
- **Privacy policy URL:** https://theitguyglobal.github.io/MyTVPlayer/privacy.html
- **Testing instructions for the reviewers** (only in the console: Amazon's API does not have this field):

```text
MyTVPlayer is a media player only. It does not provide any channels, movies or series.

To test it, you need your own IPTV provider: an Xtream Codes login (server address, username and password) or the address of an M3U playlist. We do not supply a test account.

1. Open the app and choose "Add my TV provider".
2. Choose the type of login, enter your provider's details and save.
3. The channels, the TV guide, movies and series of your provider then show.

The app needs no account of its own. It has no ads and no purchases.
```
