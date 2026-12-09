# Booklark on Google Play: what goes into Play Console

Everything Play Console asks for, ready to paste. The listing text is within Play's limits (name 28 of 30
characters, short description 79 of 80, full description about 3,000 of 4,000).

## Store listing

**App name** (30 at most)

```
Booklark: read, listen, scan
```

**Short description** (80 at most)

```
Read, listen, scan and translate books, all on your phone. No ads, no tracking.
```

**Full description** (4000 at most)

```
Booklark is a book reader that does more on your phone: it reads your books aloud in natural voices, scans paper books into searchable PDFs, translates whole books, sharpens blurry scans, and finds free books for you. All of it works on the phone itself, without an account, ads or tracking.

READ
• EPUB, PDF, MOBI, FB2, XPS, comics (CBZ, CBR, CB7), DjVu, AZW3, DOCX, ODT, RTF, Markdown, HTML, TXT and pictures.
• A library with folders inside folders, a wooden bookshelf, grid and list views, and covers from the book or made for it.
• Themes, fonts (your own too), page turns, two pages side by side, highlights, notes and named bookmarks.
• Look up a word on Wiktionary or a name on Wikipedia without leaving the page.
• Reflow a PDF into flowing text that fits your screen.

LISTEN
• Natural voices that run on the phone: Supertonic's ten voices speak 31 languages, and 96 Piper voices add 40 more, among them Catalan, Basque, Kazakh, Persian and Tamil. The phone's own voices work too.
• The sentence and word being read are highlighted and the pages turn along.
• Footnotes are read right after the word that cites them; page numbers and running heads are left out.
• Goes on with the screen off, with a sleep timer and controls on the lock screen and headset.
• Make an audiobook (M4B with chapters) or a video of the pages being read, and share it.

SCAN
• Point the camera at a page: Booklark finds its edges, takes it when you hold still, flattens curved pages and evens out the light.
• The text is recognised on the phone, in Latin, Greek, Cyrillic, Chinese, Japanese, Korean, Arabic and more, and the book is saved as a PDF you can search, select and read aloud.
• Scanned PDFs that have no text are recognised as you read them aloud.

TRANSLATE
• Translate a whole book into your language on the phone with Firefox's translation models, in about 50 languages.
• Read it translated, side by side with the original, or, for PDFs and comics, with the translation drawn over the page.
• Listen to the translation, or save it as an EPUB or PDF.
• Optional: translate with Gemini using your own API key, with a glossary for names and terms.

SHARPEN
• Low-resolution scans and comics get sharper pictures with Real-ESRGAN, on the phone, while you read or as a saved copy. Text and drawings keep their shapes.

FIND BOOKS
• Search Project Gutenberg, the Internet Archive, Open Library, Standard Ebooks and any OPDS catalogue, and download straight into a folder.
• A built-in browser saves the books you download from any site into your library.
• Books borrowed from the Internet Archive are kept at hand with their return date, and read on archive.org.

YOURS
• No account, no ads, no analytics, no tracking. Your books, notes and voices stay on your phone.
• Voices and models are downloaded only when you choose them, over Wi-Fi unless you say otherwise.
• Back up your library and notes to a file, with or without the books.
• Mods can add voices.
• Booklark is open source under the GNU AGPL: its code is on GitHub.
```

**App category:** Books & Reference. **Tags:** e-book reader, text to speech, PDF reader, document scanner,
translator.

**Contact details:** your support e-mail address; website `https://worldshapergame.github.io/Booklark/`.

**Privacy policy:** `https://worldshapergame.github.io/Booklark/privacy` (the page is `docs/privacy.md`; GitHub
Pages publishes it once it is switched on: Settings → Pages → Deploy from a branch → `main`, `/docs`).

**Graphics:** the 512×512 icon, the 1024×500 feature graphic and three phone screenshots (the library, Find books,
Voices and models; 1080×1920) are made by a screenshot test that runs only when asked:

```
BOOKLARK_STORE_GRAPHICS=1 gradle :app:recordRoborazziDebug --tests '*StoreGraphics*' --tests '*StoreLibraryShots*'
```

They land in `app/build/store/`. Pages of a book are drawn by MuPDF, which runs only on a phone, so the screenshots of
reading, reading aloud, scanning and translating are best taken on the phone itself with real books (Power + Volume
down): a page being read aloud with its sentence marked, a book translated side by side, the camera finding a page,
and a comic's sharper pictures. Play takes 2 to 8 phone screenshots, each side 320 to 3,840 pixels, the long side at
most twice the short one.

## App content

**Privacy policy:** the address above.

**Ads:** no, the app has no ads.

**App access:** all functionality is available without special access. (Gemini translation needs the user's own
key and is optional; nothing else needs a sign-in.)

**Target audience and content:** 13–15, 16–17 and 18 and over. Booklark is not designed for children: its browser
and catalogues reach the open web and any book, which Play's Families policy doesn't allow for children.

**Content rating (IARC questionnaire):** category "All other app types". Booklark has no violence, sexual content,
bad language, drugs or gambling of its own, no chat or user-to-user sharing, no location sharing and no purchases.
It does let people browse the web and download any book: answer **yes** to the question about unrestricted
internet access (a web browser). Expect a low age rating with an "Unrestricted Internet" note.

**News app:** no. **Government app:** no. **Financial features:** none. **Health:** none.

**Data safety.** Booklark sends nothing to its developer; it goes online only to the services the privacy policy
lists, each time because you asked. Play counts as "collected" anything an app sends off the phone, whoever
receives it, apart from browsing the open web in a WebView. So:

- *Does your app collect or share any of the required user data types?* **Yes.**
- *Is all of the user data collected by your app encrypted in transit?* **Yes** (https only; Android refuses plain
  http for Booklark).
- *Which of the following methods of account creation does your app support?* **My app does not allow users to
  create an account.**
- *Data deletion:* nothing is kept off the phone by the developer; deleting books, models or the Gemini key in the
  app, or uninstalling it, removes them.
- Data types, each **collected, not shared** (sent at the user's own request to the service they chose, which Play
  doesn't count as sharing), **optional**, purpose **App functionality**, not processed ephemerally by those
  services (they may keep logs):
  - **App activity → In-app search history:** words searched in book catalogues, and words looked up on
    Wiktionary and Wikipedia.
  - **App activity → Other user-generated content:** the book text sent to Gemini, only when the user adds their own
    key and chooses Gemini to translate.
- Not collected: location, personal info, financial info, health, messages, photos and videos (scans never leave
  the phone), audio, files and docs (books never leave the phone), calendar, contacts, web browsing (the open web in
  the browser is exempt), device or other IDs, crash logs and diagnostics.

## Foreground services

Play Console → App content → Foreground service permissions asks, for each kind of foreground service the bundle
declares, what the app uses it for, and a short video of it in use (a screen recording on the phone, unlisted on
YouTube):

- **Media playback** (`mediaPlayback`): reading a book aloud, which the user starts and which goes on with the screen
  off or in another app, with a media notification to pause or stop it. *Video:* open a book, tap Listen, turn the
  screen off and on, show the notification's controls.
- **Data sync** (`dataSync`): downloading the voices, text recognition and translation models the user chooses, and
  books from catalogues; translating a whole book on the phone (local file processing); moving the library's book
  files between Booklark and the phone's Documents or Download folder, when the user chooses; on Android 14 and older,
  also the work listed under media processing. Each shows its progress in a notification with a Stop button. *Video:*
  Voices and models → download a voice, show the notification; Find books → download a book.
- **Media processing** (`mediaProcessing`, Android 15 and newer): making an audiobook (encoding audio, and video for
  the MP4), making a scanned book's PDF from its photos, and making an enhanced copy of a book's pictures. *Video:*
  Audiobooks → make one, show the notification.

Each of these runs for as long as the task takes and ends with it; Android 15 limits data sync and media processing
to six hours a day each, so a very long audiobook may need making in parts.
