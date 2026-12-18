# Izohli lug‘at for iPhone and iPad

The native SwiftUI app runs on iOS and iPadOS 15 or later. It searches the same offline dictionary as Android. UIKit handles long, selectable definitions and a paged word list. The app has no third-party runtime dependencies.

## Trying the Simulator build

On a Mac with Xcode, unzip `Izohli-Lugat-iOS-Simulator.zip` and start an iPhone or iPad in Simulator. Drag `IzohliLugat.app` onto that device, then open **Izohli lug‘at** on its Home Screen. The ZIP is for Simulator only. Installing on a physical device requires an Apple-signed build.

## Building from source

Open `ios/IzohliLugat.xcodeproj` in Xcode, select the shared `IzohliLugat` scheme and choose an iPhone or iPad simulator. Keep the repository layout intact. The app bundles `../app/src/main/assets/dictionary.sqlite` directly.

The Xcode project is included. When adding or removing files or changing build settings, update `project.yml` as needed and run `xcodegen generate` from this directory.

## Keyboard shortcuts

| Keys | Action |
| --- | --- |
| ⌘L | Focus the word list search box |
| ⌘F | Open or close Find in a definition |
| ⌘G or ⇧⌘G | Go to the next or previous match |
| ⌘D | Save the current word or remove its bookmark |
| ⌘, | Open settings |
| ⌘[ | Return from the definition |

## Checks

The test targets use iOS 17 or later. Select an installed simulator and use **Product → Test**. For a command-line run, set `SIMULATOR_ID` to an installed simulator ID from `xcrun simctl list devices available`. Then run the following command from this directory.

```sh
xcodebuild -project IzohliLugat.xcodeproj -scheme IzohliLugat \
  -destination "platform=iOS Simulator,id=$SIMULATOR_ID" \
  -parallel-testing-enabled NO test
```

The tests validate lookup keys and text ranges against the bundled dictionary. They cover spelling and root-word suggestions, Cyrillic input, homonyms, saved words, history, reader navigation, rotation, privacy and shared state across iPad windows. Each UI test starts with separate storage and preferences.

An unsigned device build verifies the Release configuration.

```sh
xcodebuild -project IzohliLugat.xcodeproj -scheme IzohliLugat \
  -destination generic/platform=iOS -configuration Release \
  CODE_SIGNING_ALLOWED=NO build
```

Installing on hardware or distributing the app requires Apple signing. Choose the appropriate team and registered bundle identifier in Xcode before creating a signed archive.

## Data and privacy

The bundled dictionary is read-only. Favorites and the 200 most recent distinct entries live in a separate SQLite database in Application Support. The appearance and text size use local preferences. Copy and Share run only when the reader chooses them. The privacy notice is available offline under **Sozlamalar → Maxfiylik siyosati**.
