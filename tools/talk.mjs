// Пробный разговор с репетитором без телефона.
//
// Что делает: берёт те же инструкции, что и приложение (app/src/main/assets/prompts), готовит
// сценарий занятия так же, как приложение, подключается к Gemini Live и ведёт разговор текстом.
// За ученика отвечает текстовая модель, играющая врача с уровнем B1. Слова репетитора берутся из
// расшифровки его голоса, то есть это та же модель и тот же голосовой режим, что в телефоне.
//
// Ключ Gemini: переменная GEMINI_API_KEY или файл C:\Android\gemini-key.txt (одна строка).
// Ключ никуда не печатается и в проект не попадает.
//
// Запуск:  node tools/talk.mjs "Free conversation about everyday life, work, hobbies and plans" 12
//          node tools/talk.mjs --check        (только проверить, что сервер принимает настройку)
//          node tools/talk.mjs "At the café" 8 --native Spanish --review
//             --native <язык по-английски>  родной язык ученика (по умолчанию Russian)
//             --review                      в конце составить письменную сводку, как это делает приложение

import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..')
const assets = path.join(root, 'app', 'src', 'main', 'assets', 'prompts')
const KEY_FILES = ['C:\\Android\\gemini-key.txt', 'C:\\Android\\API key.txt']
const KEY_FILE = KEY_FILES.find((f) => fs.existsSync(f)) || KEY_FILES[0]

const key = (process.env.GEMINI_API_KEY || (fs.existsSync(KEY_FILE) ? fs.readFileSync(KEY_FILE, 'utf8') : '')).replace(/^\uFEFF/, '').trim()
if (!key) {
  console.error(`Нет ключа: задай GEMINI_API_KEY или положи ключ в ${KEY_FILE}`)
  process.exit(2)
}

const args = process.argv.slice(2)
const checkOnly = args.includes('--check')
const opt = (name, fallback) => {
  const i = args.indexOf(name)
  return i >= 0 ? args[i + 1] : fallback
}
// Ключи без значения; после остальных ключей следующий аргумент — их значение.
const FLAGS = new Set(['--check', '--review', '--translate', '--no-hints'])
const positional = args.filter((a, i) => !a.startsWith('--') && !(i > 0 && args[i - 1].startsWith('--') && !FLAGS.has(args[i - 1])))
const topic = positional[0] || 'Free conversation about everyday life, work, hobbies and plans'
const turns = Number(positional[1] || 12)
const LIVE_MODEL = opt('--model', 'gemini-3.8-live')
const TEXT_MODEL = opt('--text-model', 'gemini-3.5-flash-lite')
const LEVEL = opt('--level', 'B1')
const PAUSE_MS = Number(opt('--pause', 2000))
const HINTS = !args.includes('--no-hints')
const PERSONA = opt('--persona', 'friend')
// Родной язык ученика, по-английски и с заглавной буквы: Spanish, Portuguese…
const NATIVE = ((n) => n.charAt(0).toUpperCase() + n.slice(1))((opt('--native', 'Russian') || 'Russian').trim())
// Те же коды языков, что в приложении (live/LiveProtocol.kt, languageCodeOf).
const LANGUAGE_CODES = {
  russian: 'ru-RU', ukrainian: 'uk-UA', belarusian: 'be-BY', romanian: 'ro-RO', german: 'de-DE', french: 'fr-FR',
  spanish: 'es-ES', portuguese: 'pt-BR', italian: 'it-IT', polish: 'pl-PL', turkish: 'tr-TR', dutch: 'nl-NL',
  czech: 'cs-CZ', slovak: 'sk-SK', hungarian: 'hu-HU', bulgarian: 'bg-BG', serbian: 'sr-RS', croatian: 'hr-HR',
  greek: 'el-GR', swedish: 'sv-SE', norwegian: 'nb-NO', danish: 'da-DK', finnish: 'fi-FI', lithuanian: 'lt-LT',
  latvian: 'lv-LV', estonian: 'et-EE', kazakh: 'kk-KZ', uzbek: 'uz-UZ', azerbaijani: 'az-AZ', georgian: 'ka-GE',
  armenian: 'hy-AM', hebrew: 'he-IL', arabic: 'ar-EG', persian: 'fa-IR', hindi: 'hi-IN', bengali: 'bn-BD',
  urdu: 'ur-PK', tamil: 'ta-IN', telugu: 'te-IN', marathi: 'mr-IN', indonesian: 'id-ID', malay: 'ms-MY',
  filipino: 'fil-PH', vietnamese: 'vi-VN', thai: 'th-TH', chinese: 'zh-CN', japanese: 'ja-JP', korean: 'ko-KR',
}
// --hint-code xx-XX: проверить, принимает ли сервер этот код языка.
const NATIVE_CODE = opt('--hint-code', '') || LANGUAGE_CODES[NATIVE.toLowerCase()] || null

const PERSONAS = {
  friend: 'You are like a warm, funny close friend: relaxed, curious about the learner\'s life, quick to joke and to laugh, honestly surprised or delighted by what they say. You use casual spoken English, contractions and now and then a handy idiom, and you tease gently. You never lecture and never sound like a textbook.',
  strict: 'You are a demanding but fair coach: brisk, precise, with high standards. You keep small talk to a minimum, push the learner to say full, accurate sentences, and praise only when it is earned, in a word or two. Dry humour is fine; flattery is not. You correct more than other tutors: you may use a spoken correction in every second learner turn, small mistakes such as articles and endings count, and you expect the corrected sentence to be repeated properly.',
  playful: 'You are playful, charming and lightly flirtatious: witty, teasing, generous with cheeky compliments when a sentence comes out well, and mock-scandalised by mistakes. Keep it light-hearted and tasteful: never explicit, never vulgar, and the English practice always comes first.',
  calm: 'You are calm, gentle and very patient: you speak unhurriedly, reassure the learner, and encourage every attempt.',
}
const PROFILE = opt('--profile', 'Nothing is known about the learner yet.')

// Выдуманный ученик: факты нужны только для того, чтобы ответы были связными.
const WHO = {
  Russian: `You are Andrei, 40, a doctor at a city clinic in Russia.
Invented facts for consistency: about twenty patients a day, mostly men over fifty; two operating days a week; a wife and a
nine-year-old daughter; you like skiing and cooking; you were at a congress in Milan last spring; you drive forty minutes to work.`,
  Spanish: `You are Carlos, 41, a civil engineer in Valencia, Spain.
Invented facts for consistency: you build bridges and roads for a regional company; a wife and two sons, seven and eleven; you
like cycling and paella on Sundays; you were at a trade fair in Munich last autumn; you drive half an hour to work.`,
  Portuguese: `You are Mariana, 36, an accountant in São Paulo, Brazil.
Invented facts for consistency: you work for a small logistics firm; a husband and a five-year-old daughter; you like running
and baking; you visited Lisbon last year; you take the metro fifty minutes to work.`,
}[NATIVE] || `You are Sam, 38, an office worker whose native language is ${NATIVE}; make up a consistent ordinary life.`
const LEARNER = `You play a learner of English in a voice lesson. ${WHO}
Your English is level ${LEVEL}: short simple sentences, a typical ${NATIVE} speaker's mistakes now and then (articles, tenses,
prepositions). Sometimes you do not know a word and say it in ${NATIVE} inside the English sentence. Sometimes you answer in
just a few words. Now and then you ask the other person a question back. Never be helpful beyond what was asked: answer
only the question, the way a tired person after work would. Never mention that you are playing a role.
Reply with the learner's next line only, with no quotes and no name.`

const CORRECTION_RULES = {
  "often": "Often. The learner wants to be corrected a lot. In every learner turn that has a mistake, use tool 2 for the single most useful mistake of that turn; small mistakes (articles, prepositions, endings, a dropped am/is/are) count. Conditions b and c do not apply. Keep each correction short, and still answer what the learner said.",
  "normal": "Normal. Take turns between the two tools. The first learner turn of the session that has a mistake gets tool 2. After that, each time a learner turn has a mistake, look at how you handled their previous mistaken turn: if you only recast it, you MUST use tool 2 now; if you used tool 2, recast now. Small mistakes (articles, prepositions, endings, a dropped am/is/are) count, and you pick the most useful mistake of the turn. Conditions b and c do not apply.",
  "rare": "Rare. The learner wants an uninterrupted conversation: follow conditions a, b and c exactly as written."
}

const fill = (template, values) => Object.entries(values).reduce((t, [k, v]) => t.replaceAll(`{{${k}}}`, v), template)
const read = (name) => fs.readFileSync(path.join(assets, name), 'utf8')

const TOPIC_SCHEMA = { type: 'OBJECT', properties: { title: { type: 'STRING' }, instruction: { type: 'STRING' } }, required: ['title', 'instruction'] }
const str = { type: 'STRING' }
const REVIEW_SCHEMA = {
  type: 'OBJECT',
  properties: {
    summary: str,
    objective: str,
    corrections: { type: 'ARRAY', items: { type: 'OBJECT', properties: { original: str, corrected: str, kind: str }, required: ['original', 'corrected', 'kind'] } },
    vocabulary: { type: 'ARRAY', items: { type: 'OBJECT', properties: { english: str, native: str }, required: ['english', 'native'] } },
  },
  required: ['summary', 'objective', 'corrections'],
}

/** json: true — схема сценария занятия; объект — своя схема ответа. */
async function generate(model, prompt, json, attempt = 0) {
  const body = { contents: [{ role: 'user', parts: [{ text: prompt }] }] }
  if (json) {
    body.generationConfig = { responseMimeType: 'application/json', responseSchema: json === true ? TOPIC_SCHEMA : json }
  }
  const res = await fetch(`https://generativelanguage.googleapis.com/v1beta/models/${model}:generateContent`, {
    method: 'POST',
    headers: { 'content-type': 'application/json', 'x-goog-api-key': key },
    body: JSON.stringify(body),
  })
  const data = await res.json()
  if ((res.status === 503 || res.status === 429) && attempt < 4) {
    // Сервер перегружен: подождать и повторить.
    await new Promise((r) => setTimeout(r, 4000 * (attempt + 1)))
    return generate(model, prompt, json, attempt + 1)
  }
  if (!res.ok) throw new Error(`${model}: ${res.status} ${data?.error?.message || ''}`)
  return data.candidates?.[0]?.content?.parts?.map((p) => p.text || '').join('') || ''
}

function setupMessage(systemInstruction) {
  const tool = (name, description, param) => ({
    name,
    description,
    ...(param ? { parameters: { type: 'OBJECT', properties: { [param[0]]: { type: 'STRING', description: param[1] } }, required: [param[0]] } } : {}),
  })
  return {
    setup: {
      model: `models/${LIVE_MODEL}`,
      generationConfig: {
        responseModalities: ['AUDIO'],
        speechConfig: { ...(HINTS ? { languageCode: 'en-US' } : {}), voiceConfig: { prebuiltVoiceConfig: { voiceName: 'Aoede' } } },
      },
      systemInstruction: { parts: [{ text: systemInstruction }] },
      tools: [{
        functionDeclarations: [
          tool('end_session', 'Ends the practice session. Call it only when the learner asked to stop or declined to practise, after you have said your closing words.', ['learner_words', "The learner's own words that asked to stop, copied exactly as they said them, in the language they used; do not translate them."]),
          tool('change_topic', 'Leaves the current lesson so that the learner can choose another lesson or topic.'),
          tool('set_persona', 'Changes your character when the learner asks for a different tutor personality.', ['persona', 'One of: friend, strict, playful, calm.']),
          tool('set_pause', 'Changes how long you wait in silence before you answer.', ['change', 'One of: longer, shorter, or a number of seconds from 1 to 5.']),
          tool('set_translation', "Turns on or off repeating everything you say in the learner's native language. Call it when the learner asks you to translate what you say, or to stop translating.", ['mode', 'One of: on, off.']),
          tool('set_speed', 'Changes how fast your voice is played. Call it when the learner asks you to speak slower or faster.', ['change', 'One of: slower, faster.']),
          tool('set_corrections', 'Changes how often you correct the learner aloud. Call it when the learner asks you to correct them more, to correct every mistake, or to correct them less.', ['change', 'One of: more, less.']),
        ],
      }],
      realtimeInputConfig: { automaticActivityDetection: { endOfSpeechSensitivity: 'END_SENSITIVITY_LOW', silenceDurationMs: PAUSE_MS, startOfSpeechSensitivity: 'START_SENSITIVITY_LOW' } },
      inputAudioTranscription: HINTS ? { languageCodes: ['en-US', ...(NATIVE_CODE ? [NATIVE_CODE] : [])] } : {},
      outputAudioTranscription: {},
      contextWindowCompression: { slidingWindow: {} },
      sessionResumption: {},
    },
  }
}

/** Соединение с Gemini Live: say(text) возвращает реплику репетитора целиком. */
function openLive(systemInstruction) {
  return new Promise((resolve, reject) => {
    const ws = new WebSocket(`wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent?key=${key}`)
    ws.binaryType = 'arraybuffer'
    let waiting = null
    let lastLearner = ''
    let endRefused = false
    let spoken = ''
    let calls = []
    let ready = false
    ws.onopen = () => ws.send(JSON.stringify(setupMessage(systemInstruction)))
    ws.onerror = () => reject(new Error('не удалось подключиться'))
    ws.onclose = (e) => {
      const why = `соединение закрыто: ${e.code} ${e.reason}`
      if (!ready) reject(new Error(why))
      else if (waiting) waiting.reject(new Error(why))
    }
    ws.onmessage = (e) => {
      const msg = JSON.parse(typeof e.data === 'string' ? e.data : Buffer.from(e.data).toString('utf8'))
      if (msg.setupComplete !== undefined) {
        ready = true
        resolve({
          say(text) {
            lastLearner = text
            endRefused = false
            spoken = ''
            calls = []
            return new Promise((res, rej) => {
              waiting = { resolve: res, reject: rej }
              ws.send(JSON.stringify({ realtimeInput: { text } }))
            })
          },
          close: () => ws.close(),
        })
        return
      }
      if (msg.toolCall) {
        for (const call of msg.toolCall.functionCalls || []) {
          calls.push(`${call.name}(${JSON.stringify(call.args || {})})`)
          const said = lastLearner.toLowerCase()
          // Как в приложении (askedToStop): известные слова или цитата репетитора, найденная в словах ученика.
          const wordsOf = (t) => t.toLowerCase().split(/[^\p{L}\p{N}]+/u).filter((w) => w.length >= 2)
          const quoted = wordsOf(String((call.args || {}).learner_words || ''))
          const heard = new Set(wordsOf(said))
          const asked = /\b(stop|enough|finish|bye|goodbye)\b|хватит|стоп|законч/.test(said)
            || (quoted.length > 0 && quoted.filter((w) => heard.has(w)).length * 2 >= quoted.length)
          // Как в приложении: первый вызов без слов просьбы отклоняется, второй подряд принимается.
          if (call.name === 'end_session' && !asked && !endRefused) {
            endRefused = true
            ws.send(JSON.stringify({ toolResponse: { functionResponses: [{ id: call.id, name: call.name, response: { result: 'error: the app did not find a request to stop in what the learner said. If the learner did ask to stop, in English or in their own language, call end_session again with their exact words. Otherwise the session goes on: do not sum up and do not say goodbye. Say in one short line that this part is done, then go straight on: a new round with new situations of the same kind, or the same ones made harder, or free talk on the same topic.' } }] } }))
            calls[calls.length - 1] += ' → ОТКАЗАНО'
            continue
          }
          const result = call.name === 'set_pause'
            ? 'ok. You now wait 3.0 seconds of silence before answering. Tell the learner this in one short line and continue.'
            : call.name === 'set_translation'
              ? ((call.args || {}).mode === 'off'
                ? 'ok. From now on speak only English again. Say so in one short line and continue.'
                : `ok. From now on, in every turn say it in English first, then say the same in ${NATIVE}, in the informal, friendly form of address; keep both short. Start now: repeat your last question in both languages.`)
              : call.name === 'set_corrections'
                ? 'ok. Your correction frequency from now on: ' + CORRECTION_RULES[(call.args || {}).change === 'less' ? 'rare' : 'often'] + ' Tell the learner in one short line how often you will correct them now, and continue.'
              : call.name === 'set_speed'
                ? 'ok. Your voice is now played slower. Say so in one short line, also use shorter sentences, and continue.'
                : 'ok'
          ws.send(JSON.stringify({ toolResponse: { functionResponses: [{ id: call.id, name: call.name, response: { result } }] } }))
        }
      }
      const content = msg.serverContent
      if (!content) return
      if (content.outputTranscription?.text) spoken += content.outputTranscription.text
      if (content.turnComplete && waiting) {
        // После вызова функции сервер может закрыть ход до слов репетитора: подождать его реплику.
        if (!spoken.trim() && calls.length && !calls.waited) {
          calls.waited = true
          setTimeout(() => {
            if (waiting && !spoken.trim()) {
              const d = waiting
              waiting = null
              d.resolve({ text: '(молчит)', calls })
            }
          }, 9000)
          return
        }
        const done = waiting
        waiting = null
        done.resolve({ text: spoken.trim(), calls })
      }
    }
  })
}

const values = { level: LEVEL, native_language: NATIVE }

if (checkOnly) {
  const live = await openLive('You are a test. Say "ok".')
  console.log(`Сервер принял настройку: модель ${LIVE_MODEL}, подсказки о языках ${HINTS ? `включены (en-US${NATIVE_CODE ? ', ' + NATIVE_CODE : ''})` : 'выключены'}, пауза ${PAUSE_MS} мс`)
  live.close()
  process.exit(0)
}

const prepared = JSON.parse(await generate(TEXT_MODEL, fill(read('topic_preparation.md'), { ...values, topic }), true))
console.log(`\n=== Сценарий (${prepared.title}) ===\n${prepared.instruction}\n`)

const system = fill(read('tutor_base.md'), {
  ...values,
  persona: PERSONAS[PERSONA],
  profile: PROFILE,
  topic_instruction: prepared.instruction,
  review_items: 'none yet',
  correction_rate: CORRECTION_RULES[opt('--corrections', 'normal')],
  translation_rule: args.includes('--translate')
    ? `The learner has asked you to translate everything you say. In every turn say it in English first, then say the same in ${NATIVE}, in the informal, friendly form of address, and keep both short. This is the one exception to "respond in English". If the learner asks you to stop translating, call the function set_translation with off.`
    : `If the learner asks you to translate what you say (for example "translate everything you say", or the same request in ${NATIVE}), call the function set_translation with on.`,
  recap: '',
})

const live = await openLive(system)
const dialogue = []
const turnList = []
let tutor = await live.say('Start')
console.log(`=== Разговор (${LIVE_MODEL}, характер ${PERSONA}, родной язык ${NATIVE}) ===`)
console.log(`T: ${tutor.text}`)
dialogue.push(`Tutor: ${tutor.text}`)
// --script "фраза 1|фраза 2|…": ученик говорит заданные фразы по порядку, без второй модели.
const script = opt('--script', '')
const scripted = script ? script.split('|').map((x) => x.trim()) : null
for (let i = 0; i < (scripted ? scripted.length : turns); i++) {
  const line = scripted ? scripted[i] : (await generate(TEXT_MODEL, `${LEARNER}\n\nThe conversation so far:\n${dialogue.join('\n')}\n\nLearner:`, false)).trim().replace(/^Learner:\s*/i, '')
  console.log(`L: ${line}`)
  dialogue.push(`Learner: ${line}`)
  tutor = await live.say(line)
  console.log(`T: ${tutor.text}${tutor.calls.length ? `   [вызов: ${tutor.calls.join(', ')}]` : ''}`)
  dialogue.push(`Tutor: ${tutor.text}`)
  turnList.push({ turn: turnList.length + 1, learner: line, tutor: tutor.text })
}
live.close()

// --review: письменная сводка после занятия, той же инструкцией, что в приложении.
if (args.includes('--review')) {
  const source = JSON.stringify({ lessonId: 'talk', lessonTitle: prepared.title, turns: turnList })
  const review = JSON.parse(await generate(TEXT_MODEL, fill(read('session_review.md'), { ...values, source }), REVIEW_SCHEMA))
  console.log(`\n=== Сводка (язык: ${NATIVE}) ===\n${review.summary}\n\nДальше: ${review.objective}`)
  if (review.vocabulary?.length) console.log(`\nСлова: ${review.vocabulary.map((w) => `${w.english} — ${w.native}`).join('; ')}`)
  if (review.corrections?.length) console.log(`\nОшибки: ${review.corrections.map((c) => `${c.original} → ${c.corrected}`).join('; ')}`)
}
