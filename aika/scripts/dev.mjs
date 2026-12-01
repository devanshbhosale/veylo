import { createServer } from 'node:http';
import { readFile, stat } from 'node:fs/promises';
import { resolve, sep } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';

const root = fileURLToPath(new URL('..', import.meta.url));
try { process.loadEnvFile(resolve(root, '.env.local')); } catch (error) { if (error.code !== 'ENOENT') throw error; }
const types = { '.html': 'text/html; charset=utf-8', '.js': 'text/javascript; charset=utf-8', '.css': 'text/css; charset=utf-8', '.wav': 'audio/wav', '.woff2': 'font/woff2', '.txt': 'text/plain; charset=utf-8' };

function launch(port, serviceRoot, staticRoot) {
  const server = createServer(async (request, response) => {
    try {
      const url = new URL(request.url, `http://127.0.0.1:${port}`);
      if (url.pathname.startsWith('/api/')) {
        const route = url.pathname.slice(5);
        if (!/^(config|live-token)$/.test(route)) { response.writeHead(404); response.end('Not found'); return; }
        const module = await import(pathToFileURL(resolve(serviceRoot, 'api', `${route}.js`)).href);
        await module.default(request, response);
        return;
      }
      if (!staticRoot || !['GET', 'HEAD'].includes(request.method)) { response.writeHead(404); response.end('Not found'); return; }
      const relative = decodeURIComponent(url.pathname === '/' ? '/index.html' : url.pathname);
      const file = resolve(staticRoot, `.${relative}`);
      if (!file.startsWith(staticRoot + sep)) { response.writeHead(403); response.end('Forbidden'); return; }
      const info = await stat(file);
      if (!info.isFile()) { response.writeHead(404); response.end('Not found'); return; }
      const extension = file.slice(file.lastIndexOf('.'));
      response.writeHead(200, { 'Content-Type': types[extension] || 'application/octet-stream', 'Cache-Control': 'no-store', 'X-Content-Type-Options': 'nosniff' });
      response.end(request.method === 'HEAD' ? undefined : await readFile(file));
    } catch (error) {
      if (!response.headersSent) response.writeHead(error.code === 'ENOENT' || error.code === 'ERR_MODULE_NOT_FOUND' ? 404 : 500, { 'Content-Type': 'application/json' });
      response.end(JSON.stringify({ error: { code: 'LOCAL_SERVER_ERROR', message: 'Local service could not complete this request.' } }));
      console.error(error.message);
    }
  });
  server.listen(port, '127.0.0.1', () => console.log(`${staticRoot ? 'Aika' : 'Voice service'}: http://127.0.0.1:${port}`));
  return server;
}
const servers = [];
servers.push(launch(5173, root, resolve(root, 'web')));
for (const signal of ['SIGINT', 'SIGTERM']) process.once(signal, () => { servers.forEach((server) => server.close()); });
