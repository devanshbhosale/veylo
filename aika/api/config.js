import { requireMethod, sendError, sendJson } from '../server-common.js';
import { LIVE_LANGUAGES, LIVE_TRANSLATION_MODEL, liveTranslationConfigured } from '../live-config.js';

export function createConfigHandler({ env = process.env } = {}) {
  return function config(req, res) {
    try {
      requireMethod(req, res, 'GET');
      sendJson(res, 200, {
        liveTranslation: {
          enabled: liveTranslationConfigured(env),
          model: LIVE_TRANSLATION_MODEL,
          requiresDemoCode: true,
          languages: LIVE_LANGUAGES,
          inputSampleRate: 16000,
          outputSampleRate: 24000,
        },
      });
    } catch (error) { sendError(res, error); }
  };
}

export default createConfigHandler();
