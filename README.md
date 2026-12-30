# Voice-Only Language Tutor

**Learn a language by ear and by mouth. No screen.** You talk, it talks back like a person: asks about your day, follows what you say, quietly fixes your mistakes, helps when you forget a word, and remembers what to bring back next time. Everything happens by voice: you train to understand speech and to answer in speech. It works in the car, on a walk, in headphones at home.

*Русское описание: [README.ru.md](README.ru.md)*

> **Status: early and honest.** Built in a few evenings for one learner (a Russian-speaking doctor learning English on a 40-minute commute). It works on the author's phone. Android Auto support is written but **not yet verified in a real car**. Only English as the target language is tuned so far; the design is not tied to English, and other languages are the plan. Expect rough edges, and please tell us about them.

> **Made with AI.** The author is a doctor, not a programmer. The idea, the requirements and the testing by ear are his; the code and the tutor's instructions were written by an AI assistant. Some things here may look odd to an experienced developer. Please be kind, and please say what you would do differently: making it more convenient is exactly what we need help with.

## Why this exists

Most language apps teach you to read and to tap. But the hard part of a language is the live one: catching what was said and answering before the moment has passed. That is trained only by talking. And the best time for talking is the time when your eyes and hands are busy anyway: a commute, a walk, the dishes. What was missing was a tutor that:

- works **entirely by voice**, with the phone in a pocket and the screen off;
- holds a **real conversation** instead of running a questionnaire;
- lets you **fall back on your native language** for a missing word, then checks that word again later;
- can be **steered by voice**: change the topic, start a role-play, ask it to be stricter, ask it to wait longer while you think;
- is **cheap or free** to run.

## What it does

- **Talks like a person.** The tutor asks instead of guessing, builds each question on what you already said, comes back to things you mentioned earlier, tells a little about itself, and never asks the same thing twice. Each lesson is prepared with a pool of 30–40 everyday questions real people ask in that situation; the tutor picks from it by context.
- **Corrects without killing the conversation.** By default mistakes are fixed by a quiet recast inside the reply ("Oh, you *came back* from Milan last week?"). A spoken correction with "can you say it?" comes as often as you choose: rarely, normally or for every mistake. Everything else goes into the closing summary.
- **Native-language rescue.** Say a word in your own language mid-sentence; the tutor gives the English, asks you to say the sentence again, and checks the word later.
- **Voice commands.** "Let's change the topic", "be stricter", "wait longer, I need time to think", "answer faster", "speak slower", "correct me more often", "translate everything you say", "you are a border officer at Milan airport, ask me questions", "stop" / «хватит».
- **Four characters:** a funny friend, a strict coach, a playful teaser, a calm and patient one.
- **Car mode.** Android Auto media app, steering-wheel buttons (play/pause, next question, repeat), "Ready?" when the phone connects to the car, silence while the navigator speaks, automatic end when the phone disconnects.
- **Thinking pause.** How long the tutor waits before answering is adjustable from 1 to 5 seconds, by slider or by voice.
- **Memory.** Mistakes and new words from each session are saved and brought back in later sessions. A short spoken summary closes each session; a written one is kept in the app.
- **47 ready lessons**: everyday life, travel, work, medical English (patient history, explaining a procedure, case presentation, congress small talk), drills (ready phrases for cafe/airport/hotel, quick translation, retelling, pronunciation).
- **Your own material.** Make a lesson from a topic said aloud, or from a file: PDF, DOCX, EPUB, FB2, RTF, TXT, HTML, PPTX.
- **Level check.** A ten-minute spoken placement interview (CEFR A1–C2).
- **Voice sampler.** Thirty voices; listen to each before choosing.
- **Interface in English and Russian.** It follows the phone's language and can be switched in Settings. Your native language (the one the tutor understands when you are stuck, and the language of the written summary) can be any: set it in Settings.

## What you need

- An Android phone (Android 10+).
- A **Google Gemini API key** from [Google AI Studio](https://aistudio.google.com/apikey). At the time of writing the free tier was enough for daily use; check the current limits yourself. Note that on the free tier Google may use your conversations to improve its products: **do not say anything private, and never name real patients or clients.**
- Gemini is not available in every country; a VPN may be needed if it is not available in yours. The app tells you when Google refuses the request.
- No server and no account with us: the app talks to Google directly, and the key is stored encrypted on your phone.

## Install without a computer

You do not need to be a programmer. You need an Android phone (Android 10 or newer) and about ten minutes.

1. **Download the app.** On the phone, open the [latest release](https://github.com/paslarii-beep/voice-only-language-tutor/releases/latest) and tap the file that ends in `.apk`.
2. **Install it.** Open the downloaded file. Android will say that the app is not from the store and ask you to allow installing from your browser or file manager. That is expected: the app is not in Google Play. Allow it, then tap Install. If you want to be sure the file is the real one, its SHA-256 checksum is written in the release notes.
3. **Get a Gemini key.** The tutor's brain is Google Gemini, and it needs your own key. Open [aistudio.google.com/apikey](https://aistudio.google.com/apikey), sign in with a Google account, tap "Create API key" and copy it. At the time of writing this was free.
4. **Paste the key.** Open Voice Tutor, tap the gear at the top right, paste the key and tap Save.
5. **Talk.** Tap ▶ next to "Free Talk" and allow the microphone. For the first time, "Check my level" is a good start: ten minutes of talking, and the tutor adjusts to you.

Good to know:

- A VPN may be needed if Gemini is not available in your country.
- The interface is still a mix of English and Russian, and the help in your own language has been tried only with Russian speakers. An English interface and other languages are next.
- On the free Gemini tier Google may use your conversations to improve its products. Do not say anything private.
- To update, install the newer file over the old one; your lessons, mistakes and words stay.

### In the car (Android Auto)

Apps that are not from Google Play are hidden on the car screen by default. To see Voice Tutor there, turn on Android Auto's developer option once:

1. On the phone open Android Auto's settings (Settings → Apps → Android Auto → Additional settings in the app).
2. Scroll to the bottom and tap "Version", then tap "Version and permission info" ten times and confirm "Allow development settings?".
3. Open the three-dot menu → "Developer settings" and turn on the option that allows apps from unknown sources.
4. In the app, open "Подготовка к машине" (car setup) and go through the list.

This is the documented way to run a media app that is not from the store ([Android for Cars: testing](https://developer.android.com/training/cars/testing)). Car mode has not been verified in a real car yet: if you try it, please tell us what happened.

## Build from source

For developers. Prerequisites: JDK 17 and the Android SDK.

```bash
export JAVA_HOME="/path/to/jdk17"
export ANDROID_HOME="/path/to/android-sdk"
./gradlew testDebugUnitTest assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

On Windows, `build.ps1` and `install.ps1` do the same (edit the paths at the top). A build made this way is signed with the Android debug key, so it cannot be installed over a file from Releases; uninstall one before installing the other.

## Try the tutor without a phone

`tools/talk.mjs` runs a text conversation against the same Gemini Live model with the same prompts; a second model plays the learner. It is how the conversation style was tuned.

```bash
GEMINI_API_KEY=... node tools/talk.mjs "Talking with a friend about my last trip abroad" 12
GEMINI_API_KEY=... node tools/talk.mjs "At the café" 8 --native Spanish --review
```

`--native` sets the learner's native language (Russian by default); `--review` adds the written summary the app makes after a session.

## Where to change things

- How the tutor behaves: `app/src/main/assets/prompts/tutor_base.md` (plain English, no code).
- How lessons are prepared: `app/src/main/assets/prompts/topic_preparation.md`.
- The lesson catalog: `app/src/main/assets/lessons.json`.
- Interface texts: `app/src/main/res/values/strings.xml` (English) and `values-ru/strings.xml` (Russian).
- Session logic, car mode, audio: `app/src/main/java/com/flux/englishtutor/`.

## Help wanted

Opinions are as welcome as code: this is one person's taste so far, and it needs other people's. Open an issue if you:

- would change the interface (it is plain on purpose, but it can be better);
- tried it in a real car (which car, which phone, what worked);
- want another target or native language;
- can translate the interface into your language: it is one file and no programming, see [TRANSLATING.md](TRANSLATING.md);
- speak a language other than Russian and tried the tutor with it: did it understand your words and your spoken requests?
- think the tutor talks unnaturally somewhere: paste the exchange;
- have an idea for a lesson or an exercise.

## Credits and licence

This project is built on **[EnglishTutor](https://github.com/mariusg0000/EnglishTutor)** by Marius Gheorghiu (MIT), which provided the live conversation engine, the correction and review pipeline, the level check and the first 28 lessons. Its original description is kept in [docs/UPSTREAM_README.md](docs/UPSTREAM_README.md).

MIT licence, see [LICENSE](LICENSE).
