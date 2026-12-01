import { existsSync, readdirSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { resolve } from 'node:path';
import { spawnSync } from 'node:child_process';

// Updates only the demo toggle/code. Existing provider credentials and billing settings are untouched.
const root=fileURLToPath(new URL('..',import.meta.url));
process.loadEnvFile(resolve(root,'.env.local'));
if(process.env.GEMINI_FREE_TIER_CONFIRMED!=='true'||process.env.LIVE_TRANSLATE_ENABLED!=='true'
  ||!/^[\x21-\x7e]{12,128}$/.test(process.env.LIVE_DEMO_CODE||''))throw Error('Configure a confirmed free-tier live demo locally first.');
const cache=resolve(root,'../.cache/npm/_npx');
const cli=readdirSync(cache).map(name=>resolve(cache,name,'node_modules/vercel/dist/vc.js')).find(existsSync);
if(!cli)throw Error('The existing Vercel CLI cache is unavailable.');
for(const name of ['LIVE_DEMO_CODE','LIVE_TRANSLATE_ENABLED']){
  const result=spawnSync(process.execPath,[cli,'env','add',name,'--environment','production','--sensitive','--force','--yes'],{
    cwd:root,input:process.env[name]+'\n',encoding:'utf8',windowsHide:true,timeout:30000,maxBuffer:1024*1024,
    env:{...process.env,VERCEL_TELEMETRY_DISABLED:'1'},
  });
  if(result.status!==0)throw Error('Vercel could not update '+name+'; secret-bearing CLI output was withheld.');
  console.log('Configured '+name+'.');
}
