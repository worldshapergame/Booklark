---
title: Booklark privacy policy
---

# Booklark privacy policy

*In effect from 9 December 2026.*

**In short:** Booklark has no account, no ads, no analytics and no crash reporting. Its developer receives nothing
from your phone. Your books, notes and settings stay on your phone, and Booklark goes online only when you ask it to
do something that needs the internet, to the services listed below.

## What stays on your phone

Everything Booklark keeps is kept on your phone: your books and their covers, folders, reading places, bookmarks,
highlights and notes, the pages you scan and the photos taken for them, audiobooks you make, translations, enhanced
pictures, downloaded voices and models, and your settings.

Reading aloud, text recognition, translation with the downloaded models and picture enhancement all run on the phone:
the text and pictures they work on are not sent anywhere.

The camera is used only while you scan pages, and its pictures only to make the scanned book.

## When Booklark goes online, and to where

Booklark connects only over encrypted connections (https). Like any internet connection, each service it reaches
sees your phone's IP address. Apart from what the table below names, Booklark sends nothing that identifies you or
your phone.

| When you… | Booklark contacts | What they receive |
|---|---|---|
| download voices or text recognition models (Voices and models) | huggingface.co and the download servers it sends Booklark to | which files are downloaded |
| download translation models | storage.googleapis.com (Mozilla's Firefox Translations models) | which files are downloaded |
| find books (Find books) | www.gutenberg.org, archive.org and its download servers (\*.archive.org), openlibrary.org, covers.openlibrary.org, standardebooks.org, and any catalogue you add yourself | your search words, the pages, covers and books you open or download; for a catalogue you add, the user name and password you gave it |
| look up a word or a passage | en.wiktionary.org, or Wikipedia in the book's language (\*.wikipedia.org) | the words you selected |
| browse book sites in Booklark's browser | the sites you visit; duckduckgo.com when you type words instead of an address | what any web browser sends to the sites it visits; sites may set cookies, kept until you clear the browser's data |
| translate with Gemini (only after you add your own Gemini API key) | generativelanguage.googleapis.com (Google) | the text being translated, the book's glossary and your key; Google's Gemini API terms apply to it |
| use a mod | only the hosts the mod lists, which Booklark shows you before you turn the mod on | what the mod sends |

Booklark's browser uses Android's WebView, whose Safe Browsing (by Google) checks the addresses you visit against
lists of harmful sites.

Books borrowed from the Internet Archive are borrowed and read on archive.org's own pages, under its terms; Booklark
keeps only the item's title, author, cover and when the loan ends, to show them in your library.

Without a Gemini key, Booklark never contacts Gemini. Without the actions above, Booklark doesn't go online at all.

## What Booklark never does

- No analytics, advertising, tracking or crash reports.
- No account or sign-in of its own.
- No selling or sharing of your data: Booklark's developer never receives it.
- The ONNX Runtime library Booklark runs its models on is built without its telemetry.

## Other apps and Android

- When you share something (a passage, a book, an audiobook), open a link in another app, translate in another app,
  or upload an audiobook to YouTube, it goes to the app you choose, under that app's own policy.
- The phone's own voices, when you choose them, are run by your phone's speech engine.
- If Android's backup is on, Android saves Booklark's library (titles, folders, reading places, notes and bookmarks),
  its settings and your mods to your Google account, as it does for other apps. Book files, covers, fonts and
  audiobooks are left out of it. Booklark's own backup files go only where you save them.

## Permissions

- **Internet:** for the actions in the table above.
- **Camera:** to scan pages, asked for the first time you scan.
- **Notifications:** to show the progress of downloads and of books being made, and the controls for reading aloud.
- **Foreground services:** to go on reading aloud, downloading, and making audiobooks, scans and translations while
  you use other apps.
- **Storage (Android 10 and older only):** to save audiobooks and copies to your Downloads folder, and to keep your books in Documents or Download when you choose to. On Android 11 and later neither needs a permission.

## Children

Booklark is a reader for everyone. It collects nothing from anyone, children included.

## Removing your data

Delete books and scans in the library and audiobooks in Audiobooks; delete voices and models in Voices and models; remove your Gemini
key in its settings; clear the browser's data from its menu. Uninstalling Booklark removes everything it kept on your
phone.

## Changes and questions

Changes to this policy are published on this page, with the date they take effect. Booklark is open source: its code
is at [github.com/worldshapergame/Booklark](https://github.com/worldshapergame/Booklark). For questions, write to the
e-mail address on Booklark's Google Play page.
