# Release checks

This page records the checks for Android 4.0 (version code 6) and the first native iOS build. Run commands from the project root unless the instructions specify another directory.

## Android

The final build passed 27 JVM tests and 104 instrumentation test runs across seven emulators. The instrumentation suite used the debug build. For each emulator, a separate launch check installed an optimized universal APK produced from the release bundle, opened the original launcher component and verified the 32,423-entry list. Test APKs used a local test signature.

| Emulator OS | API | Device checks | Release launch |
| --- | --- | --- | --- |
| Android 5.0 | 21 | 14 passed | Passed |
| Android 6.0 | 23 | 15 passed | Passed |
| Android 9 | 28 | 15 passed | Passed |
| Android 10, tablet | 29 | 15 passed | Passed |
| Android 14 | 34 | 15 passed | Passed |
| Android 16 | 36 | 15 passed | Passed |
| Android 17, 16 KB pages | 37 | 15 passed | Passed |

Android 5.0 predates the selected-text action. The corresponding test runs on API 23 and later. Both lint variants completed with zero errors. Six dependency notices concern newer AndroidX or Material releases. The remaining notices concern the retained round icon resource and the lack of a monochrome layer in the original adaptive icon.

Use a dedicated emulator for instrumentation. The test runner redirects database access and the repository fixtures use isolated temporary directories.

```sh
./gradlew testDebugUnitTest lintDebug lintRelease assembleDebug assembleDebugAndroidTest
./gradlew connectedDebugAndroidTest
```

### Upgrade and recovery

- Install an older debug build with the same test key, save a word, reopen it, then upgrade without clearing app data. The Android 5.0 check preserved the old bookmark for **abad**.
- The repository tests seed the Cyrillic and Latin database layouts, including overlapping lists and new homonyms. A legacy bookmark for **agentlik** must open the branch-office definition. A name shared with a restored entry must retain the meaning that the earlier reader displayed.
- Check deduplication and ordering across launches. Removing history must leave bookmarks intact. A corrupt dictionary cache must be replaceable without rebuilding the personal library.
- The backup rules allow the two older databases to be restored for migration. The replaceable book lives outside the backup directory. The rules were reviewed against the Android SDK. A live cloud transfer between physical devices remains untested.

### Reader and search

- Try **kitob**, **китоб**, **o‘zbek**, **ўзбек** and **kitoblarimdan** offline. Empty input should restore the alphabet. When no literal match exists, suggestions require a selection before they enter history.
- Choose between the meanings of **yozmoq**. Repeatedly tap the bookmark, leave the reader and reopen it. Only the selected entry should change.
- In **bahor**, jump to a numbered meaning, search inside the text, move between matches and rotate. Check the keyboard, both themes, compact lists and larger system text. Inspect a phone in landscape and the two-pane layout on a tablet.
- In **Ilova haqida**, open **Maxfiylik siyosati** with no browser available. The policy stays readable offline.

## iPhone and iPad

The final database passed 12 unit tests and 10 UI tests on an iPhone 18 Pro simulator running iOS 27.2. The iPad Air 11-inch simulator passed 12 unit tests and four selected UI tests on iPadOS 27.2. The exported Simulator app was separately installed and launched on both. Earlier builds were exercised on an iPhone SE simulator running iOS 26.3 and at a 320 × 568 point layout size.

The app targets iOS 15. An ARM64 device archive and a development-signed IPA were built and the local signature verified. These checks do not establish physical-device coverage or runtime behavior on every supported OS. See [Xcode build and test instructions](../ios/README.md).

## Dictionary and release artifacts

The [dictionary checks](lexicon.md#verify-or-regenerate) compare the bundle to a fresh rebuild from both historical files. The 23 Python tests include a full comparison of Java and Python search keys. The iOS tests check the same bundled entries and aliases. Structural checks cannot resolve every transcription or interpretation against the printed volumes.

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

Use the existing upload key for [Play App Signing](https://developer.android.com/studio/publish/app-signing). Keep keystores, passwords, provisioning profiles and private device packages out of source control. Verify the app ID, version, rollout scope and linked listing in Play Console before submitting for review.
