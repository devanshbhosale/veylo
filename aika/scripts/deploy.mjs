import { existsSync, readdirSync } from 'node:fs';
import { resolve, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';
import { spawnSync } from 'node:child_process';

const root = fileURLToPath(new URL('..', import.meta.url));
const cache = resolve(root, '../.cache/npm');
const candidates = existsSync(resolve(cache, '_npx')) ? readdirSync(resolve(cache, '_npx')).map((name) => resolve(cache, '_npx', name, 'node_modules/vercel/dist/vc.js')) : [];
const cli = candidates.find(existsSync);
const npx = resolve(dirname(process.execPath), 'node_modules/npm/bin/npx-cli.js');
const prefix = cli ? [cli] : [npx, '--cache', cache, '--yes', 'vercel@65.9.0'];

function run(args, cwd) {
  const result = spawnSync(process.execPath, [...prefix, ...args], {
    cwd, encoding: 'utf8', maxBuffer: 8 * 1024 * 1024,
    env: { ...process.env, VERCEL_TELEMETRY_DISABLED: '1', NO_UPDATE_NOTIFIER: '1' },
  });
  if (result.stdout) process.stdout.write(result.stdout);
  if (result.stderr) process.stderr.write(result.stderr);
  if (result.status !== 0) throw new Error('Vercel deployment command failed.');
  return `${result.stdout}\n${result.stderr}`;
}
function link(name, cwd) {
  if (!existsSync(resolve(cwd, '.vercel/project.json'))) run(['link', '--yes', '--project', name], cwd);
}
function deploy(cwd) {
  const output = run(['deploy', '--prod', '--yes'], cwd);
  const alias = output.match(/Aliased:\s*(https:\/\/[^\s\u001b]+)/);
  const urls = output.match(/https:\/\/[a-z0-9.-]+\.vercel\.app/gi);
  if (!alias && !urls?.length) throw new Error('Deployment returned no Vercel URL. Check its status before retrying.');
  return alias?.[1] || urls.at(-1);
}

link('aika-marathi', root);
console.log(await deploy(root));
