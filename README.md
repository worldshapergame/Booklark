# Booklark

An Android book reader: a visual library with folders and subfolders, a reader in the spirit of Moon+ Reader, and (as the phases land) smart text-to-speech, scan to PDF with OCR, live and visual translation, faithful upscaling, and in-app book sources.

Published by **Brainiac**. App id `com.brainiac.booklark`.

**Get the app:** every push to `main` builds `booklark.apk` and attaches it to the **Latest build** pre-release on the Releases page. Each build is signed with the same key, so it installs over the previous one.

**Renamed from Bookworm.** The app used to be called Bookworm, with the id `com.worldshaper.bookworm`. A new id means Booklark installs as a separate app beside it instead of updating it. To move your library: in Bookworm, ⋮ menu > **Back up everything** > **Everything, with the books**; in Booklark, ⋮ menu > **Bring back a backup** and pick that file. Your folders, books, places, notes, bookmarks, reading time and settings come across. Then you can uninstall Bookworm. Booklark also opens Bookworm's `.bwmod` mod files.

## What works now (phase 1)

**Library**
- Bookshelf, grid and list views, with a "Continue reading" row.
- Folders inside folders, drawn as folders holding their books. Breadcrumbs for going up; long-press to select; move, rename, delete, favourites, finished/unread.
- Sorting by title, author, recent, added, progress or size. Search.
- **Covers:** each book (or a whole selection) can show its own cover (the default), any page you pick from a thumbnail grid, or a generated title cover:
  - The book's own cover is the image an EPUB names, or else the first picture among its first six pages. Blank leaves are skipped. A book that opens with text alone (a title page, a notice, chapter one) has no cover of its own and gets a generated one. Books imported by older versions are looked at again once.
  - cloth, leather or linen with a gilt title;
  - or the green marbled paper as a quarter-bound book with a paper label.
  - The library default is set in the ⋮ menu, and the reader can also make the current page the cover.

**Reading**
- PDF, EPUB, MOBI, FB2, XPS/OXPS, CBZ/CBR/CB7/CBT, TXT, Markdown, HTML, SVG and images, all through MuPDF.
- DOCX, ODT and RTF are converted to EPUB on import, keeping headings, lists, tables, images and footnotes.
- **Named bookmarks:** call a bookmark anything. They show as brass ticks on the page slider and in the Contents sheet.
- **The progress ribbon:**
  - A book opens where you last were, unless it has a progress ribbon; then it opens at the ribbon.
  - Drag the ribbon along the page slider to move it, for example to re-read a part. A page preview follows your finger.
  - When you turn pages forward from the ribbon's page, it moves on with you (you can turn this off).
  - Jumping elsewhere leaves it in place. If you read a few pages ahead of it, the app offers to move it there.
  - Library progress comes from the ribbon.

**Importing:** the + button, "Open with" and "Share to Booklark".

**Mods:** the library's ⋮ menu > Mods. A mod is a `.blmod` file (Lua in a zip) that adds to the app; for now, voices for reading aloud. Before a mod is added you see what it is and every internet host it may reach, and it can reach no others. See [docs/mods.md](docs/mods.md) for making one.

## Coming next
1. Reader parity with Moon+: page curl, themes and fonts, annotations, search, dictionary, PDF reflow and statistics.
2. Smart TTS:
   - Neural voices on the phone (Supertonic, Piper) besides the phone's own, so it never runs out.
   - It skips page numbers and reads running headers once.
   - It switches voice by language mid-text and reads footnotes right after the word that cites them.
3. Scan to PDF with OCR.
4. Translation (live, on the page, read aloud).
5. Faithful upscaling, per page or the whole book.
6. Book sources: Internet Archive (with sign-in and borrowing), Gutenberg, Standard Ebooks, Open Library and OPDS, plus download capture from the in-app browser.

## Building

You need JDK 17, the Android SDK with `platforms;android-37.1`, `build-tools;36.1.0`, `ndk;29.0.14206865` and `cmake;4.1.2`, Python 3, and Gradle 9.9.3. No wrapper jar is kept in the repository; CI installs Gradle with `gradle/actions/setup-gradle`.

The native libraries come in as git submodules, so clone with them:

```sh
git clone --recursive https://github.com/worldshapergame/bookworm      # or, in a clone: git submodule update --init
```

```sh
gradle :core:test                                    # text, library and conversion logic (plain JVM)
gradle :mods:test                                    # the mod sandbox and API (plain JVM)
gradle :app:testDebugUnitTest -Proborazzi.test.record=true   # Robolectric UI tests; screenshots in app/build/shots
gradle :app:connectedDebugAndroidTest                # every format imports, opens and renders (device or emulator)
gradle :app:assembleRelease                          # the APK
gradle :app:licenseeAndroidRelease                   # every library's licence allows selling the app alongside AGPL code
python3 scripts/check-native-licenses.py             # the same for the native submodules
```

**Modules:**
- `:core`: pure Kotlin. Library tree rules, reading positions and the ribbon, document converters, procedural textures.
- `:native`: the app's C and C++ code (JNI): CLD2 for telling languages apart, libarchive for RAR comics. Their sources are git submodules in `native/third_party`, pinned to a commit.
- `:mods`: pure Kotlin. Mod packages, the Lua sandbox (LuaJ) and the mod API.
- `:app`: the Android app (Compose, Room, DataStore, Coil, MuPDF).

### Signing in CI
Without secrets, CI signs with a cached debug key. To use your own key, add these repository secrets:
- `BOOKWORM_KEYSTORE_B64`: the keystore, base64-encoded;
- `BOOKWORM_KEYSTORE_PASSWORD`;
- `BOOKWORM_KEY_ALIAS`;
- `BOOKWORM_KEY_PASSWORD`.

## Licence
Booklark is free software: you can redistribute it and/or modify it under the terms of the GNU Affero General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version. See [LICENSE](LICENSE).

It is built with MuPDF (AGPL-3.0) and other free libraries; [THIRD_PARTY.md](THIRD_PARTY.md) lists them. The app's About screen (library ⋮ menu) shows every library with its licence and links to the source code of the exact version installed.

The build only accepts libraries whose licences allow this: `licensee` checks the Java and Kotlin ones, and `scripts/check-native-licenses.py` the native ones.
