<a href="https://github.com/TheITGuyGlobal/MyTVPlayer/releases">
  <img width="200" alt="get it on github" src="https://github.com/user-attachments/assets/53812976-a0f8-4e6d-bd46-3bc47a19ebdb" />
</a>

Download the APK from [Releases](https://github.com/TheITGuyGlobal/MyTVPlayer/releases) and sideload it.

<a href="https://play.google.com/store/apps/details?id=com.biskyt.mytvplayer" />
  <img width="200" alt="get it on google play" src="https://github.com/user-attachments/assets/5b4c45ca-ab6d-4a9b-8f7e-cee1de27d438" />
</a>

MyTVPlayer is currently in closed testing on Google Play. You need to join the google group to get access to it in the play store:

1. [Join the group](https://groups.google.com/g/biskyt-apps-beta) → 2. [Accept the test](https://play.google.com/apps/testing/com.biskyt.mytvplayer) → 3. [Install from Play](https://play.google.com/store/apps/details?id=com.biskyt.mytvplayer)


# MyTVPlayer

A light, easy to use, free and open-source TV player for Android TV and Fire TV (Android 7.1 and later, so Fire OS 6 too),
phones and tablets. Use it with your own TV service provider: the app contains no content.

Every feature is free. There are no ads, no tracking and no accounts.

**Main features**

- **Lightweight**: a small download that stays fast on low-cost TV sticks, even with thousands of channels.
- **Free**: every feature, with no ads, no tracking and no data collection.
- **Easy to use**: made for the TV remote. Also has a touch interface for phones and tablets.
- **Custom TV guide sources**: if your provider's guide is not complete, add more guide sources. MyTVPlayer matches them
  to your channels automatically, and has manual overrides.
- **Your own provider**: add your provider's Xtream Codes login or M3U playlist.
- **Live TV, movies, series and catch-up TV** in one app.

**Other features**

- **Timeshift TV**: rewind live TV (requires your TV provider to support the catch-up feature).
- **Continue watching**: pick up where you left off in episodes and movies, right from the home screen.
- **Watchlist**: put films and series in your watch list, and see their new episodes on the Home screen when they air.
- **Countries and languages**: choose the ones that you want, so that large playlists stay quick.
- **Quick search**: one search for channels, TV programmes, movies and series.
- **HDMI pass through audio**: hand off audio decoding to your soundbar or receiver to support advanced audio formats.
- **Backup and sync**: back up your settings, and sync watch status, favourites and playlists between devices. The sync
  uses your own Google Drive, and is off unless you turn it on. [How it works, and your privacy](#sync-between-tvs-optional).
- **Launcher integration**: provides play next and channel rows to launchers that support this feature.
- **Optional TMDB integration**: add your own TMDB API key to get enhanced metadata for shows and movies.

MyTVPlayer is a player only. It does not provide any channels, movies or series. You need your own TV provider's login
or playlist. Only use services that you have the right to watch.

![Home](store/screenshots/1-home.png)

| | |
|---|---|
| ![Live TV](store/screenshots/2-live-tv.png) | ![TV guide](store/screenshots/3-tv-guide.png) |
| ![Catch-up](store/screenshots/4-catch-up.png) | ![Movies](store/screenshots/5-movies.png) |

**On a phone**

| | | | |
|---|---|---|---|
| ![Home on a phone](store/screenshots-phone/1-home.png) | ![Live TV on a phone](store/screenshots-phone/2-live-tv.png) | ![TV guide on a phone](store/screenshots-phone/3-tv-guide.png) | ![Movie details on a phone](store/screenshots-phone/5-movie-details.png) |

**On a tablet**

| | |
|---|---|
| ![TV guide on a tablet](store/screenshots-tablet/3-tv-guide.png) | ![Series details on a tablet](store/screenshots-tablet/6-series-details.png) |

<sub>Demo channels and logos are invented. Movies and series: the Blender Foundation's open movies, CC BY 3.0/4.0,
cropped ([credits, with each image's author and licence](app/src/test/resources/demo-art/CREDITS.md)).</sub>

## Features

### Live TV and the TV guide
- **Channel list** with logos and what's on now and next, or a **full TV guide grid**: switch between them with one
  press.
- **Categories grouped by country and language** (from names like `UK |` or `FR:`, or a playlist's `tvg-country` and
  `tvg-language`). Pick the ones you want, or select all or none in one go, and only those are downloaded, so even
  very large playlists stay quick. Hide any category you don't need.
- **Filter by name or number**, or type a channel number on the remote to jump straight to it.
- **Home** shows your favourite channels with what's on now, recently watched channels and what you're part-way
  through.
- **Search** everything at once: channels, what's on TV now and later, movies and series.
- The remote's **Guide** button opens the TV guide from anywhere.

### TV guide matching
![TV guide matching](store/screenshots/6-guide-matching.png)

- Channels are matched to their guide automatically, including tricky names: misspellings, "HD/FHD" tags, US call
  signs and state names.
- Add your provider's guide, free guides for 75 countries ([iptv-epg.org](https://iptv-epg.org)) or any XMLTV
  address.
- **Manual overrides**: for any channel, pick its guide from ranked suggestions or search every guide channel, and
  set a time shift. Your choices are kept when the playlist updates.
- **Match channels without a guide** finds guides for the channels that still have none.
- **Guide order**: put a playlist's guides in order with Move up and Move down. When two guides both have a channel,
  the guide higher in the list is used.

### Catch-up TV
- A **Catch-up** tab lists those channels by category; a small ⟲ mark shows them everywhere else too.
- Browse the last few days, day by day, or scroll back in the TV guide and pick a finished programme.
- **Start over** watches what's on now from its beginning.
- Works with Xtream Codes accounts, and with M3U playlists that declare catch-up on their channels (`catchup`,
  `catchup-days`, `catchup-source`). M3U catch-up is offered in hour-long slots.
- If a provider's catch-up is an hour off, the app corrects it, or you can set the playlist's **Catch-up time**.

### Movies and series
| | |
|---|---|
| ![Movie details](store/screenshots/7-movie-details.png) | ![Series details](store/screenshots/8-series-details.png) |

- From Xtream Codes accounts, or from an M3U playlist's own movies and series playlists (one playlist holding both is
  fine: episodes like "Show S01E02" go to Series, the rest to Movies).
- Browse by category with posters, filter by title, and see what's recently added.
- Details pages with plot, cast and running time (where the provider gives them), and every season and episode of a
  series.
- Movies and episodes **resume where you left off**, and **Continue watching** on Home takes you straight back, to
  the next episode once one ends.
- Add films and series to your **watch list**. **New episodes** of its series have a row on Home, and a series that you
  finished comes back to Continue watching with its next one.
- From a programme in the TV guide, **Find series** or **Find in Movies** to watch it on demand.

### Playback
- Now and next, and the controls, on OK. The channel's guide opens in a side panel without stopping the picture.
- Skip back and forward (10 s / 30 s by default), or hold ◀ ▶ to scrub along the play bar.
- **Audio passthrough** of Dolby, DTS and Atmos to your soundbar or TV, with a software fallback.
- **External player** (off by default): films and episodes play in another app, unless a proxy is in use.
- **Subtitles**: forced subtitles in your TV's language by default, or always available, or off.
- A provider channel that won't start in MPEG-TS is tried in HLS, or the other way round, and the format that works is
  remembered for that provider.
- When something won't play, a clear message says why.

### And more
- **Several playlists**: add as many as you like and switch between them from the top bar. Settings shows when a
  provider's subscription expires.
- **A proxy for each playlist** (HTTP or SOCKS5, with an optional login): the playlist's login, lists, TV guide,
  streams and images (logos and posters) go through it, and the proxy looks up the provider's names. Check proxy shows
  the address that the provider then sees.
- **Backup and restore** of your playlists, choices, favourites, watch list, guide matching and progress, to a file you can
  copy to another TV.
- **Appearance**: preset accent colours and large text.
- **VPN check**: a badge in the top bar shows whether Android reports a VPN, and can also show your external IP address
  and its country (from ipinfo.io, off by default). The warning can be off while a proxy is in use.
- **Proxy check**: a badge in the top bar and on the player shows whether the active playlist's proxy works, with the
  address that its provider sees, and warns when that address is your own (from ipinfo.io, off by default).
- **The TV's home screen** (off by default): Continue watching in the home screen's Play Next row, with posters, and
  new episodes, your favourite channels and your watch list as rows of their own. The app serves the pictures itself (through the
  playlist's proxy), and restricted titles and channels never go there. Back from what a card opens returns to the
  TV's home screen, and Continue watching there is updated as soon as playback stops. Android TV's own launcher and others that read the TV provider
  show them; Google TV's home screen shows no app rows.
- **Screens for other apps**: a launcher (such as MyTVLauncher) can open these screens directly:
  - The TV guide, as the remote's Guide button does on Home. Use the component `com.biskyt.mytvplayer/.TvGuide`, or
    the action `com.biskyt.mytvplayer.action.TV_GUIDE`.
  - Search, as the search button does on Home's bar. Use the component `com.biskyt.mytvplayer/.Search`, or the action
    `com.biskyt.mytvplayer.action.SEARCH`.
- **Debug logs** (off by default): a file with the app's freezes, slow steps and errors, to send with a bug report. It has
  no logins, titles or channel names, and the app sends it nowhere.
- **Looks after its own storage**: only the guide for channels you use is kept, logos are capped and the database is
  kept compact.

## Sync between TVs (optional)

This is **off unless you turn it on**, in Settings › Sync between TVs. It keeps your place in films and episodes the
same on all your TVs: stop a film on one TV, and carry on from the same point on another. It also keeps your choices
the same on each TV: favourites, your watch list, recently watched channels, hidden channels, the categories that you tick or
restrict, and your TV guide choices.

**How it works**
- On each TV, you sign in with the same Google account. The TV shows a code: enter it at google.com/device on your
  phone or computer, or scan the QR code.
- Each TV keeps a small file of what you watched in a folder called **MyTVPlayer** in **your own Google Drive**. The
  other TVs read it from there. You can see the folder in Drive.
- Sync includes your place in films and episodes, your favourite channels and your watch list (in your order),
  recently watched channels, hidden channels, the categories that you tick in Settings › Categories, the categories
  that the parental controls restrict, the TV guides that you add, and the guide channel that you choose for a
  channel. It does not include your parental controls PIN or your other settings.
- **Your playlists** are not included unless you also turn on **Sync playlists too**, on each TV that is to have the same
  ones. A new TV can start from them: select "Get playlists from another TV" on its first page. A playlist that you
  add, change or delete on one of these TVs is then added, changed or deleted on the others.
- When you change a choice on one TV, the newest change wins on every TV.

**What MyTVPlayer asks Google for, and why**

| Permission, as Google shows it | Why MyTVPlayer needs it |
|---|---|
| See, edit, create and delete only the specific Google Drive files that you use with this app (`drive.file`) | To keep each TV's progress file in the MyTVPlayer folder. MyTVPlayer can see only the files that it made itself. It cannot see, open or change any other file in your Drive. |
| See your primary Google Account email address (`email`) | To show in Settings which account the TV is signed in with. |
| Associate you with your personal info on Google (`openid`) | This is part of every Google sign-in. It tells the app which account signed in. |

MyTVPlayer asks for no new Android permissions for the sync.

**Your data stays yours**
- **We do not collect your data, and we cannot see it.** MyTVPlayer has no server. The data goes directly from your
  TV to your own Google Drive, and only your TVs read it.
- The file holds the titles, poster addresses, how far you got, and when. It also holds your choices: the provider's
  ids of your favourites, watch list, channels and categories, and the addresses and names of the TV guides that you added. Each
  playlist is named by a scrambled id of its name and server, not by its address or user name: give a playlist the
  same name on each TV. A provider's own TV guide is never sent, because its address holds your login. Your playlist
  logins and passwords do not go to Google, unless you turn on **Sync playlists too**.
- **With "Sync playlists too" on,** the file also holds your playlists: their names, addresses, user names, passwords and
  proxies. They are encoded, but **not encrypted**: anyone who can open the files in your Google Drive can read them.
  Turn it off on a TV to take them out of that TV's file.
- **To stop:** select Stop syncing. This signs the TV out and deletes its file from your Drive. What you watched stays
  on the TV.
- **To delete everything:** delete the MyTVPlayer folder in [Google Drive](https://drive.google.com). To remove the
  app's access, go to your Google Account ›
  [Third-party apps and services](https://myaccount.google.com/connections).

The [privacy policy](https://theitguyglobal.github.io/MyTVPlayer/privacy.html#sync) has the full details.

What's planned is in [ROADMAP.md](ROADMAP.md); what's changed in each version is in [CHANGELOG.md](CHANGELOG.md).

## Install on your TV (sideload)

1. Download `MyTVPlayer-<version>.apk` from the latest [release](../../releases).
2. Copy the APK to the TV (e.g. with the *Downloader* or *Send Files to TV* app, or a USB stick) and open it with a
   file manager; allow installs from that app when asked.

Development builds are signed with a shared public test key (`app/debug.keystore`) so they install over each other.
Releases are signed with a private key held in the repository's secrets; see [RELEASING.md](RELEASING.md).

## Build

Requires JDK 17+ and the Android SDK (platform 36).

```sh
./gradlew assembleRelease          # app/build/outputs/apk/release/app-release.apk
./gradlew :core:test testDebugUnitTest   # unit, Robolectric and UI tests
./gradlew ktlintCheck detekt lintDebug   # style and static checks
./gradlew recordRoborazziDebug     # refresh the test screenshots in app/screenshots
./gradlew :app:recordRoborazziDebug --tests '*StoreAssetsTest*' -PstoreAssets   # store/ (README and store listings)
```

Project layout: `core/` is plain Kotlin (Xtream client, XMLTV parser, guide matching, player key logic) with fast JVM
tests; `app/` is the Android TV app (Jetpack Compose for TV, Room, Media3 ExoPlayer).

## Support

[![Ko-fi](https://img.shields.io/badge/Ko--fi-F16061?style=for-the-badge&logo=ko-fi&logoColor=white)](https://ko-fi.com/biskyt)   [![GitHub Sponsors](https://img.shields.io/badge/Sponsor-GitHub-ea4aaa?style=for-the-badge&logo=github-sponsors&logoColor=white)](https://github.com/sponsors/biskyt)

_This work is free, with no ads, no tracking and no data collection. If you find it useful, you can support its development by buying me a coffee with the links above._

## Licence

GPL-3.0 (see `LICENSE`). Nunito font: SIL Open Font License. Playback uses AndroidX Media3 and FFmpeg (LGPL).
