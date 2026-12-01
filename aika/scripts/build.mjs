import { cp, mkdir, readdir, rm } from 'node:fs/promises';
import { resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { spawnSync } from 'node:child_process';

const root = fileURLToPath(new URL('..', import.meta.url));
// Rebuild generated output so removed web assets cannot ship from an earlier build.
await rm(resolve(root, 'dist'), { recursive: true, force: true });
await mkdir(resolve(root, 'dist'), { recursive: true });
await cp(resolve(root, 'web'), resolve(root, 'dist'), { recursive: true });
for (const name of await readdir(resolve(root, 'web'))) {
  if (name.endsWith('.js')) {
    const check = spawnSync(process.execPath, ['--check', resolve(root, 'web', name)], { encoding: 'utf8' });
    if (check.status !== 0) throw new Error(check.stderr);
  }
}
console.log('Built static web app. API services remain separate Vercel functions.');
