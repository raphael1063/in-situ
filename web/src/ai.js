// Firebase AI Logic for the desk app.
//  - Guide writing (before fieldwork): ONLY_IN_CLOUD, the cloud model looks at reference photos.
//  - Recheck of one field photo (after fieldwork): PREFER_ON_DEVICE (Gemini Nano in desktop Chrome first, cloud if
//    Chrome can't run it) when the site allowed cloud checks, ONLY_ON_DEVICE when it didn't.
// Prompts are the same text as the Android app (check/PhotoChecker.kt Prompts, check/GuideWriter.kt).
import { initializeApp } from 'firebase/app';
import { initializeAppCheck, ReCaptchaEnterpriseProvider } from 'firebase/app-check';
import { getAI, getGenerativeModel, GoogleAIBackend, InferenceMode } from 'firebase/ai';

export const CLOUD_MODEL = 'gemini-3.5-flash-lite';

const env = import.meta.env;
const app = initializeApp({
  apiKey: env.VITE_FB_API_KEY,
  authDomain: env.VITE_FB_AUTH_DOMAIN,
  projectId: env.VITE_FB_PROJECT_ID,
  appId: env.VITE_FB_APP_ID,
  messagingSenderId: env.VITE_FB_MESSAGING_SENDER_ID,
});
// App Check is enforced for AI Logic. Local development uses a registered debug token; hosted builds use reCAPTCHA
// Enterprise (score key restricted to the hosting domains).
if (env.VITE_APPCHECK_DEBUG_TOKEN) self.FIREBASE_APPCHECK_DEBUG_TOKEN = env.VITE_APPCHECK_DEBUG_TOKEN;
initializeAppCheck(app, {
  provider: new ReCaptchaEnterpriseProvider(env.VITE_RECAPTCHA_SITE_KEY || 'debug-only'),
  isTokenAutoRefreshEnabled: true,
});
const ai = getAI(app, { backend: new GoogleAIBackend() });

export const Prompts = {
  STRICT: 'Important: only report what you can actually see in this photo. If no find is clearly visible, say none. ' +
    'If no scale is clearly visible, say false. Do not assume something is present because it is typical for this site.',
  CHECK: 'Check this archaeology photo before it is saved. Answer with only a JSON object: {"find_present": true or false ' +
    '(is any archaeological find, artifact or human bone visible?), "main_find": short string naming the main find, or "none", ' +
    '"scale_visible": true or false (is any measuring scale, ruler, scale bar or ranging rod visible?), "object_cut_off": true or false ' +
    '(is any find cut off by the image edge?)}.',
};

export function guidePrompt(label, sentence, nFind, nEmpty) {
  const imgs = nEmpty > 0
    ? `Images 1 to ${nFind} show ${label} finds as they appear at this site. Images ${nFind + 1} to ${nFind + nEmpty} are from the same site with no find in the frame.`
    : `All images show ${label} finds as they appear at this site.`;
  return 'You are preparing a field guide for a small on-device vision model that will check new record photos at one ' +
    `archaeological excavation site, offline. ${imgs} The recorder describes the finds as: "${sentence}" (the model also gets ` +
    'that sentence separately).\n\nWrite a plain English appearance description of 6 to 12 short lines: what these finds look like ' +
    'in photos at this site (colour, shape, size cues, surface, how they lie in the soil or on a background, how a partly ' +
    'covered, dirty or partly visible find looks), what they are commonly confused with at this site and how to tell them apart, ' +
    'and what scales are used. Add one careful line about photos with no find that does not describe an empty frame in a way ' +
    'that would make a small, dirty, partly buried or edge-of-frame find look like nothing. Describe only what you can see in ' +
    'these photos. Describe appearance only: do not write instructions about how to answer, and do not use braces, brackets, ' +
    'the word json, or the words true and false.';
}

const banned = /[{}[\]]|\bjson\b|\btrue\b|\bfalse\b|\banswer\b|\brespond|\boutput\b|\bformat\b/i;
export const validGuide = (t) => t.split('\n').filter((l) => l.trim()).length >= 4 && !banned.test(t);
const cleanGuide = (t) => t.split('\n').map((l) => l.trim().replace(/^[-*•]\s*/, '').replace(/^\*+|\*+$/g, '').trim())
  .filter((l) => l && !l.startsWith('#')).join('\n');

/** Same structure as GuideType.context on the phone. */
export const guideContext = (t) => t.userSentence ? `${t.appearance}\n\nWhat the user says about this site: ${t.userSentence}` : t.appearance;

/** Resize a File/Blob to a JPEG base64 part (1024 px long side, like the phone). */
export async function imagePart(blob, longSide = 1024) {
  const bmp = await createImageBitmap(blob);
  const s = Math.min(1, longSide / Math.max(bmp.width, bmp.height));
  const c = new OffscreenCanvas(Math.round(bmp.width * s), Math.round(bmp.height * s));
  c.getContext('2d').drawImage(bmp, 0, 0, c.width, c.height);
  const out = await c.convertToBlob({ type: 'image/jpeg', quality: 0.9 });
  const b64 = await new Promise((r) => { const f = new FileReader(); f.onload = () => r(f.result.split(',')[1]); f.readAsDataURL(out); });
  return { inlineData: { mimeType: 'image/jpeg', data: b64 } };
}

/** Cloud only, after the user confirmed sending the reference photos. One retry when the draft breaks the rules. */
export async function writeGuide(findFiles, emptyFiles, label, sentence) {
  const model = getGenerativeModel(ai, { mode: InferenceMode.ONLY_IN_CLOUD, inCloudParams: { model: CLOUD_MODEL } });
  const parts = [];
  for (const f of [...findFiles, ...emptyFiles]) parts.push(await imagePart(f));
  const t0 = performance.now();
  let text = '';
  for (let attempt = 1; attempt <= 2; attempt++) {
    const r = await model.generateContent([...parts, guidePrompt(label, sentence, findFiles.length, emptyFiles.length)]);
    text = cleanGuide(r.response.text());
    if (validGuide(text)) return { text, ms: Math.round(performance.now() - t0), attempts: attempt };
  }
  throw new Error('The cloud draft broke the guide rules twice: ' + text.slice(0, 160));
}

/** Chrome's built-in model status for image + text input (null when the Prompt API is missing). */
export async function chromeModelStatus() {
  if (!('LanguageModel' in self)) return null;
  try {
    return await self.LanguageModel.availability({ expectedInputs: [{ type: 'text', languages: ['en'] }, { type: 'image' }] });
  } catch (e) { return 'error: ' + e.message; }
}

/**
 * Re-run the photo check on this computer. Consent on → PREFER_ON_DEVICE (Nano in Chrome first, cloud otherwise);
 * consent off → ONLY_ON_DEVICE (nothing leaves the computer; fails if Chrome has no on-device model).
 * The guide context goes into the prompt text, so on-device and cloud see exactly the same input.
 */
export async function recheck(blob, context, cloudAllowed) {
  const model = getGenerativeModel(ai, {
    mode: cloudAllowed ? InferenceMode.PREFER_ON_DEVICE : InferenceMode.ONLY_ON_DEVICE,
    inCloudParams: { model: CLOUD_MODEL, generationConfig: { maxOutputTokens: 256 } },
  });
  const t0 = performance.now();
  const prompt = (context ? `Background about this site:\n${context}\n\n${Prompts.STRICT}\n\n` : '') + Prompts.CHECK;
  const r = await model.generateContent([await imagePart(blob), prompt]);
  const text = r.response.text();
  const m = text.slice(text.indexOf('{'), text.lastIndexOf('}') + 1);
  let json = null; try { json = JSON.parse(m); } catch { /* unreadable */ }
  return { text, json, source: r.response.inferenceSource ?? 'unknown', ms: Math.round(performance.now() - t0) };
}
