# Changelog

## [0.9.3] – 2026-12-03

### Added

- **Choose where the lookup button shows:** everywhere, in all apps but not on
  the home screen, or only in the apps you pick (Settings → Where the button
  shows). When Verba can't tell which app is open, the button shows.

## [0.9.2] – 2026-12-03

### Added

- **Verba tells you when the lookup button was stopped.** Some devices end
  apps in the background for good; Android then leaves the button off although
  its switch says "on", and an app can't restart it by itself. Verba now shows
  this on its start page and how to get the button back.
- Settings → Button disappears? lists what can help against it, on Xiaomi,
  Redmi and Poco with a shortcut to the autostart page.

### Changed

- **New icon:** a "V" as in books, white on black with a full stop in amber.
- **The lookup button shows the same mark** and follows the theme: white in
  the light theme, black in the dark one, pure black and white in E-ink mode.

## [0.9.1] – 2026-12-03

### Fixed

- **The lookup button no longer disappears when you switch apps.** The home
  screen sometimes reports itself only after the next app has opened; Verba
  then thought you were on the home screen and hid the button. The button now
  stays visible there, too – only the lock screen and Verba itself go without.
- It also comes back reliably after unlocking, and when Android doesn't answer
  the request for a screenshot.

## [0.9.0] – 2026-12-02

### Look up words in any app

A first version of the lookup over other apps – made for manga, where the
text is part of the picture:

- **A small button over other apps:** tap it and the screen freezes, the text
  on it stands out. Tap a word or circle several, and a card shows the
  translation right there.
- **Save with one tap**, together with the speech bubble or paragraph the
  word is in. The card also lets you look up the other words of the text;
  "More" opens the full sheet.
- **Comic capitals become readable:** "DON'T LINGER." is shown and saved as
  "Don't linger."
- **E-ink mode:** solid frames, no dimming, no animations.
- The button can be moved, and stays away from the home screen, the lock
  screen and Verba itself.

Turn it on under Settings → Look up in any app. Verba uses an Android
accessibility service for this; what it can and can't see is described in
the README under Privacy.

### Fixed

- Settings → Read the screen now says where the tile is. Before, nothing
  happened when it had already been added.

### Good to know

- How fast it is on the Poco F6 Pro and the Boox Go 7 is not measured yet.
- Apps that forbid screenshots (Mihon in incognito mode, banking apps) can't
  be read.

## [0.8.0] – 2026-11-25

### Word of the day

- **Home screen widget** "Word of the day": one of your words with its
  translation and the sentence you found it in (the word in bold), a
  different one every day. Tap it to open the word's page.
- **Nothing runs in the background:** the widget is drawn when you place it,
  when you leave Verba (so new words count) and shortly after midnight by
  Android's alarm clock – inexact, no extra permission.
- **Light, dark and E-ink:** follows the system theme; in Verba's E-ink mode
  it is black on white with a frame.
- **The same word everywhere:** the choice is a documented function of the
  date and the words (`docs/data-format.md`), so another app with the same
  words – such as Hora – can show the same word of the day.

## [0.7.0] – 2026-11-25

### Backup and export

Settings → Backup and export, everything through the system file picker
(no storage permission):

- **Back up:** all words, sentences, books and learning progress in one
  JSON file.
- **Restore:** merges a backup into what's on the device – words that are
  missing are added, for words in both the newer change wins, and words
  saved on two devices become one. Restoring an old backup never undoes
  newer work.
- **CSV:** one row per word with translation, sentence, book, learning
  status and date – for spreadsheets and other apps (opens correctly in
  Excel, Chinese and Japanese included).
- **Anki:** a deck (.apkg) for AnkiDroid or Anki with a cloze note per word:
  your sentence with the gap, the translation as a hint to tap. Exporting
  again updates the notes in Anki instead of duplicating them.

### Good to know

- The formats are described in `docs/data-format.md`; the JSON backup is
  also the basis for a later sync.
- Sentence translation (planned as 0.7.0) is postponed: offline translation
  is feasible but a bigger piece of work (see the issue on GitHub).
- The privacy note in the settings now also mentions the text recognition
  models and exports.

## [0.6.0] – 2026-11-24

### Text in images and on the screen

- **Find text in images:** share a manga page or screenshot to "Find text
  with Verba" (e.g. from Mihon or the gallery), or tap the image icon above
  the word list. Verba frames every speech bubble and paragraph; tap one to
  open the usual sheet – the bubble becomes the sentence, tap the word you
  want. A "Text" view lists everything that was recognized.
- **Read the screen:** a quick settings tile (add it under Settings → Text
  recognition) takes one picture of the screen and shows its text. Android
  asks for consent each time; the picture stays in memory and is never
  saved.
- **Scripts:** Chinese (simplified and traditional), Japanese – including
  vertical columns, read right to left – and Latin script.
- **On your device:** PaddleOCR's PP-OCRv5 mobile models on ncnn. The
  models (11 MB) are downloaded once, when you first use text recognition or
  under Settings → Text recognition, and checked before use.

### Good to know

- The app grows from 3 to 7 MB (the recognition library for ARM devices).
- New permission for the tile only: a foreground service while one frame is
  captured.
- Tested on emulators with Pepper&Carrot pages and test pages; real manga
  with hand-drawn lettering and furigana can be harder.

## [0.5.0] – 2026-11-24

### Review

- **Flashcards from your own sentences:** the card shows the sentence with
  a gap where the word was; "Show hint" reveals the translation. The answer
  shows the word, its translation and definition. Words saved without a
  sentence ask for the word by its meaning.
- **Spaced repetition with FSRS-6**, the scheduler Anki uses, ported from
  the reference implementation and tested against its numbers. New words
  go through two short steps (1 and 10 minutes); after that each rating
  plans the next review for when you're about to forget the word. Every
  rating button shows its interval.
- **Daily limits:** 20 new words and 200 reviews a day by default, changed
  under Settings → Review. A day starts at 4 a.m.
- **Undo** the last rating; edit a word right from its card.
- Words with several sentences show them **in turn**.
- The home screen shows what is due; the word list can be **filtered by
  learning status** (new, learning, known – known means remembered for at
  least three weeks); each word's page shows its progress and can reset it.
- **E-ink mode:** no animation when the answer appears, larger rating
  buttons.

### Good to know

- Reviews are logged separately from the words (date, rating, the sentence
  shown), ready for export and sync later; see `docs/data-format.md`.
- Updating keeps all your words: the database moves to version 2 on first
  start.

## [0.4.0] – 2026-11-24

### Your word list

- **Search** in base forms, translations, definitions, the words as they
  appeared, sentences and book titles – also in Chinese and Japanese.
- **Filters** by language (when you collect in more than one) and by book,
  novel or manga, with the number of words each.
- **A page per word:** change base form, translation and definition, see
  every sentence with its book, app and date, delete single sentences.
- **Delete** a word and get it back with "Undo" right afterwards.
- **Merge duplicates:** Verba points out words that are probably the same
  ("running" and "run", also via the dictionary) and merges them in one
  tap – sentences and translations are kept. Any two words of a language
  can be merged by hand, and changing a base form to one you already have
  offers the same.

### Good to know

- Filtering by learning status comes with reviewing (0.5.0).

## [0.3.0] – 2026-11-23

### Offline dictionaries

- **Settings → Dictionaries:** pick the dictionaries for the languages you
  read and download them once; after that they work without internet. So
  far: English → German (240,000 words), Japanese → German, Japanese →
  English (217,000 each) and Chinese → English (122,000), 9–22 MB each.
- The sheet now fills in the base form, translation and definition from the
  dictionary and lists the other meanings; tap one to use it. Fields you
  typed into stay as you typed them, and a word you saved before keeps
  your translation.
- Verba finds what you mean, not only the exact word: "running" → run,
  "gave up" → give up, 食べた → 食べる; in Chinese and Japanese it takes the
  longest dictionary match from the character you tapped.
- Where there's no dictionary into your language yet (e.g. Chinese →
  German), Verba uses the English one and says so.
- Chinese readings are shown with tone marks (xué xí).
- Each dictionary lists its sources and licenses. A dictionary file you
  downloaded yourself can be imported.

### Good to know

- Verba now has the internet permission – used only when you download a
  dictionary, and only from this project's releases on GitHub.

## [0.2.0] – 2026-11-23

### Collect words from any app

- Select text in another app and choose **Verba** in the selection menu –
  or share it to Verba. Reading apps that send words to an external
  dictionary (ColorDict or Aard 2) reach Verba the same way.
- A small sheet opens over what you're reading: the word, its base form,
  a translation, a definition and the book, novel or manga. Verba
  remembers the title you used last in that app.
- Select a whole sentence and tap the word you want: the sentence is saved
  with it. Languages without spaces – Chinese, Japanese, Thai – are split
  into words too.
- **Any language:** Verba guesses the language from the script and lets you
  change it; translations go into your own language (Settings → Translate
  into).
- English words get their base form ("running" → "run"); other languages
  keep the word for now. You can always edit it.
- Saving a word you already have adds the new sentence to it instead of a
  duplicate.
- The home screen lists your words with their latest sentence.
- There's no dictionary yet, so you type the translation yourself. Offline
  dictionaries come with 0.3.0.

### Good to know

- The selection menu shows Verba only in apps that look for text tools,
  such as Chrome or Firefox. Everywhere else: Share → Save to Verba.

## [0.1.0] – 2026-11-23

### The foundation

- First version: Verba installs, starts and has its settings – collecting
  words comes with 0.2.0.
- Light and dark theme, following the system or set by hand.
- **E-ink mode:** pure black and white, no animations, larger touch targets.
  On Boox e-readers Verba suggests it on first start.
- English and German; the app language can differ from the system language.
- No permissions, no internet access, no Google Play services. Your data is
  excluded from Google's cloud backup.
- Releases are signed and can be installed and kept up to date with
  Obtainium.
