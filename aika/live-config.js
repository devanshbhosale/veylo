export const LIVE_TRANSLATION_MODEL = 'gemini-3.5-live-translate-preview';
export const LIVE_WEBSOCKET_URL = 'wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContentConstrained';
export const LIVE_LANGUAGES = Object.freeze([
  Object.freeze({ code: 'mr', locale: 'mr-IN', label: 'Marathi', nativeName: 'मराठी', direction: 'ltr' }),
  Object.freeze({ code: 'hi', locale: 'hi-IN', label: 'Hindi', nativeName: 'हिन्दी', direction: 'ltr' }),
  Object.freeze({ code: 'ta', locale: 'ta-IN', label: 'Tamil', nativeName: 'தமிழ்', direction: 'ltr' }),
]);

export function liveTranslationConfigured(env = process.env) {
  return env.LIVE_TRANSLATE_ENABLED === 'true' && env.GEMINI_FREE_TIER_CONFIRMED === 'true'
    && Boolean(env.GEMINI_API_KEY?.trim()) && typeof env.LIVE_DEMO_CODE === 'string'
    && /^[\x21-\x7e]{12,128}$/.test(env.LIVE_DEMO_CODE);
}

export function liveSetup(language) {
  if (!LIVE_LANGUAGES.some(item => item.code === language)) throw new TypeError('Unsupported target language');
  return {
    model: `models/${LIVE_TRANSLATION_MODEL}`,
    generationConfig: { responseModalities: ['AUDIO'], translationConfig: { targetLanguageCode: language, echoTargetLanguage: false } },
    inputAudioTranscription: {},
    outputAudioTranscription: {},
  };
}
