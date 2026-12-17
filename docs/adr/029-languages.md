# ADR-029: One word list per language for the features that read text

- **Status:** Accepted (Felix, 2026-12-14: "the ad detection and all other features should be multilanguage capable")
- **Date:** 2026-12-14
- **Task:** S5-47

## Context
Transcription works in every language Android offers (S5-46). What reads the transcript and the show notes did not: the cue words for ads, "guest is …", "ich bin …", stop words and the recognition of a text's language existed in German and English, a few also in French and Spanish. Some code also took spaces, capitals and ASCII word borders for granted. Japanese, Chinese and Thai have no spaces between words; Arabic, Hindi, Korean and others have no capitals.

## Options
| | For | Against |
|---|---|---|
| A. Ask the language model instead of using word lists | no lists | Gemini Nano works only with SemaPod in front; Google names English and Korean as validated; names and ads must not depend on it alone |
| B. A library per language (stemmer, tokenizer, name recognition) | better word forms | several dependencies, megabytes of data, and still no ad phrases |
| **C. One small list per language, and rules that go by script** | no dependency, works offline and in the background, each language is one reviewable entry | lists are short and have to be right |

## Decision
C. `core/text/Lexicons` has one `Lexicon` per language: function words, filler words, phrases for ads, for hosts and guests, for introducing oneself, for refusals of the model, and "subscribe".
- **26 languages besides German and English:** Arabic, Catalan, Chinese, Czech (also Slovak), Danish, Dutch, Finnish, French, Greek, Hindi, Hungarian, Indonesian (also Malay), Italian, Japanese, Korean, Norwegian, Polish, Portuguese, Romanian, Russian, Spanish, Swedish, Thai, Turkish, Ukrainian, Vietnamese.
- **German and English stay where they were** and apply to every episode as before, because sponsor reads mix languages. The other lists apply only to episodes in that language; for show notes, the guest and host labels of all languages apply, because notes are often in another language than the feed says.
- **`Scripts`** decides by the letters alone: which language a script stands for, whether words are joined with spaces, how text without spaces is cut into pieces (pairs of characters for Chinese and Japanese, four for Thai), where a sentence ends.
- **A text's language** comes from its script where only one supported language uses it, else from function words. Persian, Urdu, Marathi and others that share a script keep the language the feed or the recognizer gives.
- **Names in scripts without capitals** are taken only after a label with a colon ("ゲスト：…"), never from running text.

## What is checked, and what isn't
- For every language a made-up conversation, a made-up sponsor read and a made-up guest line: the language is recognised, the read has a sponsor, a code and an offer, the conversation has none of them, the guest is found.
- The patterns also ran on Android (emulator, API 36): its regular expressions are ICU's, not Java's.
- **German and English unchanged:** old and new code gave the same language, ad cues, keyword titles and text vectors for 1,520 transcript lines of three episodes, and the same hosts, guests and teasers for the notes of 780 episodes from 13 public feeds.
- **The lists were written for this by Claude and no native speaker has read them.** Samples and lists have the same author, so the tests show that the code works, not how many real ads it finds.
- No real podcast in one of the 26 languages has been analysed.

## Consequences
- **Any other language** is transcribed and gets chapters, search, loudness and speakers. Ads are then found by music, known spots, earlier reads and the language model, guests only by feed tags and what the German and English rules see. "Likely places" (ADR-028) falls back to searching everywhere.
- **Names from the transcript** need spaces between words, so Japanese, Chinese and Thai speakers get names only from the publisher, the voice book or by elimination.
- **Latin languages with many word forms** (Polish, Czech, Finnish, Hungarian, Turkish) keep the simple ending rule, so their chapter borders and search match fewer forms. Russian, Ukrainian, Greek and Korean words are cut to their first letters instead.
- **The token estimate** for Gemini Nano counts other alphabets and Chinese characters higher, on the safe side; not measured.
- **Finished analyses stay.** No stage version was raised, because German and English results don't change. An episode in another language gets the new rules with "Analyse again"; its text vectors until then match searches less well.
- **The app itself** is still in English and German.
- **To add a language:** one entry in a `Lexicons*.kt` file, its line in `Lexicons.kt`, and a sample in `LanguageSamples.kt`; the tests then cover it.
