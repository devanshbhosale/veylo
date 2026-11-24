import { existsSync, mkdirSync, readdirSync, rmSync, copyFileSync, writeFileSync } from 'node:fs';
import { resolve, dirname, join, delimiter } from 'node:path';
import { homedir } from 'node:os';
import { fileURLToPath } from 'node:url';
import { spawnSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { readFileSync } from 'node:fs';

const root=fileURLToPath(new URL('.',import.meta.url));
const sdk=process.env.ANDROID_SDK_ROOT||process.env.ANDROID_HOME||join(homedir(),'AppData/Local/Android/Sdk');
const jdk=process.env.JAVA_HOME||'C:/Program Files/Android/Android Studio/jbr';
const suffix=process.platform==='win32'?'.exe':'';
const versionSort=(a,b)=>a.localeCompare(b,undefined,{numeric:true});
const platform=readdirSync(join(sdk,'platforms')).filter(name=>existsSync(join(sdk,'platforms',name,'android.jar'))).sort(versionSort).at(-1);
const buildTools=readdirSync(join(sdk,'build-tools')).sort(versionSort).at(-1);
const tools=join(sdk,'build-tools',buildTools);
const android=join(sdk,'platforms',platform,'android.jar');
const build=resolve(root,'build');mkdirSync(build,{recursive:true});
for(const folder of ['classes','dex']){
  const target=resolve(build,folder);
  if(dirname(target)!==build)throw Error('Build target escaped its workspace');
  rmSync(target,{recursive:true,force:true});mkdirSync(target,{recursive:true});
}
function run(command,args){const result=spawnSync(command,args,{encoding:'utf8',maxBuffer:4*1024*1024});if(result.status!==0)throw Error(result.stderr||result.stdout||`${command} failed`);if(result.stderr)process.stderr.write(result.stderr);return result.stdout;}
function java(tool,args){return run(join(jdk,'bin',tool+suffix),args);}
const dependencies=JSON.parse(readFileSync(join(root,'dependencies.json'),'utf8'));
const dependencyFiles=[];mkdirSync(join(build,'dependencies'),{recursive:true});
for(const dependency of dependencies){
  const target=join(build,'dependencies',dependency.file);
  if(!existsSync(target)){
    const response=await fetch(dependency.url,{signal:AbortSignal.timeout(15000)});
    if(!response.ok)throw Error('Dependency download failed: '+dependency.name);
    const bytes=Buffer.from(await response.arrayBuffer());
    if(bytes.length>1024*1024)throw Error('Dependency exceeded bound');
    writeFileSync(target,bytes);
  }
  if(createHash('sha256').update(readFileSync(target)).digest('hex')!==dependency.sha256)throw Error('Dependency hash mismatch: '+dependency.name);
  dependencyFiles.push(target);
}
const classpath=[android,...dependencyFiles].join(delimiter);
const sources=readdirSync(join(root,'src/dev/aika/match')).filter(name=>name.endsWith('.java')).map(name=>join(root,'src/dev/aika/match',name));
java('javac',['-encoding','UTF-8','--release','8','-classpath',classpath,'-d',join(build,'classes'),...sources]);
mkdirSync(join(build,'test-classes'),{recursive:true});
const testNames=readdirSync(join(root,'tests')).filter(name=>name.endsWith('Test.java'));
java('javac',['-encoding','UTF-8','--release','8','-classpath',join(build,'classes'),'-d',join(build,'test-classes'),...testNames.map(name=>join(root,'tests',name))]);
for(const testName of testNames)console.log(java('java',['-ea','-cp',join(build,'classes')+delimiter+join(build,'test-classes'),'dev.aika.match.'+testName.replace('.java','')]).trim());
const classes=readdirSync(join(build,'classes/dev/aika/match')).filter(name=>name.endsWith('.class')).map(name=>join(build,'classes/dev/aika/match',name));
java('java',['-cp',join(tools,'lib/d8.jar'),'com.android.tools.r8.D8','--lib',android,'--min-api','29','--output',join(build,'dex'),...classes,...dependencyFiles]);
mkdirSync(join(build,'assets'),{recursive:true});copyFileSync(resolve(root,'../aika/web/assets/sample-commentary.wav'),join(build,'assets/capture-self-test.wav'));
run(join(tools,'aapt2'+suffix),['compile','--dir',join(root,'res'),'-o',join(build,'resources.zip')]);
run(join(tools,'aapt2'+suffix),['link','--manifest',join(root,'AndroidManifest.xml'),'-I',android,join(build,'resources.zip'),'-A',join(build,'assets'),'-0','wav','-o',join(build,'unsigned.apk'),'--min-sdk-version','29','--target-sdk-version','35','--version-code','10','--version-name','0.8.0']);
java('jar',['uf',join(build,'unsigned.apk'),'-C',join(build,'dex'),'classes.dex']);
run(join(tools,'zipalign'+suffix),['-f','-p','4',join(build,'unsigned.apk'),join(build,'aligned.apk')]);
const key=join(build,'debug.keystore');
// Standard disposable Android debug identity, never a release signing key.
if(!existsSync(key))java('keytool',['-genkeypair','-keystore',key,'-storepass','android','-keypass','android','-alias','androiddebugkey','-dname','CN=Android Debug,O=Android,C=US','-keyalg','RSA','-keysize','2048','-validity','3650','-noprompt']);
const apk=join(build,'aika-android-debug.apk');
java('java',['-jar',join(tools,'lib/apksigner.jar'),'sign','--ks',key,'--ks-pass','pass:android','--key-pass','pass:android','--ks-key-alias','androiddebugkey','--out',apk,join(build,'aligned.apk')]);
const verification=java('java',['-jar',join(tools,'lib/apksigner.jar'),'verify','--verbose',apk]);
const target=resolve(root,'../aika/web/downloads');mkdirSync(target,{recursive:true});copyFileSync(apk,join(target,'aika-android-debug.apk'));
const hash=createHash('sha256').update(readFileSync(apk)).digest('hex');writeFileSync(join(target,'aika-android-debug.apk.sha256'),`${hash}  aika-android-debug.apk\n`);
for(const name of ['veylo-android-0.8.0-debug.apk','veylo-android-debug.apk']){
  copyFileSync(apk,join(target,name));writeFileSync(join(target,name+'.sha256'),`${hash}  ${name}\n`);
}
writeFileSync(join(build,'verification.txt'),verification+'\n'+run(join(tools,'aapt2'+suffix),['dump','badging',apk]));
console.log(`Built and signature-verified ${apk}\nSHA256 ${hash}`);
