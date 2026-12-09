# Booklark

An Android book reader: a visual library with folders and subfolders, a reader in the spirit of Moon+ Reader, and (as the phases land) smart text-to-speech, scan to PDF with OCR, live and visual translation, faithful upscaling, and in-app book sources.

Published by **Brainiac**. App id `com.brainiac.booklark`.

**Get the app:** Booklark isn't published anywhere yet. Every push to `main` builds and tests it, but no APK is put up for download; you can build one yourself (see Building).

**Renamed from Bookworm.** The app used to be called Bookworm, with the id `com.worldshaper.bookworm`. A new id means Booklark installs as a separate app beside it instead of updating it. To move your library: in Bookworm, ⋮ menu > **Back up everything** > **Everything, with the books**; in Booklark, ⋮ menu > **Bring back a backup** and pick that file. Your folders, books, places, notes, bookmarks, reading time and settings come across. Then you can uninstall Bookworm. Booklark also opens Bookworm's `.bwmod` mod files.

## What works now

**Library**
- Bookshelf, grid and list views, with a "Continue reading" row.
- Folders inside folders, drawn as folders holding their books. Breadcrumbs for going up; long-press to select; move, rename, delete, favourites, finished/unread.
- Sorting by title, author, recent, added, progress or size. Search.
- **Where books are kept** (⋮ menu): inside Booklark, where only it sees them (the default), or in the phone's **Documents › Booklark** or **Download › Booklark**, where the Files app and a computer over USB see them and they stay if Booklark is uninstalled. There each library folder is a real folder and each book is named "Title - Author.epub"; Booklark keeps them in step as you add, move, rename and delete books and folders. The dialog shows the folder's path, opens it in the Files app, and moves the books there or back in the background, with a notification. Android 11 and later need no permission for it; 10 and older ask for the storage permission once.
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

- Page turns, themes and fonts (your own too), highlights and notes, search, Wiktionary and Wikipedia lookup, PDF reflow into flowing text, and reading statistics.
- **Brightness** is the phone's own unless you choose another in the reader's settings. Sliding up or down along the page's left edge changes it until you close the book.

**Reading aloud**
- From any page, with the sentence and word being said highlighted and the pages turning along. Turn or jump to another page yourself and the voice goes there.
- It goes on with the app in the background and the screen off, and there is a sleep timer.
- The notification, the lock screen and headsets have buttons for the page before, pause and carry on, the next page, and stop.
- Another app's notification sound only lowers the voice while it plays. A call holds it, and it carries on afterwards.
- Page numbers are never read and running heads only once. Footnotes are read right after the word that cites them, with a soft chime.
  - So are notes reached by a link from their number (a blue number going to the foot of the page, or to the notes at the end of the chapter or the book). They aren't read again where they stand, unless you start listening among them.
  - Tapping such a number in the reader shows its note there, with a button to go to it.
- The bar of controls for listening hides by itself while the voice reads, and its ⌄ button puts it away without stopping. A tap on the page brings it back. Stop is the round button in the reader's controls, or in the notification.
- Pages that are pictures of text (scans) can have their text selected, marked and searched once recognised: press and hold a word, and Booklark offers to recognise the page.
- **One voice reads every book.** Where it can't speak a book's language, the same voice in that language reads it (a Supertonic voice speaks all 31 of its languages), or else the best voice there is. Left on Automatic, each book gets the best voice for its language.
- **Languages:** a book that doesn't say which language it is in is read in the language of its first pages. Passages in another alphabet (Greek, Japanese) are always read by a voice that knows it. **Recognise other languages** (off unless you turn it on) also reads a passage in another language within the same alphabet, like a French quote in an English book, in that language.
- **Voices**, tried in this order: voices from mods (the online ones first, when allowed), Supertonic's voices on the phone once downloaded, Piper's voices downloaded, then the phone's own. The voice you choose is used first, whatever its kind.
- **Voices that speak on the phone:** ⋮ menu > **Voices and models** (or **Download voices** in the reader's Voice settings).
  - Supertonic 3, by Supertone: five women's and five men's voices, each speaking 31 languages, with no connection needed.
  - 401 MB, downloaded from Hugging Face at a fixed revision, every file checked against its SHA-256. Over Wi-Fi only unless you say otherwise. The download goes on with the app closed and picks up where it stopped.
  - Once downloaded it is timed on the phone. It is used with its full 8 steps if it keeps well ahead of the listener, with 4 quicker steps if only those do, and not at all if it is too slow there.
  - Its licence (OpenRAIL-M) and what it may not be used for are shown before it is downloaded, and in About.
  - It runs on ONNX Runtime, built for Booklark from its source with only what Booklark's models need and without its telemetry to Microsoft. Nothing you read leaves the phone.
  - Piper voices: 96 lighter voices in 40 languages (36 without counting regions), among them Afrikaans, Basque, Catalan, Gujarati, Kazakh, Kannada, Marathi, Nepali, Norwegian, Persian, Sinhala, Tamil and Telugu, which Supertonic doesn't speak. Each is downloaded on its own (20 to 137 MB) and timed on the phone the same way.
  - Only voices whose model card names a licence that allows a paid app (CC0, public domain, CC BY, CC BY-SA, Apache, MIT, GPL) are offered, and only when the voice they were finetuned from allows it too. The list is pinned to one revision of rhasspy/piper-voices and every file is checked against its SHA-256.
  - Their phonemes come from eSpeak NG, built into the app at the commit Piper 1.9 uses, so each voice hears what it was trained on. Each voice's licence and credit (its makers, its training data, the voice it was finetuned from) are a tap away, and all of them are in About.
- **Scanned books:** pages that are pictures of text (a PDF of scanned pages, with no text of its own) are read too. The first time, reading stops at such a page and asks which language the book is in, then downloads text recognition once and goes on by itself.
  - The text is recognised on the phone, a page or two ahead of the voice, with PaddleOCR's models (Apache-2.0): PP-OCRv6 for the Latin alphabet, Chinese and Japanese (37 MB), and a PP-OCRv5 recogniser for each other alphabet (7 to 13 MB: Russian, Ukrainian and Belarusian; other Cyrillic; Greek; Korean; Arabic; Devanagari; Thai; Tamil; Telugu). They are under **Voices and models** too.
  - What was recognised is kept with the book, so it is read straight away next time. Nothing you read leaves the phone.

**Audiobooks:** select a book and choose ⋮ > **Make an audiobook**. In the reader it is in the ⋮ menu too.
- Make the whole book, or the chapters from one to another, read by the voice you listen with, at your speed.
- **In any language:** **Language** offers the book **As written**, **Translated** into any language the translation models cover (read by that language's voice), or **Both, side by side**: each paragraph in the book's language, then in the other, each read by its own voice. It starts as you read the book: translated if you read it translated, side by side if you read it side by side. The book is translated on the phone first (all of it, or for PDFs, scans and comics each page as it is reached), with the models downloaded if they aren't there yet, and the file is named after its language, as in "Title (Spanish)" or "Title (English and Spanish)".
- **Audio** is an M4B audiobook: AAC at 44.1 kHz, the book's cover, its title and author, and its chapters. The chapters are written both as a Nero chapter list and as a QuickTime chapter track, so players such as Apple Books and VLC show them.
- **Video** is a 1920×1080 MP4 for YouTube, to be read as well as heard (by people who can't listen, or learning the language):
  - it begins with a card: the cover, title, author, and the voice;
  - then it shows each page as it is read, with the sentence being said marked on it and written large beside it;
  - the chapter and the page (with how far through the book it is) are always on screen;
  - a note read where a link cites it is shown as a note, with the page citing it kept in view.
- It is made in the background, one at a time, with its progress in a notification that can stop it.
- **Where they go:** the phone's **Downloads** folder, unless you choose another (**Change** in the Audiobooks list or when making one: any folder, a memory card, or a cloud drive's app). Below Android 10, Downloads needs the storage permission, asked once; without it they stay inside Booklark.
- ⋮ menu > **Audiobooks** lists the ones made, and where each is:
  - **Play**, **Share** or **Save a copy** anywhere else;
  - **Upload to YouTube** opens the YouTube app's upload screen with the video, from your own account.
  - Its title and description are ready to copy. The description is also on the clipboard as YouTube opens, since the YouTube app may not fill them in itself.
  - The description lists the chapters with their times, the way YouTube turns them into chapters (three or more, each at least 10 seconds).
- Every file and description says it is read by a machine voice and names it, as the voice's licence asks (OpenRAIL-M for Supertonic). A Piper voice's licence and makers are credited.
- Make and share audiobooks only of books you may share: out of copyright, your own, or with the rights holder's leave.

**Scanning:** the + button > **Scan pages with the camera**, or **Make a book from photos** (up to 200 at a time, from the phone's photo picker, with no permission asked).
- The camera looks for the page as you hold the phone over it and outlines it: white while it looks, amber once it has the page, filling green while you hold still. With **Take by itself** on, it takes the page once it is still, and again only when you turn the page. The button takes it whenever you like. The camera permission is asked for when the camera is first used, and if it is refused, the photo picker is offered instead.
- Each photo is made into its page on the phone: the page is found and cut out, set straight, its light evened out so the paper is white, and a two-page spread split in two.
  - Curved pages (an open book) are flattened by PaddleOCR's UVDoc model, downloaded once (32 MB) under **Voices and models**.
- Before the book is made, the pages can be put in order, taken out, turned, cut out again by dragging their corners (with a magnifier), kept as taken rather than cleaned, or split or not.
- **Make the book:** its title (read from the first page's heading when left empty), the folder it goes in and the language of its text. It is made in the background, with its progress in a notification and above the library, and the scanned PDF has its text in it, so it can be searched, selected and read aloud.
- **Adding pages later:** select the book and choose **Add scanned pages**. Only the new pages are read; the photos and what was recognised stay with the book (out of backups) until the book is deleted.
- If the app is closed while scanning, the pages taken are offered back next time.

**Translating:** in the reader, ⋮ > **Translate…**. Books are translated on the phone with Mozilla's Firefox Translations models (MPL-2.0): nothing you read is sent anywhere, unless you choose Gemini (below).
- Choose the language (the phone's, or the last one used), then **Translated**, **Side by side** (each paragraph with its translation under it, in a softer ink) or **Original**. The choice is kept for the book.
- The models it needs are downloaded first (about 15–40 MB a direction, over Wi-Fi only unless you allow mobile data). Each language has a model into English and one out of it; between two other languages the book goes through English.
- The book is translated in the background from the page you are on, then from its start, with its progress over the page and in a notification. Pages that aren't translated yet show the original, and newer pages come in at the next page turn, keeping your place.
- EPUBs are translated as they are, with their styles, pictures, links and notes. FB2 and HTML books too; MOBI, TXT and other books through their text reflowed.
- **PDFs, scans and comics keep their pages:** with **Translated**, each paragraph is covered in the page's own paper colour and its translation set in the same place, in the paragraph's ink, alignment and style, made smaller when it is longer. Pages are translated as you come to them (the page you are on first, then the next two), and the translation follows zoom and close-ups. Lettering in capitals stays in capitals, and page numbers stay as they are. A page that is a picture of text is read first (the chip over the page asks for its language); **Side by side**, or **Reflow text** on, shows the book as translated flowing text instead. Comics can be translated too.
- **Long press** a translated paragraph on such a page to see its original next to the translation, and copy either.
- Paragraphs already in the language chosen are left as they are, and a paragraph in another language than the book's is translated from its own language when there is a model for it. A paragraph is never translated twice.
- **The original** of a passage: select it in a translated book and tap the compare button.
- **Translate** on a passage selected in any book translates it here when the models are on the phone (they can be downloaded from there), else it goes to a translation app.
- **Reading aloud** reads the book as it is shown: translated, in the voice of the language it was translated into, and side by side, each paragraph in its own language's voice. While the book is still being translated, the voice takes up the newer translation now and then, and the pages shown follow it. Pages with the translation drawn over them are read in it, page by page, in the voice of its language (a page whose models aren't here yet is read as it is). Translated books don't show your highlights (they are kept on the original).
- **Save a copy** (in the same dialog, once the book is shown translated) makes a copy of the whole book as it is shown, in the background with a notification: an EPUB of the book in the new language (side by side too), or, for PDFs, scans and comics shown with the translation drawn over them, a PDF of those pages whose words can be searched, selected and read aloud. FictionBook and web pages stay in their own kind of file. The copy, called "Title (Italian)", is saved where audiobooks go (Downloads, or the folder you chose) and put in your library beside the book, in its language.
- **Voices and models > Translation** lists every language with each model's size, download and delete.
- **Gemini, with your own key (optional):** in **Voices and models > Translation**, paste a Gemini API key (made at aistudio.google.com). It is checked with Google, then kept sealed with a key in the phone's Keystore and left out of backups; choose the model (the newest Flash is suggested) or switch Gemini off, and **Forget the key** removes it all. While it is on, books and selected passages are sent to Google a section at a time (with the two paragraphs before, for context), under your key's terms, and the models on the phone translate what Gemini doesn't: answers that lose a link or don't fit, and everything for ten minutes after Gemini fails (the dialog says why). Languages the phone has no models for can be translated by Gemini alone. Without a key nothing is ever sent. Gemini's translations are kept like the models', so they are still shown with Gemini switched off.
- **Glossary** (in the Translate dialog, with Gemini on): names and terms with how each is to be translated, kept the same all through the book. Add them by hand, or **Suggest from the book** asks Gemini for the names in the book's first pages. Only the terms a passage has are sent with it, and changing the glossary translates again only the passages it touches.

**Enhancing pages:** in the reader, ⋮ > **Enhance pages…** (for PDFs, scans, comics and other books shown as pages). **Clean and sharpen** works at once on every page as it is drawn: yellowed or grey paper made white, the type darker and crisper, photographs left as they are. **Make small pictures larger** enhances pictures set small for their pixels a few pages ahead, on the phone, with Real-ESRGAN's models (BSD-3-Clause) running on ncnn: on the phone's graphics chip through Vulkan, else on half its processor's cores; pictures hidden under a finer one (the paper of a layered scan, under its type) are left alone. A copy of the book with every picture enhanced can be saved with either model. Nothing is sent anywhere.
- **Faithful** (realesr-animevideov3) keeps type, line drawings and scans true to the original, only sharper, and leaves photographs as they are. On a page of 12-point type scanned at 75 ppi it brings the picture back far closer to the printed page than smooth enlarging does, and text recognition reads it without a wrong letter. **Sharp** (realesr-general-x4v3) does photographs too and sharpens more, though fine detail may be made up. **Off** shows the pictures as they are. The choice is kept for the book.
- A picture is enhanced when it is set at under 200 pixels an inch on its page: four times larger under 100, twice from 100, never past 16 million pixels. Text, shapes drawn as lines and fills, and stencils are never changed.
- Pages are done as you come to them, the page you are on first and then the next two, with a chip over the page while it is done. The enhanced picture is drawn in the original's place, so text, drawings, masks and close-ups stay exactly as they were.
- **Compare** (in the same dialog) shows the page's largest enhanced picture before and after, with a divider to drag.
- What is made is kept with the book, out of backups, up to 600 MB for all books (the pages read longest ago go first), and **Forget** drops a book's.
- **Save an enhanced copy** (in the same dialog) enhances every page in the background, with a notification, using what was enhanced already, and says first how large the copy may come to. A PDF (scans and DjVu books too) keeps everything but its pictures: each picture enhanced is replaced in the file where it is, so its text, links, contents, forms and other pictures stay as they were, and the old pictures are left out. A comic becomes a CBZ of its pages, those not enhanced kept byte for byte, with its ComicInfo.xml. The copy is saved where audiobooks go and put in the library as "Title (enhanced)". A book with nothing worth enhancing gets no copy, and says so.

**Finding books:** the + button > **Find books**. Free catalogues, searched from the app:
- **All**, the first and the one it opens on, searches every catalogue at once: Project Gutenberg, the Internet Archive, Open Library and your own catalogues that can be searched. Their books come in turn, each saying where it is from; a book found in several comes once (one to download before a lent copy). A catalogue that doesn't answer within 20 seconds is left out. Before a search it shows Project Gutenberg's most downloaded books.
- **Project Gutenberg** opens on its most downloaded books; search it by title or author.
- **Standard Ebooks** shows its newest books to everyone. Searching it is for its Patrons Circle: add its catalogue (+) with your patron e-mail as the user name.
- **Internet Archive**: free books and old scans anyone may download. Books it only lends are left out here.
- **Open Library**: books with a copy to read. Free ones download from the Internet Archive; lent ones say **Borrow on archive.org**, which opens their page in Booklark's browser (below).
- **Your own OPDS catalogues** (+ > **Add a catalogue**): a library's, a book site's, or your own server's (Calibre, Kavita, Komga…), with its sections to browse and its search when it has one. A user name and password are kept sealed with a key in the phone's Keystore, left out of backups, and sent only to that catalogue's own site. A selected catalogue of your own shows an × to remove it.
- **Filters and order** (the row under the search field) narrow any list or search and put it in order, all together. **Filters** opens them as pictures and chips to tap: kinds of book (fantasy, science fiction, mystery, history, science, poetry, comics and 28 more, any of those chosen), languages (the phone's first), when published (eras, or a slider), length (short to very long, drawn as books of their thickness, or a slider of pages), download size, the kind of file (EPUB, PDF, Kindle, FB2, comics, DjVu, documents), to download or to borrow, readers' rating (stars and up) and the author. Orders are tapped in turn and numbered: the first decides and the next ones break its ties (best rated, then most pages, say); newest and oldest, most and fewest pages, largest and smallest file replace each other. Each part shows as a chip under the search field, taken away with a tap; with no words typed, a filter or order alone shows the catalogues' matching books.
  - What a catalogue can do itself, it is asked to (the Internet Archive and Open Library search by subject, language, year, pages and rating; Project Gutenberg by subject and language; the Internet Archive by file kind), so the whole catalogue is searched, not just the books on show. The rest is decided from each book's entry. A book whose entry doesn't say (no page count, say) isn't hidden quietly: "N more might match" says what their catalogue doesn't tell, and **Show them too** lists them after the others. A download's size, and which files a book has where a list doesn't say, are looked up on the books' own pages (40 a list at most, a catalogue's in turn), shown as they come. No catalogue gives books' printed dimensions, so length is by pages, and size by the download.
- **A book's sheet** shows its cover, author, year, language and description, and its files that Booklark opens, the best first (an EPUB with pictures before one without, and so on). **Download** puts it in the folder open in the library (**Change** picks another), and **Open** reads it once it is there.
- **Downloads** run in the background with a notification and a line above the library. One cut off goes on where it stopped, and one waiting for a connection starts when there is one. A web page sent instead of a book is refused, saying so. A book's title, author and language come from the catalogue when its file has none, and a book already in the library isn't added twice.
- Booklark asks each site as itself (`Booklark/<version>`), at most once a second, and keeps a page it was given for five minutes. Everything goes over https: a plain http address is asked for over https.

**Book sites:** the + button > **Browse book sites** opens Booklark's own browser, on a page of sites with free books (Standard Ebooks, Project Gutenberg, the Internet Archive, Open Library, Wikisource). Any other site can be typed in the address bar; words typed there are searched for with DuckDuckGo.
- **A book a site offers** (EPUB, PDF, MOBI, FB2, DjVu, comics and the other kinds Booklark opens) is caught when you tap its link: "Download this book?" with its name and size, into the folder you choose. It downloads in the background like a catalogue's book, with the site's cookies (so books you are signed in for come too), each server given only its own. Other files can be opened in the phone's browser instead.
- **Pages are only opened over https** (a plain http address is asked for over https), never mixing insecure parts in. Pages can't reach the phone's files, open windows, ask where you are, or set cookies for other sites, and Google Safe Browsing warns of known harmful sites. A link for another app (mail, a store, an app's own link) asks first, and opens only apps that take links from a browser.
- **Sign-ins** stay in the browser on this phone and are left out of backups. ⋮ > **Clear browsing data** forgets them with the sites' saved data, the cache and the pages visited.
- **Borrowed:** borrow a book on archive.org (with a free account there), then tap **Add to Borrowed** on its page and say which loan you took (1 hour or 14 days). The book is kept at the top of the library with its cover and when the loan ends. Tapping it opens it in archive.org's reader; once the loan has ended it opens the book's page instead, to borrow it again. A long press takes it off the list (a loan is returned on archive.org). Booklark keeps only the book's name, title and author: the book is read on archive.org, and the browser's cache is emptied when it closes after showing one.

**Importing:** the + button, "Open with" and "Share to Booklark".

**Backups:**
- **Back up everything** (library ⋮ menu) writes one file with your folders, places, notes, bookmarks, reading time and settings, with the books or without them; **Bring back a backup** merges it into the library on any phone.
- **Google's backup** (Android's own, to your Google account) keeps the library itself (folders, places, notes, bookmarks), settings and mods, but not the book files, covers, fonts or audiobooks: it holds 25 MB at most, and a library past that wouldn't be backed up at all. After a restore, books whose file didn't come back show **Not on this phone**; tap one and add the same file again (or import it as usual) and it is back where it was, at your place, with its notes. Another copy of the book can take its place too.
- **Moving to a new phone** with Android's transfer (cable or Wi-Fi) takes everything, books included, except the browser's sign-ins.

**Mods:** the library's ⋮ menu > Mods. A mod is a `.blmod` file (Lua in a zip) that adds to the app; for now, voices for reading aloud. Before a mod is added you see what it is and every internet host it may reach, and it can reach no others. See [docs/mods.md](docs/mods.md) for making one.

**On slower phones:** the models (voices, text recognition, translation, enhancing) are loaded when first used and let go of a few minutes after the last use. When you leave Booklark, or the phone runs short of memory, those unused for half a minute go at once; a voice reading aloud stays. Supertonic holds about 0.55 GB while it reads, a Piper voice about 0.1 GB. The app's own code is cut down by R8 to what it uses (about 14 MB instead of 70), so it installs and starts faster.

## Coming next
1. Google Play.

## Building

You need JDK 17, the Android SDK with `platforms;android-37.1`, `build-tools;36.1.0`, `ndk;29.0.14206865` and `cmake;4.1.2`, a C and C++ compiler for this machine (the build compiles eSpeak NG's data with it), Python 3, and Gradle 9.9.3. No wrapper jar is kept in the repository; CI installs Gradle with `gradle/actions/setup-gradle`.

The native libraries come in as git submodules. Firefox Translations has many submodules of its own (for training models), of which the app needs a few, so check out those alone:

```sh
git clone https://github.com/worldshapergame/Booklark && cd Booklark
git submodule update --init                          # the native libraries
python3 scripts/check-native-licenses.py --init      # the few submodules of Firefox Translations the app is built from
```

ONNX Runtime, which runs the voices and text recognition, is built from its source with only the operators Booklark's models use and without telemetry (about 20 minutes each on 4 cores, and about 2 GB of disk; it also needs git, curl, patch and a JDK). The app takes it from `native/onnxruntime/out/<abi>`:

```sh
native/onnxruntime/build.sh arm64-v8a ~/onnxruntime-work native/onnxruntime/out/arm64-v8a
native/onnxruntime/build.sh x86_64 ~/onnxruntime-work native/onnxruntime/out/x86_64
```

```sh
gradle :core:test                                    # text, library and conversion logic (plain JVM)
gradle :mods:test                                    # the mod sandbox and API (plain JVM)
gradle :voices:test                                  # Supertonic and Piper: text, phonemes, word timing, licences, downloads (plain JVM)
gradle :voices:fetchSupertonic -Pinto=$HOME/supertonic-3    # the model (401 MB), checked as the app checks it
gradle :voices:fetchPiper -Pinto=$HOME/piper                # one Piper voice (it_IT-paola-medium, 63 MB), the same way
BOOKLARK_SUPERTONIC=$HOME/supertonic-3 BOOKLARK_PIPER=$HOME/piper gradle :voices:test   # ...then the tests that really speak run too
gradle :voices:piperCatalog                          # read every Piper model card again and rewrite the list of voices offered
gradle :vision:test                                  # scanning and pictures: pages found and flattened, text recognition, enhancing (plain JVM)
gradle :vision:fetchOcr -Pinto=$HOME/ocr -Ppacks=ocr-eslav,ocr-el,ocr-flatten   # the text recognition models, checked as the app checks them
BOOKLARK_OCR=$HOME/ocr gradle :vision:test           # ...then the tests that really read run too
native/onnxruntime/build.sh host ~/onnxruntime-work ~/onnxruntime   # ONNX Runtime built the same way for this machine...
BOOKLARK_ORT=$HOME/onnxruntime gradle :voices:test :vision:test     # ...so the models' tests run on it, checking its operators
native/onnxruntime/ops.sh $HOME/supertonic-3 $HOME/piper $HOME/ocr   # list the operators again when a model changes (rewrites ops.config)
gradle :translate:test                               # translation: blocks of a chapter, its markup, routing, the cache (plain JVM)
gradle :translate:fetchModels -Pinto=$HOME/translate # Mozilla's en-it, it-en and en-de models (25 MB each), checked as the app checks them
BOOKLARK_TRANSLATE=$HOME/translate gradle :translate:test   # ...then the translator is built for this machine and really translates
gradle :translate:translationCatalog                 # read Mozilla's model registry again and rewrite the list of models offered
gradle :app:testDebugUnitTest -Proborazzi.test.record=true   # Robolectric UI tests; screenshots in app/build/shots
gradle :app:connectedDebugAndroidTest                # every format imports, opens and renders (device or emulator)
gradle -PbooklarkTestBuildType=release :app:connectedReleaseAndroidTest   # the same on the release build, as CI runs them
gradle :app:assembleRelease                          # the APK, cut down by R8 (names kept, so crash reports read as the source)
gradle :app:bundleRelease                            # the bundle Google Play takes, checked by bundletool (checkBundleRelease)
python3 scripts/check-16k-pages.py app/build/outputs/apk/release/app-release.apk app/build/outputs/bundle/release/app-release.aab   # phones with 16 KB pages
gradle :app:licenseeAndroidRelease                   # every library's licence allows selling the app alongside AGPL code
python3 scripts/check-native-licenses.py             # the same for the native submodules
```

**Modules:**
- `:core`: pure Kotlin. Library tree rules, reading positions and the ribbon, document converters, procedural textures, a page's text reflowed, and the paragraphs a translation is drawn over (their boxes, joined lines, alignment, fitting and colours).
- `:native`: the app's C and C++ code (JNI): CLD2 for telling languages apart, libarchive for RAR comics, eSpeak NG for Piper's phonemes, and, in a library of its own, Firefox's translator (Bergamot, with Marian). Their sources are git submodules in `native/third_party`, pinned to a commit. eSpeak NG's data is compiled from its submodule at build time, and only the dictionaries Piper's voices need go into the app.
- `native/onnxruntime`: ONNX Runtime 1.32.0 built from source: `build.sh` fetches it and the code it carries with git at the commits its release names (checking each), applies its patches and builds the library for one ABI, with its JNI library for the phones built against it (`jni/`); `ops.config` is the list of operators kept, written by `ops.sh` from the models themselves, from the same models as ONNX Runtime optimises them, and from every Piper voice and text recogniser the app offers (read from the start of their files over the network, without their weights).
- `:mods`: pure Kotlin. Mod packages, the Lua sandbox (LuaJ) and the mod API.
- `:voices`: pure Kotlin. Supertonic 3 and Piper on ONNX Runtime (text clean-up, phonemes to ids as Piper does them, word timing), the Piper voice list and its licence rule, and the checked, resumable model downloader.
- `:translate`: pure Kotlin. Translating books on the phone with Mozilla's Firefox Translations models: the list of models (pivoting through English between two other languages), a chapter's blocks and their markup, which language each block is in, a cache, so nothing is translated twice, whole books (an EPUB's spine and contents, or one document) written back translated or side by side, and Gemini's API as a translator that goes first when you give it a key (sections with context and a glossary, answers checked).
- `:app`: the Android app (Compose, Room, DataStore, Coil, MuPDF).

### Signing in CI
CI builds the APK and the Play bundle (`.aab`) and checks them; neither is uploaded anywhere while the repository is public. Without secrets, both are signed with a cached debug key. To sign them with Google Play's upload key, add these repository secrets:
- `BOOKLARK_UPLOAD_KEYSTORE_B64`: the keystore, base64-encoded;
- `BOOKLARK_UPLOAD_KEYSTORE_PASSWORD`;
- `BOOKLARK_UPLOAD_KEY_ALIAS`;
- `BOOKLARK_UPLOAD_KEY_PASSWORD`.

Locally the same key is taken from `BOOKLARK_UPLOAD_KEYSTORE` (the keystore's path) and the three others. Play signs the APKs it hands out with the app's own key; the upload key only shows Play the bundle came from you.

### Google Play
- **What Play Console asks for** (the listing's text, the privacy policy's address, Data safety, the content rating, the foreground services) is in [store/play-console.md](store/play-console.md), ready to paste.
- **The privacy policy** is [docs/privacy.md](docs/privacy.md), published by GitHub Pages (Settings → Pages → `main`, `/docs`) at `https://worldshapergame.github.io/Booklark/privacy`. It lists every place the app connects to; keep it in step when that changes.
- **A bundle for Play** carries a version code higher than the last one uploaded: `gradle -PbooklarkVersionCode=2026120901 -PbooklarkVersionName=1.0 :app:bundleRelease` (the date and a number, so each upload is higher than the one before).
- **The store graphics** (512-pixel icon, 1024 × 500 feature graphic, phone screenshots of the library, Find books and Voices and models) come from a screenshot test that runs only when asked, into `app/build/store`: `BOOKLARK_STORE_GRAPHICS=1 gradle :app:recordRoborazziDebug --tests '*StoreGraphics*' --tests '*StoreLibraryShots*'`.

## Licence
Booklark is free software: you can redistribute it and/or modify it under the terms of the GNU Affero General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version. See [LICENSE](LICENSE).

It is built with MuPDF (AGPL-3.0) and other free libraries; [THIRD_PARTY.md](THIRD_PARTY.md) lists them. The app's About screen (library ⋮ menu) shows every library with its licence and links to the source code of the exact version installed.

The build only accepts libraries whose licences allow this: `licensee` checks the Java and Kotlin ones, and `scripts/check-native-licenses.py` the native ones.
