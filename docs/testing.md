# Release checks

## Reader accessibility follow-up

Android 4.0.1 (7) and iOS 1.0 (2) distinguish the definition search toggle, input and close button for screen readers. The toggle changes from **Izohdan qidirish** to **Qidiruvdan chiqish** while search is open. The field prompts for **So‘z yoki ibora**. The × control announces **Qidiruvni yopish**.

Android keeps the previous rows at full contrast while it loads new search results. The decorative header pattern is now a background. The light and dark headers matched version 4.0 pixel for pixel in the tested 1080-pixel-wide layouts.

- Android passed 32 JVM tests and 114 instrumentation checks. Android 5.0.2 passed 22 device checks. Android 9, 10 (tablet), 14 and 17 (16 KB) each passed 23. On each emulator, a separate test of an optimized APK verified the three accessible labels and the return to the closed state.
- On an Android 17 phone emulator with dark mode and the keyboard open, we sampled text and icons on three fully visible rows. The headword contrast was 17.08:1, preview text was 10.35:1 and unsaved bookmarks were 8.36:1. The measurements exclude rows cut off by the keyboard.
- The iPhone SE (2nd generation) on iOS 26.3.1 and iPad mini (A17 Pro) on iPadOS 27.2 each passed 15 unit and 10 UI checks. The tests exercise both ways of closing search, reopening with an empty query and finding text after rotation.

These runs used emulators and simulators. They verify accessibility labels and behavior, with no manual TalkBack or VoiceOver session. Both apps still contain the dictionary described below.

## Original 4.0 release

Android 4.0 (6) and iOS 1.0 (1) came from [source revision 991e030](https://github.com/jasurshukurov/izohli_lugat/commit/991e030119e771e563ebd65240142e67925b6856). The remaining results describe these builds. Run the commands from the project root.

## Android

Version 4.0 of the Android app passed 32 JVM tests and 372 instrumentation checks across 17 emulators. The instrumentation suite used the debug build. On each emulator, a separate launch check installed an optimized universal APK generated from the release bundle, opened the original launcher component and verified the displayed count of **32,577 entries** and the word **abad**. The APKs in this table used a local test signature.

| Emulator OS | API | Device checks | Release launch |
| --- | --- | --- | --- |
| Android 5.0.2 | 21 | 21 passed | Passed |
| Android 5.1.1 | 22 | 21 passed | Passed |
| Android 6.0 | 23 | 22 passed | Passed |
| Android 7.0 | 24 | 22 passed | Passed |
| Android 7.1.1 | 25 | 22 passed | Passed |
| Android 8.0.0 | 26 | 22 passed | Passed |
| Android 8.1.0 | 27 | 22 passed | Passed |
| Android 9 | 28 | 22 passed | Passed |
| Android 10, tablet | 29 | 22 passed | Passed |
| Android 11 | 30 | 22 passed | Passed |
| Android 12 | 31 | 22 passed | Passed |
| Android 12L, tablet | 32 | 22 passed | Passed |
| Android 13 | 33 | 22 passed | Passed |
| Android 14 | 34 | 22 passed | Passed |
| Android 15 | 35 | 22 passed | Passed |
| Android 16 | 36 | 22 passed | Passed |
| Android 17, 16 KB pages | 37 | 22 passed | Passed |

The selected-text action requires API 23. Android 5.0 and 5.1 ran the other 21 checks. On Android 12L and 14 we also opened the About and Privacy dialogs in the optimized app and confirmed that the policy was available offline.

On Android 7.1.1, a test simulated another window clearing bookmarks through the shared repository. The initial run timed out waiting for both window focus and a visible empty list after a Back action. We could not tell whether the tap registered. In 12 offline repetitions with diagnostic logging, the Back tap registered every time and the empty list appeared with window focus. The original 22 tests then passed without changes to the app, assertions or timeouts.

Both lint variants completed with zero errors and eight warnings each. Six notices concern newer AndroidX or Material releases. The remaining notices concern the retained round icon resource and the lack of a monochrome layer in the original adaptive icon. All 18 launcher source files match the earlier release in Git. The 10 launcher images included in the bundle match the original bytes.

Bundletool generated installable APK sets for 17 device profiles across ARMv7, ARM64, x86 and x86_64. The checks compared the embedded dictionary for each profile. The Android 9 emulator also ran an install consisting of the base APK, the Russian language split and the xxhdpi density split. These profile checks verify package selection. Runtime coverage depends on the device and its operating system.

The Android 9 split install ran offline through 1,800 Monkey input events with seed 42417. Android reported three dropped pointer events. The app had no crashes or application-not-responding events.

On a 320 × 533 dp emulator with 160% text size, the preview app accepted **kitob** from the selected-text action and showed all six reader controls with accessibility labels. Its bookmark survived rotation, a resize to a 1280 × 800 dp two-pane layout, a return to the small screen and a cold start.

Use a dedicated emulator for instrumentation. The test runner redirects database access and the repository fixtures use isolated temporary directories.

```sh
./gradlew testDebugUnitTest lintDebug lintRelease assembleDebug assembleDebugAndroidTest
./gradlew connectedDebugAndroidTest
```

### Upgrade and recovery

We also tested an in-place upgrade with the **Google Play distribution APK for 3.2** and the **Play-signed universal APK for 4.0**. Both APKs passed signature and source stamp verification. The SQLite file in the 4.0 APK matched the uploaded app bundle byte for byte.

| Android emulator | Word saved in 3.2 | Bookmark and history after two 4.0 launches | After eight bookmark taps and a third launch |
| --- | --- | --- | --- |
| 5.0.2 | abadiylik | Both retained | One bookmark |
| 9 | abad | Both retained | One bookmark |
| 14 | abadiy | Both retained | One bookmark |
| 17, 16 KB pages | abadiyat | Both retained | One bookmark |

On each clean emulator we opened and saved the word through the 3.2 interface. We checked both lists before installing 4.0 with `adb install -r`. The first install time remained unchanged. We opened the migrated definition from history, checked the remove and save actions and found no app crash in the Android crash buffer. These four runs are separate from the instrumentation totals above. They exercise the signed packages directly, outside the Play Store update service.

Additional migration checks covered earlier versions and backups.

- We seeded the **abad** bookmark and history entry in a 3.1 test installation on Android 5.0. After an in-place upgrade to the optimized 4.0 build and two launches, both still referred to the original entry.
- Repository tests seed both Cyrillic and Latin database layouts, including overlapping lists and homonyms. An additional check ran the migration query against every spelling in both original databases with and without original IDs. All 73,828 dictionary lookups resolved. Two requests for the title-page credit **alisher** were intentionally excluded.
- Two fresh Android 9 emulators received synthetic favorites and history for every row from both historical files before installing the optimized 4.0 build. With both old books intact, the upgrade retained 31,397 distinct bookmarked entries. With only the saved spellings available, some homonyms were indistinguishable and resolved to 31,365 distinct entries. After two launches, each result matched the expected IDs and order, including the 200 most recent distinct visits.
- Repository tests also check deduplication, ordering, clearing history independently of bookmarks and replacing a truncated dictionary cache without losing a saved bookmark.
- On Android 14, Backup Manager backed up a launched 3.2 test installation and restored the legacy database byte for byte on 4.0 using the emulator’s local transport. After two optimized launches, **agentlik** still mapped to the branch-office meaning in both saved words and history. The new dictionary cache is excluded from backups. We did not test a cloud transfer between physical devices.

### Reader and search

- Try **kitob**, **китоб**, **o‘zbek**, **ўзбек** and **kitoblarimdan** offline. Empty input should restore the alphabet. When no literal match exists, suggestions require a selection before they enter history.
- Choose between the meanings of **yozmoq**. Repeatedly tap the bookmark, leave the reader and reopen it. Only the selected entry should change.
- In **bahor**, jump to a numbered meaning, search inside the text, move between matches and rotate. Check the keyboard, both themes, compact lists and larger system text. Inspect a phone in landscape and the two-pane layout on a tablet.
- In **Ilova haqida**, open **Maxfiylik siyosati** with no browser available. The policy stays readable offline.

## iPhone and iPad

All 125 checks passed in the final XCTest runs on five arm64 simulators. The tests ran against Debug builds. We installed the app from the Release Simulator ZIP separately on each device, checked the executable and dictionary against the archive, and inspected light and dark appearances with large accessibility text.

| Simulator | OS | Unit tests | UI tests |
| --- | --- | --- | --- |
| iPhone 13 mini | iOS 17.5 | 15 passed | 10 passed |
| iPad (6th generation) | iPadOS 17.5 | 15 passed | 10 passed |
| iPhone SE (2nd generation) | iOS 26.3.1 | 15 passed | 10 passed |
| iPhone 18 Pro | iOS 27.2 | 15 passed | 10 passed |
| iPad mini (A17 Pro) | iPadOS 27.2 | 15 passed | 10 passed |

We made two changes to the UI tests after the first iOS 17.5 runs. The app source and packaged builds stayed unchanged.

- On the iPhone 13 mini, XCTest stopped in its automation framework while resolving a confirmation button. The same test and then the entire suite passed in isolation. The test now searches for buttons within the active screen or alert.
- On the sixth-generation iPad, a tap at 90% of the settings row missed the switch by two points. The test now taps the switch directly. The compact list persisted after a restart and its bookmark button stayed accessible.

The UI tests covered rotation, numbered meanings, saved words, recent visits, Cyrillic input, spelling suggestions, offline privacy information and searching within a definition.

A separate Swift check used the dictionary from the exported app. It checked the ID and text of every entry, all 12,845 aliases and 4,798 apostrophe-free variants. All 50,220 Return-key cases matched the expected behavior, including 2,423 ambiguous terms that require an explicit choice.

The deployment target is iOS 15. All 14 app source files passed type checking against that target. We built an ARM64 device archive and verified the local development signature. The [Simulator and device instructions](../ios/README.md) explain how to run the app.

We did not run the app on physical hardware or on iOS 15, 16 or 18. Xcode rejected the downloaded iOS 18.2 simulator image because it could not verify the signature. The image was removed.

## Dictionary and release artifacts

The [dictionary checks](lexicon.md#verify-or-regenerate) compare the bundle to a fresh rebuild from both historical files. The 31 Python tests include a full comparison of Java and Python search keys. A separate host check exercised 36,269 distinct normalized queries against all 37,205 search rows. It checked 25,837 previews, 2,371 articles with meaning navigation and 732 groups of words spelled alike. Structural checks cannot resolve every transcription or interpretation against the printed volumes.

The Android bundle, iOS development IPA and Simulator ZIP contained identical dictionary bytes. The database SHA-256 is `38ee3c7faadac6f21678f83c849ed94f3db372a51ebe3a4b423c05ccfddd4232`.

Use a JDK, Python 3.10 or newer and a local [bundletool JAR](https://github.com/google/bundletool/releases). Build the bundle and inspect its manifest, packaged SQLite file, launcher images and R8 mapping.

```sh
./gradlew bundleRelease
python3 tools/verify_bundle.py app/build/outputs/bundle/release/app-release.aab \
  --bundletool "$BUNDLETOOL_JAR"
```

For a signed release, keep the exact unsigned build for comparison. Provide a **public** upload certificate to verify the JAR signature and compare every payload entry. Supplying `--ios` also compares the dictionary embedded in a local IPA or Simulator ZIP. It can be repeated or left out.

```sh
python3 tools/verify_bundle.py "$SIGNED_AAB" \
  --bundletool "$BUNDLETOOL_JAR" --unsigned "$UNSIGNED_AAB" \
  --certificate "$UPLOAD_CERTIFICATE" --ios "$SIMULATOR_ZIP"
```

A rehearsal with a disposable key verified that the signing checks rejected a modified input, a mismatched certificate and an attempt to overwrite an existing output. The test signature was discarded.

Use the existing upload key for [Play App Signing](https://developer.android.com/studio/publish/app-signing). Keep keystores, passwords, provisioning profiles and private device packages out of source control. Verify the app ID, version, rollout scope and linked listing in Play Console before submitting for review.
