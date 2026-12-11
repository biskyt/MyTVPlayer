# CLAUDE.md: working on MyTVPlayer

MyTVPlayer is an Android TV IPTV player that also runs on phones and tablets by touch. It's written in Kotlin with Compose for TV, Media3/ExoPlayer and Room.
- Modules: `app` (Android) and `core` (pure Kotlin: parsers, key mapping, Xtream client).
- The repo is `biskyt/MyTVPlayer` on GitHub. It moved from `biskyt/tvapp`, which still redirects.
- **Its sister app, MyPlexPlayer** (`biskyt/MyPlexPlayer`, a Plex client), started as a copy of this one with its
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
   - CI runs `:core:test :app:recordRoborazziDebug` (the unit tests, recording screenshots to `app/screenshots/`; don't
     commit those unless meant to). The emulator runs are on PRs (or started by hand), and skipped when every
     changed file is one that can't reach the app: `.md`, `docs/`, `store/`, JVM tests and screenshots, the benchmarks
     (`baselineprofile/`), or the other workflows and their scripts (the list is `paths-ignore` in `emulator.yml`).
8. Releases are built only for a tag, never for a plain merge to `main`. After each merged app change (see the standing
   instructions), start `release.yml` for `v<versionName>` on `main`. It signs and publishes the GitHub release with the APK and SHA256SUMS.
   - **It does not run the checks and tests again** (the owner, 2026-11-24, as MyTVLauncher): the PR's CI ran them on
     the same code. Its first step checks that the PR merged as that commit has CI (`build`) and every other check run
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
- **GitHub tools:** use owner `biskyt`, repo `MyTVPlayer`. The old name `tvapp` redirects for most calls, but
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
- **Category columns are in A to Z order** of the names shown (`distinctLabels`), after the fixed entries (the owner,
  2026-11-03).
- **Saved data stays language-neutral.** The app saves blank values, ids or codes and names them when shown:
  `programmeTitle`, `categoryLabel` / `.label`, `GuideError.text`, `groupLabel` (in `data/CoreText.kt`) and the episode
  and season names. Never save app words (an English "Other" or "No title" was saved before 1.1.0). `SavedTextTest`
  covers this.
- **Check that translated text fits** with the store screenshots in a language:
  `./gradlew :app:recordRoborazziDebug --tests '*StoreAssetsTest*' -PstoreAssets -PstoreLanguage=<tag>` writes them to
  `app/build/store-assets/<tag>/`. Without `-PstoreLanguage` it rewrites the committed store listing assets
  (`store/graphics` and `store/screenshots`).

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
- **Detekt limits:**
  - `AppUiTest` is near `LargeClass` (600 lines), so put new UI tests in their own class.
  - Composables near the complexity limit: `CategoryColumn`, `GuideGrid`, `AppRoot`.
- **Performance tests assert allocations, not CPU time:** CPU time grows with other test JVMs running alongside, as
  in CI and release (see `ProgrammeKindTest`).
- **Reproducing a flaky test:** Gradle's build cache replays test results. Use `--no-build-cache` with
  `:core:cleanTest :app:cleanTestDebugUnitTest`, and run core and app tests together, as release does.
  - App tests run in a JVM per two cores (`maxParallelForks` in `app/build.gradle.kts`), so which classes ran before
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
- **User-Agent:** every stream and download sends `MyTVPlayer/<version> (+https://github.com/biskyt/MyTVPlayer)`. Wikimedia requires an identifying UA. A per-entry `http-user-agent` in an M3U overrides it for live channels.
  - Films and episodes from M3U feeds don't store a per-entry UA yet. That was offered and isn't done.

## The owner's setup
- **Owner's devices:** they test on an Android TV 10 TV and an Android phone. The phone needs the touch UI.
- **Test playlists** (the owner, 2026-12-02):
  - To test live TV, use the iptv-org playlists (https://iptv-org.github.io/), not the owner's free playlist.
  - To test films and series, use the owner's free playlist (https://biskyt.github.io/legalFreeIPTVplaylist/).
- **Copies of the owner's provider lists** (the owner, 2026-12-04): `tools/provider-snapshot.sh` saves the live,
  film and series lists, their categories and the guide to `provider-snapshots/` and a dated `.zip`, with the login
  from `.env`. Both are git-ignored and private: never commit them or put them in a public place.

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
- **Audio passthrough** (Dolby Atmos and other surround formats go to the soundbar or TV) is on by default, with a
  setting to turn it off.
- **Subtitles** default to forced subtitles only, in the system language. Settings choose the default language or
  turn subtitles off.
- **Back stops playback.** There's no picture-in-picture.
- **Skip forward in paused live TV** (1.54.0, the owner, 2026-12-04):
  - `PlaybackEngine.behindLiveMs` measures how far the picture is behind live. For HLS, it uses the live point. For
    MPEG-TS, it uses `LiveLag`: the time since the stream was first ready, less the video time played.
  - Less than 15 s behind counts as live, because an HLS live point moves only once per segment.
  - Without catch-up, ▶ behind live goes back to live: HLS seeks to the live point, MPEG-TS opens the stream again.
  - With catch-up, ◀ ▶ start from where the picture is. ▶ to a point in catch-up's newest minutes goes live, and a
    point before them plays catch-up. "Live" shows when it goes live.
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
    hidden channels, ticked and restricted categories, and guide choices. Not the playlists, their logins or the PIN.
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

## Open items (as of 1.1.0, released)
- **Google Play:** each release uploads the `.aab` to closed testing (`alpha`); set-up is in RELEASING.md. Production is
  promoted by hand in Play Console.
- **Done:** emulator smoke tests on CI for pull requests (`.github/workflows/emulator.yml`: Android TV 7.1, Android TV 9 and Google TV
  16, free on GitHub's standard runners for a public repo). Tests live in `app/src/androidTest`; a build adds an
  x86/x86_64 ABI only with `-PemulatorAbi=<arch>` (any build type, because the benchmark builds come from release;
  `release.yml` does not use it). `.github/scripts/start-emulator.sh` boots the emulator itself:
  Google TV 16 drops off adb for a second or two after boot, which the usual runner action doesn't wait out.
- **Baseline profile** (1.49.0, the owner's choice, 2026-12-03): `app/src/release/generated/baselineProfiles/` is
  committed, and release builds include it. The **Benchmarks** workflow (`benchmark.yml`, started by hand only) makes
  it again with `:baselineprofile` on an emulator, and measures start-up, the TV guide and channel changes. If the
  Fire TV Stick 4K does not start faster with it, remove it.
- **Optional:** per-entry user agent / referrer for M3U films and episodes.
