export class HttpError extends Error {
  constructor(status, code, message) {
    super(message);
    this.status = status;
    this.code = code;
  }
}

export function sendJson(res, status, value) {
  res.statusCode = status;
  res.setHeader('Content-Type', 'application/json; charset=utf-8');
  res.setHeader('Cache-Control', 'no-store');
  res.end(JSON.stringify(value));
}

export function sendError(res, error) {
  if (res.destroyed || res.writableEnded) return;
  if (res.headersSent) { res.destroy(); return; }
  const timeout = error?.name === 'TimeoutError' || error?.name === 'AbortError';
  const safe = error instanceof HttpError ? error : timeout
    ? new HttpError(504, 'UPSTREAM_TIMEOUT', 'The cloud service took too long. Try this segment again shortly.')
    : new HttpError(502, 'UPSTREAM_UNAVAILABLE', 'The cloud service is unavailable. Try again shortly.');
  sendJson(res, safe.status, { error: { code: safe.code, message: safe.message } });
}

export function requireMethod(req, res, method) {
  if (req.method === method) return;
  res.setHeader('Allow', method);
  throw new HttpError(405, 'METHOD_NOT_ALLOWED', `Use ${method} for this endpoint.`);
}

export async function readJson(req, limit = 16 * 1024) {
  const contentType = req.headers?.['content-type'] ?? '';
  if (!/^application\/json(?:\s*;|$)/i.test(contentType)) {
    throw new HttpError(415, 'JSON_REQUIRED', 'Send a JSON request with Content-Type application/json.');
  }
  const declaredSize = Number(req.headers?.['content-length']);
  if (declaredSize > limit) throw new HttpError(413, 'REQUEST_TOO_LARGE', 'Keep the request below 16 KB.');
  let raw;
  if (req.body !== undefined) {
    try {
      raw = typeof req.body === 'string' || Buffer.isBuffer(req.body)
        ? req.body : JSON.stringify(req.body);
    } catch {
      throw new HttpError(400, 'INVALID_JSON', 'Send a valid JSON object.');
    }
  } else {
    const chunks = [];
    let size = 0;
    for await (const chunk of req) {
      const bytes = Buffer.from(chunk);
      size += bytes.length;
      if (size > limit) throw new HttpError(413, 'REQUEST_TOO_LARGE', 'Keep the request below 16 KB.');
      chunks.push(bytes);
    }
    raw = Buffer.concat(chunks);
  }
  if (Buffer.byteLength(raw ?? '') > limit) throw new HttpError(413, 'REQUEST_TOO_LARGE', 'Keep the request below 16 KB.');
  let body;
  try { body = JSON.parse(String(raw)); } catch {
    throw new HttpError(400, 'INVALID_JSON', 'Send a valid JSON object.');
  }
  if (!body || Array.isArray(body) || typeof body !== 'object') {
    throw new HttpError(400, 'INVALID_JSON', 'Send a valid JSON object.');
  }
  return body;
}

export function optionalSecret(value) {
  if (value === undefined || value === null || value === '') return '';
  if (typeof value !== 'string' || !/^[\x21-\x7e]{1,512}$/.test(value.trim())) {
    throw new HttpError(400, 'INVALID_KEY', 'Provide a valid API key without whitespace.');
  }
  return value.trim();
}

export async function readBounded(response, maxBytes = 8 * 1024 * 1024) {
  if (Number(response.headers.get('content-length')) > maxBytes) {
    await response.body?.cancel();
    throw new HttpError(502, 'UPSTREAM_TOO_LARGE', 'The provider response exceeded the allowed size.');
  }
  const chunks = [];
  let total = 0;
  if (!response.body) throw new HttpError(502, 'EMPTY_AUDIO', 'The provider returned an empty response.');
  const reader = response.body.getReader();
  try {
    while (true) {
      const { value, done } = await reader.read();
      if (done) break;
      total += value.byteLength;
      if (total > maxBytes) {
        await reader.cancel();
        throw new HttpError(502, 'UPSTREAM_TOO_LARGE', 'The provider response exceeded the allowed size.');
      }
      chunks.push(Buffer.from(value));
    }
  } finally { reader.releaseLock(); }
  if (!total) throw new HttpError(502, 'EMPTY_AUDIO', 'The provider returned an empty response.');
  return Buffer.concat(chunks, total);
}
