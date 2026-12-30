# Translating the interface

The app's interface is in English by default and has a Russian translation. Adding another language takes one file and no programming.

## How the app picks a language

- It follows the phone's language. If there is no translation for it, the interface is English.
- A language can also be chosen inside the app: **Settings → Interface language**. On Android 13 and newer the same list appears in the system settings under the app's language.
- The list is built automatically from the translation files, so a new file is all a new language needs.

The interface language is separate from the learner's **native language** (Settings → Native language). The native language is what the tutor understands when you are stuck, and the language of the written summary; it can be any language and needs no translation file.

## Add a language

1. Copy `app/src/main/res/values/strings.xml` (English, the source) to `app/src/main/res/values-xx/strings.xml`, where `xx` is the two-letter code of your language: `values-es` for Spanish, `values-de` for German. For a regional variant use `values-pt-rBR` (note the `r` before the region).
2. Translate the text between the tags. Keep the `name="..."` part and the tags themselves unchanged:

   ```xml
   <string name="home_check_level">Check my level</string>
   ```

   becomes

   ```xml
   <string name="home_check_level">Comprobar mi nivel</string>
   ```

3. Delete the `app_name` line from your file: the app name is not translated.
4. Open a pull request, or attach the file to an issue if you do not use git. Say which language it is and whether you are a native speaker.

`app/src/main/res/values-ru/strings.xml` is a complete example of a translation.

## Rules for the text

- **Placeholders** such as `%1$s` and `%2$d` stand for a value the app puts in (a name, a number, a time). Keep every one of them, exactly as written; you may move them to where your language needs them. The comment above a line says what each one stands for.
- **Apostrophes** are written `\'` (`Tutor\'s correction`). Write `&amp;` for `&` and `&lt;` for `<`. `\n` is a line break. `%%` is a percent sign.
- **Plurals.** A `<plurals>` block has one line per form your language needs: English uses `one` and `other`; Russian uses `one`, `few`, `many` and `other`. Use the forms your language has ([the list per language](https://www.unicode.org/cldr/charts/latest/supplemental/language_plural_rules.html)); `other` is always required.
- **Do not translate** names: Voice Tutor, Gemini, Google, Android Auto, Bluetooth, the levels A1–C2.
- **Spoken examples** in quotes (“correct me more often”, “wait longer”) are things the learner can say to the tutor. Translate them into natural phrases of your language: the tutor understands requests in the learner's native language.
- Keep it short: most of these texts sit on buttons and in a car's screen. Address the user the way a friendly app in your language does.
- Please do not submit an unchecked machine translation. A plain English interface is better than a translated one that nobody has read.

## Check it (optional)

With Android Studio or the command line from the README:

```bash
./gradlew testDebugUnitTest assembleDebug lintDebug
```

Lint reports a text you missed (`MissingTranslation`) or a placeholder that does not match the English one. Then install the app, choose your language in Settings → Interface language and look through the screens: Home, Settings, a conversation, Car setup.

## What is not translated yet

- Lesson titles in the catalog (`app/src/main/assets/lessons.json`) are in English: they are also what you say to the tutor to pick a lesson.
- Rare technical details inside an error message (for example a file name or the server's own words) stay in English, after a translated explanation.
- The tutor's instructions (`app/src/main/assets/prompts/`) are in English on purpose: they are written for the model, not for the learner.
