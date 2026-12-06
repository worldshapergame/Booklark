# Bookworm

A personal Android book reader: a visual library with folders and subfolders, a reader in the spirit of Moon+ Reader, and (as the phases land) smart text-to-speech, scan to PDF with OCR, live and visual translation, faithful upscaling, and in-app book sources.

**Get the app:** every push to `main` builds `bookworm.apk` and attaches it to the **Latest build** pre-release on the Releases page. Each build is signed with the same key, so it installs over the previous one.

## What works now (phase 1)

**Library**
- Bookshelf, grid and list views, with a "Continue reading" row.
- Folders inside folders, drawn as folders holding their books. Breadcrumbs for going up; long-press to select; move, rename, delete, favourites, finished/unread.
- Sorting by title, author, recent, added, progress or size. Search.
- **Covers:** each book (or a whole selection) can show its first page (the default), any page you pick from a thumbnail grid, or a generated title cover:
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

**Importing:** the + button, "Open with" and "Share to Bookworm".

## Coming next
1. Reader parity with Moon+: page curl, themes and fonts, annotations, search, dictionary, PDF reflow and statistics.
2. Smart TTS:
   - Edge neural voices, with on-device Supertonic, Piper and system voices as fallbacks, so it never runs out.
   - It skips page numbers and reads running headers once.
   - It switches voice by language mid-text and reads footnotes right after the word that cites them.
3. Scan to PDF with OCR.
4. Translation (live, on the page, read aloud).
5. Faithful upscaling, per page or the whole book.
6. Book sources: Internet Archive (with sign-in and borrowing), Gutenberg, Standard Ebooks, Open Library and OPDS, plus download capture from the in-app browser.

## Building

You need JDK 17, the Android SDK with `platforms;android-37.1` and `build-tools;36.1.0`, and Gradle 9.9.3. No wrapper jar is kept in the repository; CI installs Gradle with `gradle/actions/setup-gradle`.

```sh
gradle :core:test                                    # text, library and conversion logic (plain JVM)
gradle :app:testDebugUnitTest -Proborazzi.test.record=true   # Robolectric UI tests; screenshots in app/build/shots
gradle :app:connectedDebugAndroidTest                # every format imports, opens and renders (device or emulator)
gradle :app:assembleRelease                          # the APK
```

**Modules:**
- `:core`: pure Kotlin. Library tree rules, reading positions and the ribbon, document converters, procedural textures.
- `:app`: the Android app (Compose, Room, DataStore, Coil, MuPDF).

### Signing in CI
Without secrets, CI signs with a cached debug key. To use your own key, add these repository secrets:
- `BOOKWORM_KEYSTORE_B64`: the keystore, base64-encoded;
- `BOOKWORM_KEYSTORE_PASSWORD`;
- `BOOKWORM_KEY_ALIAS`;
- `BOOKWORM_KEY_PASSWORD`.

## Licence
A personal project. It links MuPDF (AGPL-3.0), so the app as a whole is AGPL-3.0.
