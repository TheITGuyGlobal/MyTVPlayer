# CLAUDE.md: working on MyTVPlayer

MyTVPlayer is an Android TV IPTV player that also runs on phones and tablets by touch. It's written in Kotlin with Compose for TV, Media3/ExoPlayer and Room.
- Modules: `app` (Android) and `core` (pure Kotlin: parsers, key mapping, Xtream client).
- The repo is `TheITGuyGlobal/MyTVPlayer` on GitHub. It moved from `biskyt/MyTVPlayer` (2026-12-14) and before that
  from `biskyt/tvapp`. GitHub redirects both old names, but not the old GitHub Pages address
  (`biskyt.github.io/MyTVPlayer`), which now gives 404.
- **Its sister app, MyPlexPlayer** (`TheITGuyGlobal/MyPlexPlayer`, a Plex client), started as a copy of this one with its
  history. A feature or fix both apps need (the player, remote keys, menus, the guide's screens) is made here first
  (the owner, 2026-10-25), then cherry-picked into MyPlexPlayer, so the shared code stays the same and ports apply
  cleanly. Plex-only work is made there only; a fix found there is ported here by hand.

See also:
- `RELEASING.md`: signing and how releases work.
- `ROADMAP.md`: what's planned.
- `CHANGELOG.md`: what changed in each version.

## Standing instructions from the owner
- **Write in plain English.** Use the `plain-english` skill (`.claude/skills/plain-english/SKILL.md`) for all
  documentation, code comments that explain behaviour, commit messages, PR descriptions and release notes.
- **Run `/simplify` and `/code-review` before every commit.**
  - Apply their findings, or note why one is skipped.
  - Never commit first and review afterwards.
- **No test APKs unless asked.** CI builds no APK on pushes; APKs are built only for release tags. Build a debug APK
  only when the owner asks for one.
- **Steer clear of any reference to, or hint of, piracy.** This applies to code, docs, store text, changelog and commit messages.
- **Keep overhead and risk low.** Prefer small, well-tested changes, and don't widen a release on your own initiative.
- **Flaky tests must be root-caused and fixed.**
  - Don't re-run CI hoping for green.
  - Never skip, disable or quarantine a test.
  - Don't just raise timeouts.
- **Long waits (CI, test loops, agents) go in the background**, so the conversation isn't blocked.
- **Release every app change once it is merged** (the owner, 2026-11-03): start `release.yml` after the merge without
  asking, unless the owner explicitly says not to.
- **When the owner says "don't release until X", don't merge or release** until they confirm.
- **Only the app's own text is translated**: see **Languages** below.
- **Release notes are English only**, on GitHub and in Play's "What's new" (translated Play notes: not worth the work).

## Process for each change or release
1. Make the change with tests. Check that a new test fails without the fix.
2. Run the CI checks locally:
   - `./gradlew ktlintCheck detekt lintDebug`
   - `./gradlew :core:test :app:testDebugUnitTest`
   - `./gradlew ktlintFormat` fixes most style issues. Rerun `ktlintCheck` afterwards, because the format task itself exits non-zero when it changed something.
3. Run `/simplify`, then `/code-review`, then apply their fixes.
4. Bump `versionCode` (+1) and `versionName` in `app/build.gradle.kts`, for every PR that changes the app, released or
   not: the patch number for fixes and small changes, the minor for a notable feature (1.1.0: languages).
5. Add a `## x.y.z` section at the top of `CHANGELOG.md`, written for people using the app: plain English, one
   bullet of one sentence per change (the owner, 2026-10-29). Each bullet is a short, simple fact: what changed, not
   why, and no lists or explanations inside it (the owner, 2026-11-24: "The player's More menu has the same options
   as the series page.").
   - A release's notes are its section plus those of any unreleased versions since the last release
     (`.github/scripts/release-notes.sh`). For Play's "What's new" (500 characters), `play-notes.py` keeps the whole
     bullets that fit in about 420 and adds a link to the full notes, so put the change users notice most first.
   - Fix a published GitHub release's notes with the **Release notes** workflow (`release-notes.yml`, input `tag`),
     which rewrites them from CHANGELOG.md without rebuilding. It doesn't touch Play: change Play's notes in Play
     Console.
6. Commit with the session's attribution trailers, then push to the working branch and open a PR to `main`.
7. When CI and the emulator runs (if the PR has them; see below) are green, merge the PR (merge commit).
   - CI runs on pull requests only (or by hand), not on `main` after a merge (the owner, 2026-11-24). A push to a
     branch without a PR runs nothing, so open the PR to get CI. The release run on `main` saves the caches that the
     PR runs read.
   - CI has two jobs that run at the same time (2026-12-27; one after the other, they took 9.5 to 13 minutes):
     `checks` (`ktlintCheck detekt lintDebug`) and `tests` (`:core:test :app:recordRoborazziDebug`: the unit tests,
     recording screenshots to `app/screenshots/`; don't commit those unless meant to). The emulator runs are on PRs (or started by hand), and skipped when every
     changed file is one that can't reach the app: `.md`, `docs/`, `store/`, JVM tests and screenshots, the benchmarks
     (`baselineprofile/`), or the other workflows and their scripts (the list is `paths-ignore` in `emulator.yml`).
8. Releases are built only for a tag, never for a plain merge to `main`. After each merged app change (see the standing
   instructions), start `release.yml` for `v<versionName>` on `main`. It signs and publishes the GitHub release with the APK and SHA256SUMS.
   - **It does not run the checks and tests again** (the owner, 2026-11-24, as MyTVLauncher): the PR's CI ran them on
     the same code. Its first step checks that the PR merged as that commit has CI (`checks` and `tests`) and every other check run
     green, and refuses a commit that came from no PR (for example, a change made on `main` in GitHub's editor: release
     after the next merged PR instead). It also refuses a PR whose last commit was behind `main` when it was merged
     (the owner, 2026-11-25, as MyPlexPlayer): merge `main` into a PR that is behind, and let CI pass, before the merge.
   - When the Robolectric cache misses, the release runs one small test for each SDK level in the cache key ("Fill the
     Robolectric cache"). A test with a new `@Config(sdk = ...)` level needs a test of that level added there.
   - **From a Claude session, run the workflow by hand:** tag pushes from a cloud session have failed with HTTP 403
     (with either repo name as the remote), while pushes to the working branch work. Use the GitHub MCP tool
     `actions_run_trigger` with method `run_workflow`, `workflow_id` `release.yml` and ref `main`. It tags
     `v<versionName>` itself.
   - **Check first** that the version bump is merged to `main`. The workflow itself refuses a run from another branch,
     or one for a version that already has a release, or (started by hand) a tag: a tag left by a failed run must be
     deleted first.
   - From a normal checkout, pushing the tag also works: `git tag v1.0.2 && git push origin v1.0.2`.
   - A change with no app changes (CI, tests, docs) is merged without a version bump, changelog entry or release.
   - The signed Play bundle (`.aab`) goes to Play's closed testing track, and is a run artifact called
     `MyTVPlayer-<version>-play-bundle`, kept 90 days.
   - If only the Play upload failed (the GitHub release is out), run `play-upload.yml` on `main` with input `tag`
     (e.g. `v1.2.2`): it uploads that release's bundle again. Don't re-run the release.
   - Versions `0.x` (or dev-key signed builds) are pre-releases. `1.x` and later are full releases.
9. Confirm the release exists (`get_release_by_tag`), then give the owner the release link and the `.aab` artifact link
   (`actions_list` with method `list_workflow_run_artifacts` and the release run's id). For when testers see it, see
   RELEASING.md › Google Play.

## Working from a Claude Code cloud session
- **GitHub tools:** use owner `TheITGuyGlobal`, repo `MyTVPlayer`. The old names redirect for most calls, but
  `check_repo_access` reports it as not connected.
- **CI results:** for each PR, call `subscribe_pr_activity` (repo `MyTVPlayer`) so its CI results wake the session.
  - Each run (CI, the emulators) reports on its own: check them all with `pull_request_read` (`get_check_runs`).
  - Keep one `send_later` check as a safety net (CI and the emulator runs take about 5 minutes). Use it alone for runs
    outside a PR (a release, about 6 minutes; release notes) or if another agent already watches the PR.
- `merge_pull_request`'s `expectedHeadSha` needs the full 40-character SHA.
- Work on the session's designated branch. Once its PR is merged, restart the branch from `origin/main` for any
  follow-up (`git checkout -B <branch> origin/main`); never stack new work on merged history.
- The local `main` can be stale: compare with `origin/main` after `git fetch origin main`.

## Languages (since 1.1.0)
- The app's languages are `AppText.languages`, with UK English the default in `values/`. Strings are split by area
  (`strings_<area>.xml`).
  - Every new string needs es, pt-BR and fr translations. If the US wording differs, it also needs entries in
    `values-en-rUS` and `values-en-rGB` (see the comment there).
  - A new language needs a `values-<qualifier>` folder, an entry in `AppText.languages` and one in
    `androidResources.localeFilters` in `app/build.gradle.kts`. Otherwise release builds drop its strings;
    `EnglishStringsTest` checks this.
- **Text the app defines** comes from string resources: `stringResource` in composables, `appString` / `appPlural`
  (AppText.kt) elsewhere.
- **Text from users, playlists and guides is shown as it is:** playlist, guide, channel and category names, titles.
  - The exceptions:
    - An adult category's section code is replaced by "XXX" (`adultLabel` in `data/CoreText.kt`), so adult categories
      of every type look the same and sort near the end (the owner, 2026-11-03).
    - An episode's name is shown without what its page shows already: the language tag, the series' name and the
      episode code, in any order (`VodTitles.episodeName`; the owner, 2026-11-05). The provider's name is saved as it is.
    - A channel's name is shown without a prefix that its category says already: the category's country or code, its
      words, or a short form of them ("T2:" in "NL: TELE2"; the owner, 2026-12-09). `ShortChannelNames` (core) makes
      `ChannelEntity.shortName` when a list is read; screens show `shownName`. The guide matching uses the provider's
      `name`, so a change to these rules does not match channels again. When the rules change, bump
      `ShortChannelNames.RULES`: it is in the key of the channel lists only, so films and series are not read again.
      Since 1.66.4 (the owner, 2026-12-23: "The country prefixes are not needed in the channel names"), a code of 2 to
      4 letters before " - " goes too, but only when it is the category's own code or its country ("US - COMEDY
      CENTRAL HD" in "AM | USA | ENTERTAINMENT"): a dash is often part of a channel's own name. A category's country
      is that of its code, of the code after a region's code (`inner`; a region is a continent, or "AF", "AR" and
      "LAT"), or the one that the rest of its name says in words ("TR" for "AS | TURKISH", from
      `CategoryLanguageDetector.detect`). A prefix that says more stays ("LAT - " in a USA category, "RS - " in
      "EU | EXYU", "EN - " in a UK one). Measured on the owner's five provider lists: 22,464 of one list's 29,038
      names and 1,716 of another's 45,785 got a short name, and no name lost or changed the one that it had.
- **Categories named in their own language or script** (1.64.2, the owner's providers, 2026-12-21): `CategoryLanguageDetector`'s
  newer rules (`more`) also read the languages' own words ("SVENSKA", "POLSKA", "ESPAÑA"), more codes ("SCA", "EX",
  "KU", "BG", "SO") and a name in Arabic, Greek or Hebrew letters (`scriptGroup`). A film or series category with no
  group is taken as the provider's main language and ticked by default, so a missed language shows to everyone. A
  category saved with no group that now has one is ticked as a new one would be (`CategoryStore.staleGroup`).
  Since 1.64.3, a code in brackets at the end of a name ("MOVIES 2021 [EN]") counts when the rest of the name gives no
  group. Since 1.64.4 (the owner, 2026-12-22), it comes before "Bollywood", a film industry and not a language
  (`industryWords`): "FILME BOLLYWOOD [DE]" is German.
  Since 1.65.0 (the owner's provider, 2026-12-23), a code for the kind of list in front of a name ("SRS |" for series,
  "VOD |" for films) is left out before the name is read, and is not shown (`withoutKind`, in `categoryLabel`).
  Since 1.66.1 (the owner, 2026-12-23): once the user ticked or unticked any category of a type (`CategoryStore.userChose`,
  from `sync_choice`), `staleGroup` changes no tick of that type. 1.64.2 to 1.66.0 unticked every section of a playlist
  whose sections all had no group, English too, when 1.65.0 found their languages. With no choice made, they are ticked
  as in a new playlist. A restored backup's ticks count as chosen (`ChoiceKinds.RESTORED`). The first start of each app version groups the saved categories again, with no download
  (`AppContainer.regroupCategories`): a change to the detector needs no other step.
  Since 1.66.1 (the owner, 2026-12-23), French Canadian has a group of its own, `QUEBEC` ("QC"), not English Canada's
  "CA": a Canadian or French name that says Quebec, or both Canada and French ("CA| FRENCH"). It is not in `groups`,
  which make M3U ids. A French Canadian device starts with it.
  Since 1.66.3 (the owner's provider, 2026-12-23), `detect` takes a no-break space in a name as a space (`oddSpaces`:
  the JVM's regex does not, Android's does), and "IS" after "EU" is Iceland (`inContinent`).
  Since 1.67.2 (the owner's provider, 2026-12-24), four of a provider's own codes in brackets count at the start of a
  name too (`atStart`: GE, SW, KU, MY): "[GE] NETFLIX" is German and "[SW] SERIES" Swedish. As a code at the end, it
  comes after what the name says and before a film industry's word. The other bracket codes have another meaning as
  a section's own code ("[LT]" is Lithuania).
  New words and codes go only in the newer rules: the old ones (`detectAsBefore`) make M3U category ids.
- **Category columns are in A to Z order** of the names shown (`distinctLabels`), after the fixed entries (the owner,
  2026-11-03).
- **Saved data stays language-neutral.** The app saves blank values, ids or codes and names them when shown:
  `programmeTitle`, `categoryLabel` / `.label`, `GuideError.text`, `groupLabel` (in `data/CoreText.kt`) and the episode
  and season names. Never save app words (an English "Other" or "No title" was saved before 1.1.0). `SavedTextTest`
  covers this.
- **Check that translated text fits** with the store screenshots in a language:
  `./gradlew :app:recordRoborazziDebug --tests '*StoreAssetsTest*' -PstoreAssets -PstoreLanguage=<tag>` writes them to
  `app/build/store-assets/<tag>/`. Without `-PstoreLanguage` it rewrites the committed store listing assets
  (`store/graphics`, `store/screenshots` for the TV, `store/screenshots-phone` and `store/screenshots-tablet`). Play takes
  8 screenshots at most for each. The guide's "now" line covers the titles just after the hour and the half hour, so
  make them 20 to 25 minutes after.

## Gotchas learned the hard way
- **Android regex is ICU, not Java.** A bare `}` in a regex passes on the JVM (where Robolectric runs) but crashes on devices. That crashed M3U setup in 0.9.5. `RegexPortabilityTest` (one in core, one in app, sharing core's `RegexPortability` test fixture) checks every `Regex(...)` literal. Escape braces.
- **`core` is checked against the app's minSdk by Animal Sniffer, not by lint.** Lint does not check API levels in a
  plain JVM module. So a Java API newer than minSdk compiles and passes the JVM tests, then crashes older devices
  (`LocalDate.EPOCH` needs Android 14; issue 94). `:core:animalsnifferMain` checks core's classes against the
  `gummy-bears-api-<minSdk>` signature (its `coreLib2` form, which adds what desugaring gives), and `:core:test` runs
  it. `minSdk` is in `gradle/libs.versions.toml`, for the app and the check. The check does not cover core's libraries
  (OkHttp, coroutines, serialization).
- **minSdk is 25 (Android 7.1), for Fire TV with Fire OS 6** (the owner, 2026-11-27). `java.time` comes from core library
  desugaring (`desugar_jdk_libs`), as Android has it only from 8.0. `java.util.Base64` is not desugared: use Kotlin's
  `kotlin.io.encoding.Base64`. Lint and Animal Sniffer report other APIs that are too new.
- **Robolectric UI tests:**
  - **Compose rules:** use `createUiComposeRule()` / `createUiComposeRule<Activity>()` from `testutil/ComposeRules.kt` (in `app/src/sharedTest`, which the emulator tests use too), not `createComposeRule()` or `createAndroidComposeRule()`.
    - The plain rule runs effects on an unconfined dispatcher. Room flows collected with `collectAsState` then resume on Room's `arch_disk_io` threads and race the main thread's recomposition, so updates get lost now and then.
    - That was the cause of the long-running Catch-up tab / category flakes. The real app is unaffected.
  - Clear each test's `Navigator` (its ViewModelStores) at teardown with the `Navigators` rule
    (`@get:Rule(order = Navigators.ORDER)`, in testutil/Navigators.kt): otherwise ViewModels and ExoPlayers from earlier
    tests keep running into later ones.
  - `TestApp.onTerminate` runs the main looper down before Robolectric resets it: Compose's `AndroidUiDispatcher.Main`
    is a process-wide lazy, and if Robolectric drops its posted run it never posts again, so every later test's paged
    lists (`collectAsLazyPagingItems`) stay empty. That made failures depend on which test ran before.
  - `createUiComposeRule` reads kotlinx-coroutines-test's private `dispatchEvents` by reflection (no public hook in
    1.10.2; an IdlingResource isn't consulted by performScrollToNode, which then loops until out of memory). A
    coroutines upgrade that renames it fails every UI test at once.
  - **Waits:** go through `waitAdvancingClock(stepMs)` in `testutil/UiWait.kt`, because the main looper is paused. Use step 0 to run due work, and a step greater than 0 when delayed work (debounces, timeouts) must happen.
  - **Catch-up from FakeProvider is timed from now** and filed by local day: a test that checks the days uses the
    `LocalMidday` rule, or it fails between midnight and 2am.
  - **Settings start from defaults:** the settings DataStore is process-wide, so `TestApp` and `PlainApp` reset it when
    each test ends. A test sets only what differs from the defaults (in its `setUp`).
  - **A panel is its own window:** `SidePanel` dialogs are separate windows. Send keys to the right root (`onAllNodes(isRoot())`).
  - **Thread dumps on timeout:** `otherThreads()` in UiWait.kt dumps the other threads when a wait times out.
  - **Images on two threads at once abort the test JVM** (exit 134, "JniConstants … Class not found: java/nio/…"):
    Robolectric's native graphics set themselves up unsafely. `TestApp` and `PlainApp` call `lookUpNioClasses()`
    (testutil/NativeGraphics.kt) first, so a new test application class must call it too.
- **SQLite chooses the wrong index or table order** for some queries on large playlists (1.64.5, measured with 45,000
  channels and 300,000 programmes): the favourite channels read every channel, and programme search read a guide
  channel's programmes again for each channel that shares it (1.3 s, now 0.08 s). `CROSS JOIN` fixes the order of the
  tables, and a `+` in front of a column (`+hidden = 0`) keeps an index from being chosen for it. `QueryPlansTest` checks
  these plans: add a case there for a query changed this way. Measure a new order with the other shapes of data too:
  programme search read from all the programmes was slower with past days kept for catch-up, and for a small playlist
  in a large guide, so it starts from the guide channels in use.
- **A guide download asks for gzip itself** (1.64.5, `GuideFiles.download`): OkHttp then does not unpack what the server
  packed on the way, so it is saved as it came, and its size is known for the progress. A `.gz` file that the server
  packs again is unpacked once. Nothing checks the packed data as it downloads. So when the programme read fails, the
  file's version tags are deleted (`EpgRepository`), and the next update downloads it again: before, a file cut short
  stayed as "not changed".
- **A free guide that the site renamed** (1.69.3, the owner, 2026-12-28): iptv-epg.org renamed `epg-gb.xml.gz` to
  `epg-uk.xml.gz`, and the old address gives 404. A saved guide keeps its old address, because the sync between TVs,
  the backups and the older versions of the app know the guide by it. Only the download uses the new name
  (`FreeGuides.addressNow`). For another renamed guide, add its two codes to `FreeGuides.renamed`.
- **A guide that ends soon** (1.66.3, the owner's provider, 2026-12-23: a new file each day at 12:00 UTC, which ends
  24 hours later): an update of the guides that are out of date also asks for a guide whose stored programmes end
  within the hour (`EpgRepository.endsSoon`), 2 hours after its last read, and after the last time that it was asked
  for, at the earliest. Before, such a guide was empty from its end until 20 hours after its last read. Only a guide
  whose server gave a version tag (`GuideFiles.hasVersion`): that server can say "not changed", which costs one small
  request, and nothing is read again then. A server without one sends the whole file each time, so its guide keeps the
  daily read, as does a guide that had nothing ahead when it was read. The app also asks as it opens
  (`SyncManager.updateGuidesThatEndSoon`, from `firstScreen`), because its other updates start only 12 hours after the
  last one. While the app stays open, the daily update is the next time.
- **Posters from TMDB at the size shown** (1.66.3): a provider's poster address asks TMDB for 600 by 900 (188 KB for
  one poster, and 70 KB at 342 wide). `PictureSize.fitted` (core) changes that size in the address to the smallest of
  TMDB's widths that is large enough. Only "w600_and_h900_bestv2", which is a poster by its name: another size can be
  a wide picture, which needs its height to fill a poster's box. `ImageWithInitials` uses it. The background of the
  card with focus (`shownPicture`) and the launcher's pictures (`LauncherImages.open`) must read the same address, or
  they download the picture again at another size. The title pages use the address as the provider gives it.
- **Debug logs** (1.75.0, the owner, 2026-12-31: "a setting (debug logs) that is off by default and causes no extra work
  while it is off"; `DebugLog`, Settings › Misc): freezes over 250 ms with the main thread's stack, the steps of an update,
  failures and the screens opened, in `Download/MyTVPlayer/MyTVPlayer-log.txt` (before Android 10, the app's own folder).
  - While it is off, `DebugLog.session` is null: no thread, file or listener, and the text of a line is not made. So
    a new line goes through `DebugLog.add { }` or `DebugLog.step({ }) { }`, never with its text made before the call.
  - No address, login, title or name from a playlist goes in it: of a failure, only the class names.
  - It runs only while the app is on the screen, and the file is copied to Download when the app is left.
  - R8 shortens a release's names, except those of the screens and exceptions: read a stack with that release's
    `mapping.txt` (in the Play bundle artifact).
- **Large downloads go to the storage in steps** (1.74.2, the owner, 2026-12-31: an update froze the TV for seconds at a
  time). A log from the owner's Philips TV: each update saved 131 MB of lists unpacked, also with nothing new, then up to
  92 MB of guides. The network gives 10 MB a second or more, and that storage takes 5 to 9. All the rest waited behind it: a write
  of 4 KB took up to 19 s, a commit 24 s, and the main thread 5 s to read the app's own code for a new screen. So
  `PacedFile` waits for the storage (`fsync`) after each 1 MB, and the Xtream lists are packed (`fastGzip`: about a fifth of the
  size). A new large download must use `PacedFile` too. The processor was not the cause, so more work at the same time
  does not make an update faster on such a TV.
- **A guide update reads the programmes that did not change, and writes only the others** (1.64.6, `ProgrammeWriter`).
  Up to 1.64.5, each unchanged programme got the update's stamp, which wrote its whole row again: 49 MB for 300,000
  programmes with nothing new. Now only new and changed rows carry the update's stamp. `deleteOthers` deletes the rows
  with an older stamp that the file no longer has (it knows the rows found by their rowid). Do not ask an insert for
  its rowids (`@Insert` that returns a list): Room then asks SQLite after each row, and a first load took 6 times as
  long. A retry of the guide matching writes no row for a channel that still has no match (`unmatchedStreamIds`):
  68,708 statements and 4 s for 34,000 channels before, 0.65 s now.
- **What keeps CI fast** (the owner's review, 2026-12-27; measured on CI's logs and on a machine of a runner's size):
  - The app's tests run in 3 JVMs on 4 cores (`maxParallelForks`): 236 s with 2, 160 s with 3, and 160 s with 4.
  - No coverage reports (Kover is removed: nobody read them, and `koverXmlReport` compiled three release variants of
    the app in each CI run).
  - Lint does not read the test code (`ignoreTestSources`: 80 s; ktlint still checks all of it, and detekt the JVM
    tests), and a release build does not run lint again (`checkReleaseBuilds = false`: 54 s; the pull request ran
    `lintDebug`).
  - A test that waits in real time is slow for every run: hold a fake server's reply and release it from the test
    (`FakeProvider.onGuide`, `onMovies`), in place of a delay in milliseconds.
  - A test that needs the same costly set-up as another test of its class, for one more assertion, is a step of that
    test. A test of plain logic is in a class with no Robolectric runner. A normal run leaves `StoreAssetsTest` out.
- **Detekt limits:**
  - `AppUiTest` is near `LargeClass` (600 lines), so put new UI tests in their own class.
  - Composables near the complexity limit: `CategoryColumn`, `GuideGrid`, `AppRoot`.
- **Performance tests assert allocations, not CPU time:** CPU time grows with other test JVMs running alongside, as
  in CI and release (see `ProgrammeKindTest`).
- **Reproducing a flaky test:** Gradle's build cache replays test results. Use `--no-build-cache` with
  `:core:cleanTest :app:cleanTestDebugUnitTest`, and run core and app tests together, as release does.
  - App tests run in three JVMs on four cores (`maxParallelForks` in `app/build.gradle.kts`), so which classes ran before
    a test in its JVM can differ from run to run. Process-wide state (settings, `AndroidUiDispatcher.Main`) is per JVM.
- **M3U category ids** carry history from before 1.1.0 (see `M3uCategories`).
  - If you change how M3U titles are filed or given ids, map the new ids to the old ones (as `M3uCategories.oldId` /
    `inherited` do), so hidden categories, favourites and progress are kept.
  - Also bump `M3uVod.FILING`, so each playlist's films and series reload once.
- **Touch:** tv-material `Surface` only answers D-pad OK. Taps are wired through `LocalTouch` and `Modifier.onTap` / `onPlainTap` / `onAnyTouch` in `ui/common/Touch.kt`.
- **Never run `pkill -f <pattern>`** where the pattern also appears in your own command line, because it kills your own shell. Kill background loops by PID.
- **Network from the sandbox and from GitHub runners:** archive.org isn't reachable from either, so the app can't be tested against it from here. Wikimedia is reachable.
- **Android TV stand-in pickers:** some TVs (e.g. one on Android TV 10) ship stand-in "pickers" that only say "no application can handle this request".
  - The backup screen opens a picker directly only if it's Android's own (`…documentsui`). Otherwise it offers the installed file managers.
  - MyTVPlayer also accepts backup files via Open with / Share (JSON).
- **Dolby Vision with HDR10+** (1.2.5, ported from MyPlexPlayer 0.3.2): a Dolby Vision decoder gets no HDR10+ while
  the screen shows Dolby Vision, or some TVs show HDR10; see `player/DolbyVisionCodec.kt` and `core`'s `Hdr10PlusOff`.
- **Frame-rate matching and HDMI** (1.51.0): when the TV changes its refresh rate, HDMI connects again and Android
  sends "audio becoming noisy", which pauses the player. `FrameRateMatch.pausedBySwitch` plays on after the first
  such pause in the 10 s after a change of mode.
- **Picture addresses with a changing key** (1.55.1, the owner's provider, 2026-12-06): some providers add a key
  (`?k=` and a long value) to each logo and poster address, with a new key at each download of the lists.
  A refresh keeps a stored address that differs only in its key (`ImageAddress.sameWithoutKey`, core), and writes the
  new keys once in `XtreamLists.RENEW_IMAGES_MS` (3 days).
  - **The key names the picture.** It is coded again at each download, and without it every address of that provider
    is the same. So the image cache must use the whole address. 1.55.1 cached pictures without the key, and every logo
    and poster showed the same picture until 1.55.3 (`PictureCacheTest`).
  - **If the owner reports that pictures do not load, check this first** (the owner, 2026-12-06): a stored key can be
    too old. Test an old and a new address from a provider snapshot. If the old one fails, make `RENEW_IMAGES_MS` shorter.
- **User-Agent:** by default, every stream and download sends `MyTVPlayer/<version> (+https://github.com/TheITGuyGlobal/MyTVPlayer)`. Wikimedia requires an identifying UA. A per-entry `http-user-agent` in an M3U overrides it for live channels.
  - Settings › Playback › "User agent" (1.70.0, the owner, 2026-12-29; `StreamAgent`) sends VLC's or a web browser's name
    instead, for streams and for downloaded films and episodes. Lists, guides and pictures keep the app's name. The owner's
    provider allows one connection, and a download seemed to start much slower with the app's name than with VLC's (not
    measured from a session).
  - Films and episodes from M3U feeds don't store a per-entry UA yet. That was offered and isn't done.

## The owner's setup
- **Owner's devices:** they test on an Android TV 10 TV and an Android phone. The phone needs the touch UI.
- **Test playlists** (the owner, 2026-12-02):
  - To test live TV, use the iptv-org playlists (https://iptv-org.github.io/), not the owner's free playlist.
  - To test films and series, use the owner's free playlist (https://theitguyglobal.github.io/legalFreeIPTVplaylist/).
- **Copies of the owner's provider lists** (the owner, 2026-12-04): `tools/provider-snapshot.sh` saves the live,
  film and series lists, their categories and the guide to `provider-snapshots/` and a dated `.zip`, with the login
  from `.env`. Both are git-ignored and private: never commit them or put them in a public place.
  - The provider's name (the first argument, else `PROVIDER_NAME`, else "provider") starts the names of the folder
    and the `.zip`, for example `layer7-2026-12-21-114117.zip` (the owner, 2026-12-21).
  - With `SNAPSHOT_REPO`, it uploads each zip to the private repository `TheITGuyGlobal/iptv-snapshots` as a release
    of its own (the owner, 2026-12-21, in place of Google Drive: its connector downloads 10 MB at most). To read a
    copy, attach that repository and download the release file with `gh api .../releases/assets/<id>` and
    `Accept: application/octet-stream` (see `tools/README.md`). A cloud session cannot create releases.

## Product decisions from the owner
These are built in already. Keep them when changing the areas they cover.
- **No built-in playlist** (the owner, 2026-12-02): Amazon's content policy refused the app with it. Test code can
  still use the free playlist's address.
- **Memory** (the owner, 2026-11-30): "I don't want MyTVPlayer to use more memory than it needs to, to ensure it
  doesn't slow the device down. But it can use more if there is plenty available." The player's byte limit follows
  the free memory and the app's free heap for this reason (`player/BufferBytes.kt`).
- **Downloads from one server** (the owner, 2026-12-04): an update downloads at most 3 lists and guides at the same
  time from one server (host and port). A download that fails with a network or server error (`worthRetry`, not a
  failed login) tries again once, alone, after the server's other downloads end (`ServerSlots`). This covers the
  account check (which does not try again), the channel list, the movie
  and series lists, M3U files and guides (also one that the user adds). The check of a playlist that the user adds,
  and the pages of films and series, do not count. The owner chose this over a setting.
- **Guides read two at a time** (the owner, 2026-12-04): an update reads the programmes of 2 guides at the same time
  (`ProgrammeBatch.MOST_READS`, the largest first) when no player is open (`PlaybackEngine.openCount`) and the
  device can update movies with the channels (`UpdatesTogether`). Otherwise it reads one at a time. The two reads
  share the memory for their write batches (`ProgrammeBatch.reads`). This is decided once, before the reads start.
- **A guide downloaded in the last 2 hours is not downloaded again** by an update of the whole playlist (1.74.1, the
  owner, 2026-12-31; `GuideRun.skipRecent`, `GuideFiles.isRecent`). The guide's own update always downloads it. The time of the
  download is kept only once the programmes were read to the end, so a stopped or failed update downloads it again. Measured
  on the owner's phone: the lists were ready after about 3 s of 9, and the provider's guide took the rest. The app packs
  that guide as it arrives, so the server sends it unpacked (about 80 MB).
- **Guides do not wait for movies and series** (the owner, 2026-12-06): when the app opens, the guides that are out of
  date update straight after the channels, in the same refresh as movies and series (`SyncManager.Guides`). They
  update also when the channels fail, as they can come from another server.
- **Updates give way to playback** (the owner, 2026-12-04):
  - An update's work runs at thread priority 5 (`UpdatePriority`), not 10: from 10, Android moves a thread to the
    background group, which is slower even on an idle TV. Room's threads also get it while they do an update's work.
  - While a player is open, movies and series do not update at the same time as the channels and the guide.
  - An update's downloads wait until 15 seconds after a stream starts (`PlaybackEngine.updatesWait`, through
    `ServerSlots`). `TestApp` turns this off (`AppContainer.updatesWait`): the wait's clock is not the tests' clock.
- **Update status** (the owner, 2026-12-04, in place of the corner message since 1.53.0; `ui/common/UpdateStatus.kt`):
  - On a TV, an outline around the whole playlist switcher (since 1.53.2: the ring around its initial was too small to
    see): an arc for each part, a tick in the initial's circle when done, red after a failure until the card is seen. The switcher's width never changes: the name and "Updating" each keep their room.
  - With focus on the switcher, a card under it shows every task that runs (each guide too). Focus stays on the
    switcher.
  - On a phone, a line at the bottom opens the same details on a sheet.
  - It always says what each task does (the owner, 2026-12-05): "downloading" while a list downloads, then the count
    read. A list that waits for its server's other downloads has no line (`ListStep`).
  - It never takes focus, never moves the layout, and is hidden during playback. A run that starts during playback
    does not flash.
- **The launcher's options of a card** (1.58.0 and 1.59.0, the owner, 2026-12-10): MyTVLauncher opens
  `<applicationId>.action.ITEM_OPTIONS` with the string extra `key` (the card's internal provider id) for a Continue
  watching card or a favourite channel, film or series (`LauncherSync.cardKey`, `channelKey`, `pageKey`).
  `ItemOptionsActivity` shows Home's own options for it (`TileOptions`), see-through over the launcher, in a task of its
  own. Move is left out (the owner's choice): the launcher cannot show a card moving in its row. A screen that an
  option opens goes to MainActivity as the card's own (`AppContainer.launcherScreen`), so Back goes back to the
  launcher. MyPlexPlayer has the same contract.
- **Screens for other apps** (the TV guide; Search since 1.60.0, the owner, 2026-12-11):
  - An app such as MyTVLauncher opens `<applicationId>.action.TV_GUIDE` or `<applicationId>.action.SEARCH`.
  - These are the `.TvGuide` and `.Search` entries, aliases of MainActivity.
  - The screen opens over Home, as the Guide button or the bar's search button there. Back goes back to the launcher.
  - A new screen needs an alias in the manifest and an entry in `MainActivity.ENTRIES`.
- **A deleted playlist goes at once** (1.67.1, the owner, 2026-12-24: its page said "Please wait" for a long time).
  `PlaylistRepository.remove` deletes the playlist and what the user made in it (favourites, progress, choices), in
  one small write. Its channels, categories, guide matches, films, series and episodes, and its own guide, go in the
  background (`clearRemains`, from `AppContainer.clearPlaylistRemains`), in pieces of 5,000 rows, so that the app's
  other writes get their turn. The app's start asks too, for what was left when the app closed. The rows to delete are
  those of playlist ids that have no playlist (`PlaylistDao.deletedWithRows`, read from each table's index one id at a
  time, see `QueryPlansTest`). A playlist's id is never used again, except by a backup that is restored: each piece
  deletes only while its playlist is not there. `delete` does both parts and waits (tests).
  Then the list of playlists shows, not Home (1.69.2, the owner, 2026-12-28), over a new Home: a page further down can be
  the deleted playlist's (`backToPlaylists`). With no playlist left, the first page shows.
- **Favourites and watch status between playlists** (1.62.0, the owner, 2026-12-13; `data/PlaylistCopy.kt`, core's
  `LibraryMatch`):
  - A playlist's Favourites button copies them from another playlist, or matches them again in the same playlist after
    the provider changes its lists. The re-match asks first, with a warning: only after such a change.
  - Matching is by name. Films and series use their title, year and category's language group, and channels use their
    country and name, with the guide id only as a help. Episodes are matched by series, then season and number, from
    the series' episode list.
  - A copied or re-matched Continue watching entry gets the picture that the playlist's lists have for its film or
    series (1.66.7, `PlaylistCopy.moved`). Before, it kept the other playlist's address, whose key can be too old to
    load. A second copy gives the entries copied before their own pictures.
  - A favourite saves its name, year and language group when it is added (`savedName`, `savedYear`, `savedLang`;
    database version 20 filled them for existing favourites). The re-match needs them, as the lists have new ids then.
  - The re-match keeps an item whose id still names the same thing. A favourite that is not found stays if its id names
    nothing, and goes if its id now names something else. A moved progress entry's old entry is forgotten.
- **Old sync files** (1.62.0, the owner, 2026-12-13): after each sync, a TV deletes the other devices' sync files that
  have not changed for `SyncTombstoneEntity.KEEP_DAYS` (60). Never its own file or the backup. The sync keeps one file
  for each device, so that two TVs never write the same file at once.
- **Audio passthrough** (Dolby Atmos and other surround formats go to the soundbar or TV) is on by default, with a
  setting to turn it off.
- **Subtitles** default to forced subtitles only, in the system language. Settings choose the default language or
  turn subtitles off.
- **No Next episode button in the player**, on a phone too since 1.70.0 (the owner, 2026-12-29). A phone has Episodes.
- **Picture position** (1.70.1, the owner, 2026-12-29; `PicturePlace`): on a phone or a tablet, Settings › Playback puts a
  picture lower than the screen in the middle (the default) or at the top edge, with all the black space under it. A
  setting of each device: a restore keeps it. Text subtitles at the picture's bottom then go under it where there is room
  (`canGoBelow`: each format says "at the bottom" in its own way). Subtitles that are pictures, or placed higher, stay in
  the picture. The text's size follows its area, so it can differ a little between the two kinds.
- **Back stops playback.** There's no picture-in-picture.
- **Channel buttons and the external player** (1.76.0, issue 110, the owner, 2027-01-02; both off by default):
  - The channel buttons follow the list, not the numbers: channel up goes up the list. "Reverse the channel buttons"
    (`reverseChannels`, in `KeyActionMapper`) swaps them while watching, and ▲ ▼ when those change channel. Not in lists (a page
    up or down), nor a phone's buttons on the screen.
  - "External player" is only for films and episodes, and basic on purpose (the owner: "keep it basic"): no resume and no watched
    marks. `VodPlayerViewModel.play` opens it, except while the playlist's proxy is in use. With no such app, the app's own player plays.
- **Skip forward in paused live TV** (1.54.0, the owner, 2026-12-04):
  - `PlaybackEngine.behindLiveMs` measures how far the picture is behind live. For HLS, it uses the live point. For
    MPEG-TS, it uses `LiveLag`: the time since the stream was first ready, less the video time played.
  - Less than 15 s behind counts as live, because an HLS live point moves only once per segment.
  - Without catch-up, ▶ behind live goes back to live: HLS seeks to the live point, MPEG-TS opens the stream again.
  - With catch-up, ◀ ▶ start from where the picture is. ▶ to a point in catch-up's newest minutes goes live, and a
    point before them plays catch-up. "Live" shows when it goes live.
- **Resume from last played** (1.67.0, the owner, 2026-12-24; `ui/live/ResumeChannel.kt`): a channel with catch-up keeps
  the moment of its picture when playback stops, and plays its catch-up from there.
  - The moment is written only when playback stops, live or catch-up (`ChannelPlayerViewModel.noteLeft`): Back, Stop,
    another channel, a switch between live and catch-up, another screen over the player, or the app left. Not while
    it plays (the owner): the last time's moment is there to resume from while the channel plays again. For a live
    picture it is the time now, less how far the picture is behind live. A channel that was only passed over (less
    than 3 s, as for "Recently watched") writes nothing, nor does a live stream that showed no picture. "Resume" in
    the live player's More menu does not write the live moment as that player goes (`goTo(note = false)`): a catch-up
    stream that then fails must not lose the moment asked for.
  - It is one row of the sync's choices (`ChoiceKinds.RESUME`, `ChannelRepository.leftAt`: the channel's id, and the
    moment as the value), with no table of its own. So the sync between TVs has it (the owner: "I'd want that to be
    included in the sync"), and the newest stop counts on every TV. It is sent soon only when the player closes or the
    app is left: a stop that opens another stream only marks a change. A backup has no moments, so a restore deletes them.
  - "Resume from last played", with the day and time, is in the channel's options (`ChannelOptionsPanel`: Home, Live
    TV, the Catch-up lists, the TV guide, search and the launcher's options), on the channel's Catch-up page (a
    button, `ResumeButton`) and in the More menu of the live and catch-up players. It shows only once there is a moment.
  - A moment older than the channel's catch-up opens nothing and says "Catch-up from … is no longer available for this
    channel." (`catchupHas`, `resumeScreen`, `resumeGone`). A moment in catch-up's newest minutes plays live.
  - The Catch-up lists use Live TV's own options panel (`ChannelOptionsSheet`): only OK differs there, which opens the
    channel's Catch-up page.
- **Skips in catch-up** (1.66.5, the owner, 2026-12-24: a skip forward in catch-up took seconds, and did not always
  go where expected). Measured with the owner's provider and a sample of its catch-up stream:
  - Its catch-up stream is one MPEG-TS file with a known length, which the player can skip in. The player asks for
    such a file 3 times as it opens (the start, the end for its length, the start again), and 2 or 3 times for each
    skip. Each request went through the provider's redirect (0.85 s) to the file's server (0.3 s).
  - A skip to a moment that the stream's file has plays the file from that place, with one request
    (`CatchupPlayerViewModel.playFrom`, 1.66.8). Before 1.66.5, every skip opened a new stream, then skipped inside
    its minute: 7 requests. In 1.66.5 to 1.66.7, the player skipped inside the file itself: 2 or 3 requests, because
    MPEG-TS has no index and the player searches for the moment (the owner, 2026-12-24: "still slow", and a skip in a
    film is fast).
  - The app works the place out itself. `TsTimes` (core) notes the file's own clock (PCR) as the bytes are read
    (`DirectRanges.read`), one point a second. A moment's place is between the nearest known points, and the file's
    start and end are points too. The file is then opened from that byte, and the player gets no length for it
    (`FilePart`, `PlaybackEngine.play(fromByte)`): it plays what comes, with no look at the file's end and no search.
    Where the part really starts comes from the file's clock (`partOffsetMs`), so the time shown is right.
  - With no length, the player takes a part as live TV: after a failed load, it loads the stream again from its start,
    which is the place of the skip (seen with the sample: the picture went back). So `DirectRanges.resume` opens the
    file again itself from the byte that it got to, as the player does in a film's file. If that fails and the player
    starts the part again, the view model opens a new stream at the moment that the picture had got to
    (`onPositionDiscontinuity`). A part that fails straight away turns the parts off for that screen (`partFails`).
  - The server's address names a minute only. Seconds in it are accepted and ignored, and a Unix time gets 404
    (tested with the owner's provider, 2026-12-24: the same bytes with and without seconds). The server keeps a file
    for each minute and joins them, so the packets of the joined file do not start at a fixed step.
  - Measured with a sample of the real stream: 1 request for each skip, none through the provider's redirect, and the
    picture starts 0.5 to 1.5 s before the moment asked.
  - A stream that opens inside its minute is asked for that second before it is read, so it loads once. Before, it
    loaded and showed the start of its minute first. Only when the playlist's last catch-up stream could be skipped in
    (`CatchupRepository.skipsInStream`, known while the app runs): for a stream that cannot be skipped in, the player
    opens the stream two times after such a skip. A playlist's first stream skips when it is ready, as before.
  - Not for M3U catch-up, nor for a stream whose length is not the time that it covers (`LENGTH_SLACK_MS`): with
    parts missing, a moment is not where the clock says. Not while the player failed or waits to try again.
  - Only a stream's first request, from its start, goes to the provider's address. Requests from inside the file go
    straight to the address that the redirect gave (`player/DirectRanges.kt`, for films and episodes too). If that
    fails (a key for one request, a server that stopped), it goes through the provider, and so do the stream's later ones.
    A request from the start goes through the provider: a live stream opened again needs a new key. The exception
    is a catch-up file's start asked for again (1.67.1, see below).
  - **A skip of 30 s went back to the place of the skip before it** (1.67.1, the owner, 2026-12-24). Found with the
    screen's own logic run against the owner's provider:
    - The provider's address refused a request that came soon after another one (error 401: one connection for each
      account). The player asks for a file's start two times as it opens it (before and after it reads the end for the
      length), and both went through the provider. Now the second one, for a catch-up file whose length is known, goes
      to the address that the redirect gave (`DirectRanges.openAt`, `fileAgain`). A stream then opens with one request
      to the provider.
    - One failure straight after a skip turned the skip inside the minute off for as long as the screen stayed open
      (`skipFails`, `askFails`, `partFails`). Every later stream then started at the start of its minute, so a skip of
      30 s landed on the place before. Now a stream that played for 10 s clears them (`forgiveIfPlayed`): the skip is
      tried again, and a server that really cannot skip costs one failed try for each skip.
    - A stream that failed before it was ready opened again at the start of its minute, when its skip waited for it to
      be ready. `position()` now counts the skip that waits.
    - The player did not always find the length of a file that still grows, and such a stream played from the start of
      its minute. Its file is now noted with the time that it covers, and the skip into the minute is a part of the
      file (`streamReady`, `playPart(hop = true)`): one request, where the player's own skip made up to six.
    - Measured against the provider after the fix: one request to the provider for a stream, one request to the file's
      server for each skip, and five skips (forward and back) each landed within about 1 s.
  - `CatchupPartsTest` plays a stream through these paths: `fakeTs` makes an MPEG-TS file in memory (silent audio with
    the file's clock), `sinkRenderers` take its samples (`PlaybackEngine.renderersForTests`: a JVM test has no
    decoders), and `FakeProvider.catchupFile` serves it as the provider does (a redirect to the file's own address,
    `catchupOnce` for the refusal). `DirectRangesTest` and `CatchupSkipTest` test the parts. The counts further up came
    from temporary tests with a real sample and the real provider, which are not in the repository.
- **A provider that refuses catch-up** (1.67.6, the owner, 2026-12-27; `PlaybackViewModel.answered`). Measured with the
  owner's accounts at two upstreams:
  - One allows one stream, and holds the account for 26 to 136 s after it gives out a catch-up address: each request then
    gets 401, for the same channel and for live TV too. No open connection causes it, so there is nothing to close, and
    asking again does not make it longer. The player asks again every 5 s for 150 s (`RefusalWait`) and says why it
    waits. Live TV waits only when catch-up was asked for in the last 150 s (`CatchupRepository.askedLately`), so that a
    login that ended still shows its error soon. Films and episodes do not wait.
  - The same upstream lists catch-up for channels with no recording (404: 6 of 8 USA channels tried), and the other one
    answers those with nothing at all (200 and no bytes). Both are final at once: "This programme has no recording." A
    second try would get 401 and hide the answer, so the engine's own tries are off for 401 and 404 in catch-up
    (`answersPolicy`: ExoPlayer asks four times). A stream that played already, or that carries on after the one before
    ran out, gets the usual tries: its next minute can come later.
  - A catch-up address uses the provider's own clock. A channel with an empty listing does not tell it (5 of 35 tried), so
    `CatchupRepository.listing` then asks the account (`XtreamAccount.clockOffsetMs`). Before, UTC was taken, and a
    provider in Amsterdam played from an hour too early.
- **Catch-up at the wrong hour** (1.71.0, the owner, 2026-12-30: 11:00 played 10:00). The owner's provider says UTC
  everywhere (its listing, its account), but names its recordings an hour ahead.
  - Its recordings keep live TV's stream clock (PCR). So the app compares the clock at the start of the channel's live
    stream (`CatchupRepository.noteLive`, MPEG-TS only) with the clock at the start of a catch-up file (`CatchupClock`,
    core). A difference of whole half hours is a wrong time zone. Any other difference says nothing.
  - `CatchupPlayerViewModel.atRightTime` then opens the stream again with the correction, and checks that one too. A
    correction that was right is used for that channel while the app runs. It is kept for the playlist, on this device
    (`SettingsRepository.catchupShift`), once a second channel gives the same one: a channel's encoder can start again
    between a recording and live TV, and the difference can then look like a time zone. A wrong correction, or one whose
    address has no recording, is taken back and not tried again for the channel until the app starts again.
  - It needs a channel that played live since the app started, and then its catch-up. Until then, a playlist's catch-up, opened from the guide, can still be an hour off. The app does not ask for a live stream only to compare: a
    provider can allow one stream.
  - "Catch-up time" on the playlist's edit page (`playlist.catchupShiftMin`, database version 22; null is automatic) is
    the user's own correction, and turns the check off. It is in the backup and in the playlist sync. It also counts for
    M3U catch-up, which has no check. A TV with an older version that changes the playlist sets it to automatic again.
  - A kept correction is one number. After a change to or from summer time it can be an hour off until two channels are
    compared again.
- **A slow start of a film or an episode** (1.71.0, the owner, 2026-12-29). In a log from the owner's phone, 7 of 11 file
  servers answered "503" after 10 s, and the next one was asked. The app stopped the player after 20 s in all, often as a
  good server was about to answer. Now each new request starts the 20 s again (`StallWatch.Sample.requests`), up to 90 s
  in all. The user agent was not the cause.
- **Phone pages** (the owner, 2026-12-21): on a TV, the TMDB key panel and the playlist form (first launch, Add and
  Edit) show a QR code of a page that the TV serves on the home network while they are open (`ui/common/PhoneEntry.kt`,
  core's `PhoneForm`). The playlist page has the boxes of the type chosen on the TV, then the proxy's type and boxes
  (1.64.1). Since 1.64.3 (the owner, 2026-12-22), each box opens with what the form holds, passwords too, so that the
  user changes only what they need. Only the boxes changed on the phone are sent (each sends what it opened with
  beside it), so the TV keeps a box changed there since; a box emptied on the phone empties the form's. What the page sends only fills in
  the form: the user checks it and saves on the TV (`PlaylistPhone.kt`). The TMDB key's page stays empty, and ignores a
  blank key. Tests serve the page on the loopback address (`AppContainer.phoneAddress`).
- **Watch list and new episodes** (1.74.0, the owner, 2026-12-30 and 31; issue 287):
  - "Watch list" is the name shown for film and series favourites (`ui/common/WatchList.kt`). Channels keep
    "Favourites". The code, the saved data, the backup and the sync still say "favourite" for both. MyPlexPlayer keeps
    "Favourites".
  - `NewEpisodesCheck` runs after each update of the films and series (`SyncManager.lookForNewEpisodes`), with no schedule
    of its own. It is a job apart from the update: a look cut short must not make the stored lists due again. It looks only at the watch list's series whose `last_modified` changed (one request each, at most 30 in
    an update, one at a time through `ServerSlots`), and once at a series added to the list. A failed request changes
    nothing, and no error shows. With both settings off, it does nothing. An M3U playlist costs no request.
  - An episode is new when its `added` time **and** its place are after the last known ones (core's `NewEpisodes`): a
    provider that uploads old episodes again gives them new times. Measured at the owner's two providers: 44 of 50
    series had `last_modified` within 60 s of their newest episode, and none had it earlier.
  - Nothing added before the device got 1.74.0 is new (`SettingsRepository.newEpisodesSince`, not in a backup), nor
    anything added before the user put the series in the watch list (`vod_favourite.addedAt`, which a re-match keeps).
    A series that leaves the watch list is forgotten at once (`NewEpisodeDao.unfollow`). Another TV that gets the series
    from the sync later has the time of the last change there, a move too (`ChoiceLog`), so it can show fewer.
  - The row has each series once, with its most recent episode not watched. The launcher's row has the same cards, and
    never a restricted series. That row stays on the TV's home screen when it is empty (1.74.1, the owner, 2026-12-31), so
    that MyTVLauncher (1.5.2) can list it, and the user's choice of it is kept: a row made again is a new one.
  - A finished series comes back to Continue watching with the time when its episode was added, not the time of the
    update, so that each TV writes the same row (`VodRepository.bringBack`). "Remove from Continue watching" deletes the
    series' progress, so it stays off.
  - The provider's details do not say whether a series has ended: every series in the watch list is followed.
- **Search** (1.65.0, the owner, 2026-12-23; `data/SearchRepository.kt`):
  - Each kind (channels, series, movies, TV programmes) shows 30 results (`SearchLimits.STEP`). A kind with more has
    "More results" after its last one, which shows 30 more. The first new result then takes the focus.
  - The closest matches come first (`CHANNEL_CLOSENESS`, `TITLE_CLOSENESS` in Daos.kt): the whole name, then a name
    that starts with the text, then a later word that starts with it, then the rest, each in the list's order. "NCIS"
    comes before "NCIS Sydney". A channel is ranked by the name shown, and the channel with a typed number comes first.
    TV programmes stay in order of time.
  - Each word typed must be in the name, in the order typed, with anything between them (`searchArg`): "sky tennis"
    finds "Sky Sports Tennis", and "rob romesh" finds "Rob and Romesh Vs". The least lengths (2 letters, and 3 for TV
    programmes) count the longest word typed (`Asked.letters`, 1.66.8, from MyPlexPlayer's review), not the pattern:
    "a b" was 3 characters as a pattern, and searched the whole guide.
  - A film or series search tests every title (LIKE cannot use an index): about 90 ms for 200,000 films on a PC,
    whatever the text. It reads them from an index that has the title and the category, not from the table.
  - Section titles among the channels ("##### ENTERTAINMENT #####", in four of the owner's five provider lists) are
    left out of the search results, also for a typed number (1.66.3, `NOT_A_TITLE` in Daos.kt). They stay in the
    channel lists, where they divide a long list (see **Section titles**).
  - A channel's name shows in full (1.66.2, the owner, 2026-12-23): bold, over its category, which is smaller and
    dimmer. On a TV it has three lines (60 letters: 9 of 10 names in the owner's lists), and a longer name scrolls while
    its card has focus (`FoundName` in ChannelCard.kt). On a phone it takes the lines that it needs.
- **A card's options are the same on every screen** (1.72.0, the owner, 2026-12-30): Search and the Movies and Series
  grids had only "Open" and the favourite.
  - A film or series: `VodOptions` (`ui/vod/VodOptions.kt`), on Home, in the grids, in Search and for the launcher. A
    place adds only Move. Its `titleMoreActions` also gives a Continue watching film its options. A new option for a
    card goes there, not in a screen. The film page's More… has its own list (`FilmPanels`), as its panels are the
    page's: add the option there too.
  - Since 1.73.0 (the owner, 2026-12-30), the posters on "More like this" and on a person's page have it too, when the
    playlist has the title (`PickedTitleOptions`). A title that it does not have gets no options. An episode's Continue
    watching card has its series' favourite under "The show" (`titleMoreActions`), which the series page has as a button.
  - A channel: `ChannelOptionsPanel`. A TV programme found by Search gets the TV guide's options: the programme with its
    description, and Find (`findAction`).
  - `VodOptionsUiTest` compares the options of the same title on each screen.
- **Section titles** (1.66.6, the owner, 2026-12-24: "draw the section titles as dividers, but only if this doesn't
  increase load time or use more resources"): a channel whose name has "#" signs around it, or since 1.67.2 symbols
  ("✦●✦ UEFA ✦●✦": 810 of the 28,925 channels of the owner's sixth provider; two marks at each end, U+2500 to
  U+27BF, and the search's `NOT_A_TITLE` has the same rule) (core's `SectionTitles`,
  `ChannelEntity.sectionTitle`) is a divider in the TV's channel list (`SectionTitleRow`) and guide (`GuideTitleRow`)
  and on a phone (`PhoneDivider`). It does not play. Its options (holding OK, or a long press) are only the favourite,
  Move and "Hide channel": a title that was made a favourite before 1.66.6, or one in the way, can so be taken out.
  - It is still a row of its list: the lists' queries, order, pages and remembered row do not change. On a TV it
    takes the focus as a channel's row does, and OK does nothing.
  - It costs less than a channel's row: no logo, and no guide read. The name test makes no new text for a channel's
    name (`SectionTitlesTest`).
  - A channel change (the channel buttons, and the player's channel panel) passes over a title: it reads the channel
    that it goes to (`ChannelGuide.nextChannel`, `channelFrom`), under 1 ms on a PC. The list of ids has no names.
    Do not read the titles with a query: for 29,000 channels it took 16 ms after the list's own 27 ms on a PC.
  - That read takes time, so the channel buttons run one after the other (`zapJob`), and so do the panel's moves
    (`ChannelGuide.step`): each starts from where the one before went, so that quick presses each count. OK in the
    panel waits for the moves asked for (`ChannelGuide.settled`). A channel that an update removed since the list was
    read is passed over as a title is. A title's number typed in the player says "No channel".
- **A favourite's move does not wait for the database** (1.66.7, the owner, 2026-12-24: "Move in favourite channels on
  the home screen failed while the playlist was updating"). An update's writes hold the database, and the move
  waited for its own first write before it started: until then, the arrows moved the focus, not the tile
  (`MoveFavouritesUiTest` holds the database to show this).
  - `FavouriteMover.start` sets `moving` at once, and each step changes the order in memory (`Arrangement`, for one
    playlist's favourites of one type). The writes follow when the database lets them, in order, and a write of an
    older step is left out.
  - The orders as moved are in `MovedOrders`, one for the app (`AppContainer.movedOrders`): a move that shows must be
    stored also when its screen closes, and a screen that opens before the write must show it and count from it.
  - Home's rows show the order as moved (`arranged`, in `ChannelCardRow` and `titledRow`), until it is written and
    the row comes in that order by itself, or 10 s after the write.
  - Live TV's Favourites list and the Movies and Series Favourites grids are paged lists: there the move starts at
    once too, but the tile follows the database, so it can lag behind the arrows during an update.
  - `KeepInView` keeps all of the moving tile on the screen (1.69.2, the owner, 2026-12-28). It looks at each layout,
    not only at the step: a lazy list keeps its first card in place by its key, so the layout after a step to the left
    took the tile off the screen. Since 1.71.1 (the owner, 2026-12-30), it scrolls as the list does for the card with
    focus (`LocalBringIntoViewSpec`: about a third of the way along on a TV). Before, the tile went to the screen's edge,
    and the next place did not show.
- **Order of the Movies and Series grids** (1.65.0, the owner, 2026-12-23; `VodSort`, `sortedCards` in Daos.kt): a
  button over the grid goes through Default (the provider's order), A to Z, highest rated and lowest rated. It applies
  to All and to a category, not to Favourites or the newest, and is kept while the app is open.
  - All the titles are read in the order of an index (database version 21: `playlistId, title, categoryId` and
    `playlistId, rating DESC, title, categoryId`), so no page sorts 200,000 films. The category is in the indexes so
    that the rows a page skips are not read from the table. A category's titles are read from its own index and sorted.
  - "Lowest rated" leaves out the titles with no rating, which would all come first, and equal ratings are from Z to A
    there (the index read from its end). `QueryPlansTest` checks these plans.
- **A file's picture and sound labels** (1.67.3, the owner, 2026-12-24: "Show the resolution in the same way as
  MyPlexPlayer does", then "add the labels to the film page too"; 1.67.2 had the size in each episode's length line):
  the film page shows its file's labels (over its buttons on a TV, under who made it on a phone), and on a TV the
  episode with focus shows its own under its description ("1080p", "HDR10", "Dolby Digital 5.1": `VodDetails.badges`,
  `EpisodeInfo.badges`, `LabelRow` in DetailsParts.kt, named and placed as in MyPlexPlayer). A phone's episode list
  has none, as in MyPlexPlayer.
  - They come from the details that the pages read already (`info.video` and `info.audio`, the fields of ffprobe;
    core's `MediaLabels` and `PictureQuality`), with no other request and nothing stored (the owner: "if it has no
    cost", and for the sound "not if it requires extra queries"). The names are MyPlexPlayer's where it has one ("SD"
    for a picture smaller than "480p"), and are not translated. Not "HDR10+": these details do not say it.
  - The TV film page does not scroll, and its buttons must stay above the cast: in large text, the plot has one line
    fewer when the labels and the cast both show (`FilmLabelsUiTest`).
  - The Xtream API has no choice of quality: a provider can have the same series in another section with other files
    (one provider's English entry had 640 by 360, and its entry in the German section 1920 by 1080 with an English
    track). The owner did not want a list of a title's other versions: those sections are unticked.
- **A series' counts as labels** (1.67.4, the owner, 2026-12-26: the season's episode count was missing, and the
  counts were "crowded and complex"). Each place says one thing: the series page's left column is the whole show, and
  a row over the episode list is the open season (`ui/vod/SeriesCounts.kt`).
  - The show: its status in a label with a dot ("Continuing"), then "6 seasons" and "36 episodes". When the playlist
    has fewer than TMDB counts, "3 / 6 seasons" and "15 / 36 episodes". The facts line over them has only the show's
    year, genre and score: the season's name is on its button.
  - The season: its year and "4 / 6 episodes" (or "6 episodes").
  - Each season's button: its episodes not watched, at the button's right edge and apart from its name, on a dot
    that is only a little darker than the button (`UnwatchedDot`, in `SeasonPill` and the phone's `PhoneChoiceChip`).
    The owner: "distinct from the season number", "right-align the count", and "lower contrast".
  - The poster: the show's episodes not watched, in its top corner, as Plex shows it. Nothing when all are watched.
  - The owner's rulings: labels, not text ("I like the X/Y"), no bars under the counts, and the unwatched count, not
    the watched one.
  - No other request: TMDB's details give each season's episode count, and the page has each episode's play state.
    TMDB counts episodes that are announced and not yet shown, and does not count specials (season 0).
  - `SeriesCounts.kt` draws from plain numbers (`Counted`, `counted`), and MyPlexPlayer takes it as it is. Each app
    counts in its own way (the owner: MyPlexPlayer "will be able to get better counts, as the server already provides
    them"): here `ShowCounts` and `SeasonCounts` in SeriesStatusLines.kt, from the playlist and TMDB.
  - A screen reader gets one text for each label ("3 of 6 seasons"), which the tests read too (`SeriesCountsUiTest`).
  - A series' seasons are those that its episodes are in (1.67.5, the owner's provider, 2026-12-27: "1 / 2 seasons"
    and "22 / 23 episodes" beside one season button). The provider's own list of seasons named only season 1.
    `toSeriesDetails` (core) took the seasons from that list, so season 2's ten episodes had no button. The list now
    gives only the names. A season in the list that has no episodes still gets no button.
- **Scroll bars** (1.65.0, the owner, 2026-12-23): the lists of Settings › Categories have one (`ui/common/ScrollBar.kt`,
  `Modifier.scrollBar`), always there while the list does not fit, to show how long the list is.
- **The app that plays trailers** (1.66.0, the owner, 2026-12-23; `ui/common/TrailerApps.kt`): Settings › Misc ›
  "Play trailers with" is System (the default: any app that opens the YouTube address, and the system asks when there
  are several), YouTube, SmartTube or SmartTube beta (`Settings.trailerApp`).
  - A named app gets the trailer directly (`setPackage`). If it is not installed, the system's way is used, then the
    QR code panel. A Vimeo trailer always goes the system's way. A SmartTube choice tries the version chosen, then the
    other version (it plays incognito too), before the system's way.
  - The setting is read before the press (`rememberTrailerOpener`), so the trailer opens at the press. A backup
    restore keeps this device's choice.
  - SmartTube (`org.smarttube.stable`, `org.smarttube.beta`) plays incognito, always (the owner: "if the app supports
    it"): the Boolean extras `INCOGNITO_INTENT` and `finish_on_ended`, and "&t=1s" on the address so that it starts
    from the beginning. An older SmartTube ignores the extras. The YouTube app (`com.google.android.youtube.tv`, then
    `com.amazon.firetv.youtube` and `com.google.android.youtube`) has no such extra, so its trailers are in the history.
  - The address is the https watch page, not "vnd.youtube:" (see `rememberTrailerOpener`). No `<queries>` entry is
    needed: the app starts each way and catches `ActivityNotFoundException`.
- **Text fields are built for a TV remote:**
  - Server addresses get no autocorrect or capitals.
  - Passwords are shown, not hidden.
  - The keyboard's Next moves to the next field.
- **Options menu:** holding OK opens it, and so does the remote's Info/Menu button. Releasing OK must not also start
  playback.
- **Backup:**
  - Backup is one plain JSON file with a fixed name, overwritten each time, and no encryption or schedule.
  - Permissions are asked for only when backing up or restoring.
- **Licences** aren't a reason to avoid the best library.
- **Sync between TVs** (`data/ProgressSync.kt`, the owner, 2026-11-03):
  - It is off by default. While it is off, it makes no requests, starts no jobs and writes nothing more.
  - A sync runs in the background and never holds up a page or playback. Pages show what it brings in through
    their database lists.
  - Only one sync runs at a time. A request made while one runs is dropped, not queued.
  - It does not need to be instant. Saves during playback only mark a change.
  - Leaving the app with changes not sent finishes the sync in the background (`ProgressSyncWorker`).
  - Since 1.12.0 it also syncs the user's choices (the owner, 2026-11-04): favourites, recently watched channels,
    hidden channels, ticked and restricted categories, and guide choices. Not the PIN, and the playlists only as below.
    - A repository records each user change through `ChoiceLog` (table `sync_choice`), also while the sync is off;
      `SyncedChoices` applies other TVs' choices through the same repositories. The newest change wins.
    - In a whole refresh (as when the app opens), movies and series wait for a sync that runs before they read their
      categories (`SyncManager.syncVod`), and a
      request for them that a later start covers is dropped (1.51.0): otherwise the choices that the sync brings when
      the app opens load them two times.
    - A change of live TV categories updates only the channels, then matches new channels to the guides as last
      downloaded and downloads only the guides that are out of date (`SyncManager.refreshChannels`, 1.51.0).
      `SyncManager.unlessCovered` drops a request for the channels, or for movies and series, that a later update covers.
    - A new kind of choice needs a `ChoiceKinds` name, a record call where the user changes it, a branch in
      `SyncedChoices.apply`, and a seed if choices from before can exist.
  - **Sync playlists too** (1.68.0, the owner, 2026-12-27: "an option to sync playlists between TVs … this includes the
    credentials. The creds can be base64 encoded, but not encrypted. This feature can be off by default"):
    `SyncedPlaylists`, `PlaylistLog`, core's `SyncedPlaylist`.
    - A setting of each TV (`SyncAccount.State.playlistsToo`). Only a TV with it on puts its playlists in its file, or
      takes the others'. Turned off, they leave its file, and stay on every TV.
    - What the user typed syncs: the name, address, login, film and series addresses, and proxy. The newest change wins, for
      the whole playlist. A playlist has an id for this that stays when its name or server change (a row of
      `sync_choice`, so there is no new database version).
    - A sync takes the playlists first: a playlist's name and server make its key for the progress and the choices. A new
      one gets its categories before the choices, so that the other TV's ticks count before the lists download.
    - A delete reaches the other TVs, so "Delete playlist" then asks first. A playlist that a TV had when it turned the
      setting on, or that a backup brought back, is not deleted by an older delete (`ChoiceKinds.PLAYLISTS_SINCE`): it
      goes back to the others.
    - Two accounts at one provider with the same name stay two: the first id has the user name in it (`firstId`). A
      change by the user always counts as newer than what it changes, also when the other TV's clock is ahead.
    - A TV that takes a change writes its own file again, so that an old login or a deleted playlist leaves it. Signing out
      or stopping with no connection cannot delete the file: another TV deletes it after 60 days (`removeOld`).
    - The first page's "Get playlists from another TV" opens the sign-in, which then turns the setting on.
    - Never put a playlist's details in a log: `toString` leaves the login out.
    - The README and `docs/privacy.html` say what goes to Google Drive: change them with it.
- **When a device uses the proxies** (1.69.0, the owner, 2026-12-28: a phone away from home cannot reach the proxy there, and
  uses a VPN; `data/ProxyChoice.kt`): Settings › Misc, and under "Sync playlists too", has "Use the playlists' proxies":
  Always, At home only, or Never.
  - It is a setting of each device, never synced or restored. The playlist keeps its proxy and syncs it: a sync that left
    the proxy out would let a phone's change take it from the TVs.
  - `ProxyClients.forProxy` asks for each request, so everything follows it, also a stream that plays as the phone
    leaves home. "Check proxy" and the images use `through` (the images follow `ProxyChoice.used`).
  - The home network is known by its router, subnet, domain and IPv6 routers (core's `HomeNetwork`), not by the Wi-Fi's
    name, which needs the location permission. One network is kept, set only with its own row; until then the
    proxies are used.
  - On the home network, a proxy that does not answer is an error: the app never goes around it there.
  - "Only warn when no proxy is in use" (1.69.1, the owner, 2026-12-28), under "Warn if VPN is not connected" and off by
    default, hides that warning while the active playlist's proxy is in use (`AppContainer.proxyInUse`). It does not check
    that the proxy works: the app never goes around it, and "Warn if the proxy is not working" checks that. "VPN on" still shows.
- **A switch of playlist updates only what is out of date** (1.69.0, the owner, 2026-12-28; `SyncManager.switchTo`): 12
  hours, as when the app opens. Each playlist's lists stay stored. An update asked for while a playlist is not in use, or
  cut short by a switch, makes it due (`orDue`, `PlaylistRepository.setDue`), so that a change of login or categories
  still counts at the next switch. One that failed is tried again at the next switch too, while the app runs.

## Open items (as of 1.1.0, released)
- **Google Play:** each release uploads the `.aab` to closed testing (`alpha`); set-up is in RELEASING.md. Production is
  promoted by hand in Play Console.
- **Done:** emulator smoke tests on CI for pull requests (`.github/workflows/emulator.yml`: Android TV 7.1, Android TV 9 and Google TV
  16, free on GitHub's standard runners for a public repo). Tests live in `app/src/androidTest`; a build adds an
  x86/x86_64 ABI only with `-PemulatorAbi=<arch>` (any build type, because the benchmark builds come from release;
  `release.yml` does not use it). `.github/scripts/start-emulator.sh` boots the emulator itself:
  Google TV 16 drops off adb for a second or two after boot, which the usual runner action doesn't wait out.
  - A remote key in a smoke test goes through `press` (SmokeTest.kt), which waits until the app's window has the
    device's focus. On Android TV 7.1, a key was refused once in about 90 runs, because another app's window had the
    focus ("Injecting to another application requires INJECT_EVENTS permission", 2026-12-23). The cause was not found:
    83 more runs with the focus recorded did not show it. A failure now names the window that has the focus, and a
    failed run saves the device's log (`logcat.txt` in its report).
  - MyPlexPlayer's log of the same kind of failure showed a probable cause (2026-12-27): the image's own Live Channels
    app (`com.android.tv`) crashed 4 s after the boot, and its error window kept the focus. `start-emulator.sh` now
    turns that app off, as MyPlexPlayer's does.
- **Baseline profile** (1.49.0, the owner's choice, 2026-12-03): `app/src/release/generated/baselineProfiles/` is
  committed, and release builds include it. The **Benchmarks** workflow (`benchmark.yml`, started by hand only) makes
  it again with `:baselineprofile` on an emulator, and measures start-up, the TV guide and channel changes. If the
  Fire TV Stick 4K does not start faster with it, remove it.
- **Optional:** per-entry user agent / referrer for M3U films and episodes.
