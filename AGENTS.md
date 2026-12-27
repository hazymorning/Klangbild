# Klangbild

These are the notes for AI assistants working on this repository. They describe things as they
are now and cover only what the code and tests don't show. When a change makes a line here wrong,
fix it. Add a line only for something a future session couldn't learn from the code. Leave out
history, which Git keeps, and don't quote or refer to chat conversations.

## What Klangbild is

Klangbild is a calm picture of the music that's playing, made to decorate a room. It isn't a
generic media player, since there are enough of those already. Its design is the whole point.

Every change should make that design better and meet its standard. Nothing should make it more
like a player, so there are no buttons, icons or other controls on the screen (the remote works
without them) and nothing that draws more attention than the cover.

Build only what was asked for. Add a feature, a setting, a line in these notes or a sentence
anywhere because it's needed, not because it can't hurt.

It's an Android TV app for Home Assistant and Music Assistant, built for a 4K Android TV box with a
weak GPU connected to an OLED TV, and it's sideloaded. The first phase, the Now Playing screen, is
nearly finished. The second is a calm music visualizer.

## Writing

This covers everything people read: the UI in both languages, the phone's setup page, the README,
release notes, commits, pull requests, issues, discussions and code comments.

- Write plain, standard English, the way a native speaker would write it on GitHub. Use US
  spelling and the usual words for things, like track, lyrics, queue, library and Now Playing.
  Comments and names use the same words: the cover is the image on screen, the artwork the image
  a source gives.
- Use as few words as the information needs, and make every sentence tell the reader something
  new. Keep text short by leaving things out, not by writing clipped sentences.
- Keep the tone friendly and modest. Use periods and commas for most things and a colon only where
  it really helps. Don't use dashes as punctuation, emoji, exclamation points or marketing
  language.
- These rules describe how a text should read, not phrases to reuse. Write every text fresh, the
  way a person would, and never meet a rule with the same stock sentence or pattern each time,
  like ending every bug fix with "That should no longer happen." or opening every point with a
  bold label and a period or colon.
- Only claim what has been verified, and claim behavior on a real device, like the frame rate,
  waking the TV over CEC or the screensaver, only once it has been verified there. Never say
  publicly whether something was tried on a real TV.
- Don't mention brands of lights, speakers, media players or TV devices anywhere. Data used to
  recognize them, like the words in `SpeakerLabel`, is fine.
- The UI is in English, with German in `values-de`. No English sentence in the UI is longer than
  its German translation (`LanguageTest`). Menu labels use the words people know from TVs and
  phones, and their values are plain words. Name a setting by what the viewer sees or does, never
  by how it works ("Screen off: When no one’s here"), and make sure it reads naturally in German
  too. Its explanation says in plain, whole sentences what the viewer will notice, like "A minute
  after everyone has left the room, the screen goes black while the music keeps playing."
  Everything else in the repository is in English.
- Music metadata keeps its own typography (`TrackText`). Dashes in string literals and test data
  are data, so never change them with find and replace.

By kind:

- **README:** short, addressed to the reader and never in the first person, with the longer parts
  in `<details>` sections. GitHub renders alerts like `> [!NOTE]` only outside `<details>`, so use
  a plain quote inside one. The pictures are in `docs/screenshots/`. `ReadmeShotsTest` renders
  the screens, and `tools/make_readme_pictures.py` places them in a room, draws the logo and the
  download button and gives every picture and the video the same rounded corners, made
  transparent in the files, since GitHub ignores styles. Run both again when the look changes.
  The download button links to `releases/latest/download/klangbild.apk`, so every release's APK
  must be named `klangbild.apk`.
- **Release notes** go in `docs/releases/<tag>.md`, under `### New`, `### Better`, `### Gone` and
  `### Bug fixes` as needed. They're for people who use the app, so each point says in one short
  sentence what they'll notice, without details of the design or of how it works, and small
  changes of one kind share a point, like "The setup screen got a few design improvements." Write
  more only where a point would be unclear without it. A point under New starts with the
  feature's name in bold, like "**Artist info** shows a few sentences about the artist next to
  the cover.", and says if it has to be set up or turned on. Use everyday words without
  addressing the reader, include only what's known to work, and say what's different without
  promising a result or calling a problem fixed for good. `ci/check-release-notes.py` checks
  their form, the length of each point and words that don't belong.
- **Commits and pull requests:** commit subjects under 60 characters, PR descriptions under 300
  characters, both in plain sentences about what changed and why.
- **Issues** are for bugs and use the form in `.github/ISSUE_TEMPLATE/bug_report.yml`. Ideas and
  questions go in Discussions.
- `docs/` holds only the release notes and the README's pictures. Put the effort into the app, not
  into more documentation.

Keep AI branding out of the repository, commits, pull requests, comments, issues and releases, so
no folders or files of an AI tool like `.claude/` or `CLAUDE.md`, no "Generated with" or "Generated
by" lines, no Co-Authored-By and no session links. If a tool adds a footer automatically, remove it
right away. Commits are unsigned and authored as
`hazymorning <302314336+hazymorning@users.noreply.github.com>`, which the cloud environment sets.
If `git config` says otherwise, set it before the first commit.

Push work to a branch named after a German word related to sound, never to a cloud session's own
branch (`ccr-…`, `claude/…`). Use lowercase, and write ä, ö, ü as ae, oe, ue and ß as ss. Pick a
word that isn't already a branch on GitHub and, if possible, fits the work, like `auftakt` for
something new, `missklang` for a fix, `nachklang` for a follow-up or `stimmgabel` for tuning. This
is standing permission to push to that branch and open a pull request from it. A session's work
goes on one branch, with a commit for each change, and into one pull request, however many tasks
it covers.

## Build and test

```bash
export LC_ALL=C.UTF-8                                          # test names and data contain umlauts
./gradlew testDebugUnitTest                                    # every module's tests, without the pictures
./gradlew testDebugUnitTest -Pklangbild.pictures -Proborazzi.test.record=true   # with every picture, written to each module's build/screenshots/
./gradlew :ui:testAndroidHostTest --tests '*StageTest*' -Pklangbild.pictures -Proborazzi.test.record=true   # only the stage tests
python3 ci/compare-pictures.py before/ layers/ui/build/screenshots/ changes/   # compares with a copy made before the change, changed pictures go to changes/
./gradlew :androidApp:lintRelease                              # lint over the app and every layer
./gradlew :androidApp:assembleRelease                          # minified APK, signed with the debug key
python3 ci/check-release-notes.py docs/releases/v2026.12.0.md  # the form, length and wording of a release's notes
python3 tools/make_launcher_assets.py                          # banner, icons and the setup screens' logo from tools/logo.svg
python3 tools/make_readme_pictures.py                          # the README's mockups, logo and download button
./gradlew :speaker:testAndroidHostTest --tests '*EndToEndTest*' -Pklangbild.sendspin=$PWD/venv/bin/python   # first: python3 -m venv venv && venv/bin/pip install 'aiosendspin[server]==14.0.0'
ffmpeg -i klangbild.mp4 -an -c:v libsvtav1 -preset 5 -crf 32 -g 300 -pix_fmt yuv420p10le -svtav1-params tune=0 -f avif docs/screenshots/film.avif   # the README's video, from the promo video kept outside the repository, then make_readme_pictures.py film rounds its corners
```

- `local.properties` holds `sdk.dir=/opt/android-sdk` and isn't committed. The SDK levels are in
  the version catalog. minSdk is 28 because the v3 release signature needs it.
- Kotlin and lint warnings fail the build. Give every suppression a one-line reason.
- In a layer, `testDebugUnitTest` runs its tests on all three targets (`allTests`). `--tests`
  needs one target's task: `testAndroidHostTest`, `jvmTest` or `wasmJsBrowserTest`. The
  WebAssembly tests run in headless Chrome through Karma, which finds it through `CHROME_BIN`. As
  root, point that at a script that runs Chrome with `--no-sandbox`.
- Gradle and Robolectric try Google's Maven mirror first, since Maven Central rate-limits shared
  IPs.
- Picture tests render screens and assert nothing. They're annotated with
  `@Category(Pictures::class)` and only run with `-Pklangbild.pictures`. Pictures aren't
  committed. CI renders them all, and on a pull request it also renders the base branch and
  compares every picture (`ci/compare-pictures.py`, artifact `picture-changes`). A difference
  doesn't fail the run, so read the job summary. A refactor must leave every picture identical. To
  check that locally, copy `layers/ui/build/screenshots/` and `layers/art/build/screenshots/`
  before the change and compare them afterward.
- Renders must be identical on every run. Stills wrap their content in `Fixtures.Still { }`, which
  provides `LocalStill`, and animations use `createComposeRule()` with
  `mainClock.autoAdvance = false`.
- Tests that need UI strings use `TestTexts.german` or `TestTexts.english()`. Renders are German by
  default (`Fixtures.texts`).
- To judge motion, take the frames that `FlowMotionTest` and `TransitionTest` write, tile them
  into a contact sheet with Pillow, and look at it with the Read tool.
- The emulator smoke test talks to `ci/fake_ha.py`, a stand-in Home Assistant. With it running
  locally, `-Pklangbild.fakeHa=http://127.0.0.1:8123` lets `FirstLaunchTest` talk to it. The
  speaker's end-to-end tests play from aiosendspin 14.0.0 (`ci/sendspin_server.py`), the version
  Music Assistant 2.11.1 runs, and the smoke test from 10.2.0, the version 2.10.7 runs.
- CI runs three jobs in parallel: the release APK (followed by the emulator smoke test and the key
  rotation checks), every module's tests with their pictures, and lint. On a pull request a fourth
  job renders the base branch's pictures. CI doesn't run for a change that only touches the
  README, AGENTS.md, LICENSE, `docs/`, `tools/` or the issue templates. Manual runs and the tag
  of a release that isn't out yet always run everything.

## Modules

- Every layer is a Kotlin Multiplatform library in `layers/<package>/` with android, jvm and
  wasmJs targets. Its code is in commonMain, which uses no `android.*` or `java.*`, so a desktop
  or web app would need only its entry point and its platform's implementations (a browser also
  needs ChaCha20-Poly1305 for Sendspin, which WebCrypto lacks). What a layer needs from its
  platform is an interface or an `expect` in commonMain, with Android's implementation in
  androidMain. `testDebugUnitTest` also compiles commonMain on its own, which catches calls that
  every target has but common code doesn't.
- The app itself is `androidApp/`, since AGP 9 doesn't allow Kotlin Multiplatform in an app
  module, with MainActivity, KlangbildApp and its `AndroidPlatform` (what `AppGraph` needs from
  Android), SpeakerService, the screensaver, the manifest and the launcher resources.
- Shared build setup lives in `build-logic/` as convention plugins (`klangbild.android.application`,
  `klangbild.multiplatform`, `klangbild.compose`, `klangbild.robolectric`). The Compose compiler
  also runs on the layers whose classes the screens use, so Compose treats those classes as stable.
- A layer depends only on the layers its build file lists, and `LayersTest` checks that the
  dependencies point downward. Project dependencies are `implementation`, and an external library
  is `api` only when its types appear in the module's API.
- All texts are in `layers/text/strings/`, which the build turns into Kotlin (`GenerateTexts`,
  read as `texts[Strings.x]`), so `Texts` works the same everywhere. Lint doesn't read them, so
  `GenerateTexts` checks them as lint would, apart from spelling. Only the app's name, which
  Android shows, is a resource of androidApp. The fonts are Android resources of `:ui`, which its
  `skikoMain` (the JVM and the browser) reads as Compose resources. A layer ships the R8 rules its
  libraries need in `consumer-rules.pro`.
- Tests are in commonTest, which runs on all three targets, unless they need Android, Robolectric
  or a JVM library (androidHostTest) or the JVM's own classes (jvmTest). Tests live in the module
  of their package. A test that needs a layer above its own goes in the lowest module that depends
  on that layer, like `DesignRulesTest` in ui. Test helpers shared by several layers are separate
  modules (`art-testing`, `text-testing`, `domain-testing`, `app-testing`). A test that reads a
  file outside its module gets the path from the build (`reads` in build-logic).

From the bottom up:

| Module | What's in it |
| --- | --- |
| math, json | small helpers like easing, a seeded random source and JSON strings |
| text | every UI string, `Texts`, the language setting and how each region writes numbers and dates |
| color | Oklab, cover palettes, the lamp light that tints every color (`Lamp`), the light and dark background, contrast |
| art | generated art for tracks without a cover |
| sound | the sound feed for the upcoming visualizer, with loudness, bands and beats |
| domain | the model and its rules: tracks, player state, the queue, progress, chapters, the sleep timer |
| sendspin | Music Assistant's protocol for synchronized audio |
| render | the stage grid and the work done once per track (`SceneBuilder`) |
| data | Home Assistant, Music Assistant and loading artwork |
| config | the settings, their encrypted store, the settings menu and the quick settings |
| lights | the lights behind the TV |
| setup | the phone's setup page and its small web server |
| speaker | the TV as a Sendspin speaker |
| app | `NowPlayingController`, which turns everything into one `UiState`, the remote's keys and `AppGraph`, the wiring |
| ui | the Compose Multiplatform screens |

## Releases and signing

- CI signs release APKs (`ci/sign-release.sh`) with APK Signature Scheme v3 and a signing
  certificate lineage, so installs signed with the original key (every release up to 6.0.0) still
  update in place. The key, its password and the lineage exist only as repository secrets
  (`RELEASE_KEYSTORE`, `RELEASE_KEYSTORE_PASSWORD`, `RELEASE_LINEAGE`). Never create a new key or
  lineage, even with `ci/make-lineage.sh`, because every installed copy would refuse the update.
  `ci/rotation-check.sh` tests the update path on API 28 to 36 with throwaway keys.
- The app declares no signature permission of its own. The original key has no permission
  capability in the lineage, so an update that declares one would be refused. That's why the
  manifest removes the one AndroidX core adds.
- Versions are calendar-based, like Home Assistant's. `v2026.11.0` is the first release in
  November 2026 and `v2026.11.1` the next one that month. A beta is `v2026.11.0-beta.1`.
- A pushed version tag publishes a release right away, but a beta tag publishes nothing. A manual
  CI run on main with the version in the `release` input makes a draft instead, and a beta draft
  can come from any branch. Publishing a draft creates its tag, and that tag's run skips every
  job, since the draft's own run built and tested it. Git in a cloud session can't push tags, so
  start manual runs with the GitHub tools.
- The owner publishes drafts. Publish a release or push a version tag only when the owner
  explicitly tells you to. Getting a release ready means writing `docs/releases/<tag>.md` until
  `ci/check-release-notes.py` passes, checking the README for em dashes and emoji, and, when
  asked, making a draft with a manual run.
- If Check for updates is on in the menu (it's off by default), the app asks GitHub for the
  newest release (no beta or draft) when it starts, at most once a day (`Updates`). OK on Update
  asks right away, or shows the new version's release notes point by point (`ReleaseNotes`), and
  OK there installs it through Android's installer, which asks first. It downloads the release's
  `klangbild.apk`, so a release must have one.
- The "Tidy up" workflow, run by hand after a release, keeps the newest calendar releases (five by
  default) and deletes the older ones with their tags, the drafts a release has overtaken, and the
  branches that are merged or, with no pull request open, older than the newest release.

## Design

These rules hold for every change, including settings that are off by default. The exact numbers
are in the code, and the tests named here check them.

- The cover is the heaviest and tallest thing on screen. The text block beside it takes at most
  62% of its height (`BLOCK_SHARE`). Nothing frames a cover, so no shadow, outline or mat
  (`NoFrameTest`), and every cover fills its square (`CoverFillTest`).
- The layout follows `StageGrid` and is centered on what's actually drawn, in both languages
  (`CenteringTest`). Only the cover edge to edge stands at the screen's left edge, at its full
  height, with the column in the middle of the rest (`EdgeToEdgeTest`). The whole screen drifts by
  up to 3 dp to protect the OLED.
- Spaces grow with what they separate: the lines of one entry stand closest, then two entries,
  then what frames them (`Rhythm`). A space runs from the descenders of the line above to the cap
  height of the line below, never from the baseline, so the space under the title grows with its
  size and a y or g never crowds the next line. In the queue's list the song stands in the middle
  between the status line and the rows, and the last row ends at the column's foot, where Up next
  would end (`CenteringTest`). Judge spacing by measuring the ink of every gap in the rendered
  pictures, with titles whose letters reach down, not by eye.
- There are two typefaces. Jost is for titles of 24 sp and up, the clock, headings and all numbers
  (`titleType()`), and DM Sans is for the smaller text (`textType()`). Text is in sentence case,
  without italics, and never in the system font. Letter spacing only makes slight optical
  corrections, tighter for large type and looser for small text and for what people type from
  the screen. Outside the debug overlay, nothing is smaller than 15 sp. Balanced lines go through
  `LineBalancer` or `BalancedText`, so the JVM and the browser get them too.
- Text comes in three inks, near-neutral with a hint of the cover's color, each with a contrast of
  at least 4.5:1 against its background (`DesignRulesTest`). Never pure white. Lines fading away
  from the one being sung or spoken are exempt.
- The screen looks the same at any time of day. Only the background (light by day, dark at night)
  and the brightness of the lights follow the sun.
- Motion is calm. Things fade and crossfade, nothing slides or bounces, the screen never goes dark
  during a track change, and only one transition runs at a time. Whatever arrives meanwhile waits,
  and only the newest runs next. Per frame, only alpha, transforms and color filters change. Heavy
  work like blurring and palettes happens once per track in `SceneBuilder`. CI doesn't measure
  frames, so these rules are the only guard.
- States are shown as words in the status line, never as icons, like "Living room · Paused" or
  "Volume 35%".
- Every setting is always in the menu. One that needs something set up first is dimmed, its
  explanation says what's missing, and pressing OK opens the setup.
- Commands only go to Home Assistant when the player's `supported_features` allow them.
- Home Assistant is used only through its documented interfaces. Tokens are encrypted at rest and
  only ever go to the address they were issued for. Every request that carries a token goes
  through `Platform.tokenHttp`, on Android an OkHttp client in `KlangbildApp.kt` that follows no
  redirects and caches nothing. Plain HTTP only goes to private addresses, which `CleartextGuard`
  checks before sending and again on every hop. A refresh token Home Assistant has refused is
  never tried again, since Home Assistant counts every attempt as a failed login. The app logs its
  connection steps under the tag `Klangbild` and never logs a token.
- Music Assistant is optional, and everything works with Home Assistant alone.
- Notifications are off by default, since turning them on adds this TV to Home Assistant as a
  device (a mobile app registration), which stays until someone deletes it there.
- The "Play here" setting, which makes the TV a speaker, is off by default. While it's off, none
  of it runs: no service, thread or connection (`SpeakerServiceTest`). Its key is generated once
  and kept, because a new key would show up as a new speaker in Music Assistant and a new entity
  in Home Assistant. It has been in daily use on the owner's TV and plays well.
- Klangbild saves the state of the lights behind the TV with `scene.create` before taking them
  over and restores it afterward. If someone else changes a light, Klangbild leaves it alone until
  the next time music starts.
- The setup page on the phone uses the phone's own system font under the logo, in sentence case,
  with no icons, shadows, gradients or pill buttons, and follows the phone's light or dark mode.
  Its server only runs while the setup screen is open, only answers requests for its own address,
  only accepts API calls as JSON from its own page with the six-digit code, and closes slow
  connections.
