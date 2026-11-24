import { existsSync, mkdirSync, readdirSync, readFileSync, writeFileSync, openSync, closeSync, realpathSync } from 'node:fs';
import { resolve, join, sep } from 'node:path';
import { homedir } from 'node:os';
import { fileURLToPath } from 'node:url';
import { spawn, spawnSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { createServer } from 'node:net';

// Only the workspace's previously-created disposable AVD and owned ADB server.
// No phone selection, SDK downloads, user AVD changes, or provider generation.
const root=resolve(fileURLToPath(new URL('..',import.meta.url)));
const work=join(root,'build','ui-polish'),attempt=join(work,'run-'+Date.now());
const avdHome=join(root,'build','emulator','avd'),avd=join(avdHome,'aika-smoke.avd');
if(!existsSync(avd)||!realpathSync(avd).startsWith(realpathSync(root)+sep))throw Error('Workspace test AVD is unavailable; no user AVD was selected.');
const sdk=process.env.ANDROID_SDK_ROOT||process.env.ANDROID_HOME||join(homedir(),'AppData/Local/Android/Sdk');
const jdk=process.env.JAVA_HOME||'C:/Program Files/Android/Android Studio/jbr';
const exe=process.platform==='win32'?'.exe':'',adb=join(sdk,'platform-tools','adb'+exe);
const adbPort='5051',emulatorPort='5590',serial='emulator-'+emulatorPort;
const env={...process.env,ANDROID_SDK_HOME:work,ANDROID_AVD_HOME:avdHome,ANDROID_USER_HOME:join(work,'android-home'),ANDROID_EMULATOR_HOME:join(work,'emulator-home'),ANDROID_ADB_SERVER_PORT:adbPort,ADB_SERVER_SOCKET:'tcp:'+adbPort};
mkdirSync(attempt,{recursive:true});mkdirSync(env.ANDROID_USER_HOME,{recursive:true});mkdirSync(env.ANDROID_EMULATOR_HOME,{recursive:true});
const summary={startedAt:new Date().toISOString(),serial,adbPort,avd,attempt,checks:[],screenshots:[],providerGenerationCalled:false};
const wait=ms=>new Promise(resolve=>setTimeout(resolve,ms));
function run(command,args,timeout=30000){const r=spawnSync(command,args,{env,encoding:'utf8',windowsHide:true,timeout,maxBuffer:6*1024*1024});if(r.status!==0)throw Error((r.error?.message||'Command failed')+'\n'+r.stdout+r.stderr);return r.stdout;}
function device(args,timeout){return run(adb,['-P',adbPort,'-s',serial,...args],timeout);}
const java=(tool,args)=>run(join(jdk,'bin',tool+exe),args,45000);
let emulator,adbServer;
try{
  const sort=(a,b)=>a.localeCompare(b,undefined,{numeric:true});
  const tools=join(sdk,'build-tools',readdirSync(join(sdk,'build-tools')).sort(sort).at(-1));
  const platform=readdirSync(join(sdk,'platforms')).filter(p=>existsSync(join(sdk,'platforms',p,'android.jar'))).sort(sort).at(-1),android=join(sdk,'platforms',platform,'android.jar');
  const classes=join(attempt,'classes'),dex=join(attempt,'dex');mkdirSync(classes);mkdirSync(dex);
  java('javac',['-encoding','UTF-8','--release','8','-classpath',android,'-d',classes,join(root,'tests','smoke','VeyloUiInstrumentation.java')]);
  const classFiles=readdirSync(join(classes,'dev/aika/match/smoke')).filter(n=>n.startsWith('VeyloUiInstrumentation')&&n.endsWith('.class')).map(n=>join(classes,'dev/aika/match/smoke',n));
  java('java',['-cp',join(tools,'lib/d8.jar'),'com.android.tools.r8.D8','--lib',android,'--min-api','29','--output',dex,...classFiles]);
  const manifest=join(attempt,'AndroidManifest.xml');
  writeFileSync(manifest,'<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="dev.aika.match.smoke"><uses-sdk android:minSdkVersion="29" android:targetSdkVersion="35"/><application android:label="Veylo UI check"/><instrumentation android:name="dev.aika.match.smoke.VeyloUiInstrumentation" android:targetPackage="dev.aika.match" android:functionalTest="true"/></manifest>');
  const unsigned=join(attempt,'unsigned.apk'),aligned=join(attempt,'aligned.apk'),testApk=join(attempt,'smoke.apk');
  run(join(tools,'aapt2'+exe),['link','--manifest',manifest,'-I',android,'-o',unsigned,'--min-sdk-version','29','--target-sdk-version','35']);
  java('jar',['uf',unsigned,'-C',dex,'classes.dex']);run(join(tools,'zipalign'+exe),['-f','4',unsigned,aligned]);
  java('java',['-jar',join(tools,'lib/apksigner.jar'),'sign','--ks',join(root,'build/debug.keystore'),'--ks-pass','pass:android','--key-pass','pass:android','--out',testApk,aligned]);
  summary.checks.push({name:'UI instrumentation compilation and signing',passed:true});
  const apk=join(root,'build','aika-android-debug.apk');
  summary.apk={path:apk,sha256:createHash('sha256').update(readFileSync(apk)).digest('hex')};
  const accel=run(join(sdk,'emulator','emulator-check'+exe),['accel']);summary.checks.push({name:'hardware acceleration',passed:true,evidence:accel.trim()});
  for(const port of[Number(adbPort),Number(emulatorPort),Number(emulatorPort)+1]){const server=createServer();await new Promise((resolve,reject)=>server.once('error',reject).listen(port,'127.0.0.1',resolve));await new Promise(resolve=>server.close(resolve));}
  const adbLog=openSync(join(attempt,'adb.log'),'w');adbServer=spawn(adb,['-L','tcp:'+adbPort,'server','nodaemon'],{env,windowsHide:true,stdio:['ignore',adbLog,adbLog]});closeSync(adbLog);
  const emuLog=openSync(join(attempt,'emulator.log'),'w');emulator=spawn(join(sdk,'emulator','emulator'+exe),['-avd','aika-smoke','-port',emulatorPort,'-no-window','-no-snapshot','-no-boot-anim','-gpu','swiftshader','-accel','on','-no-metrics'],{env,windowsHide:true,stdio:['ignore',emuLog,emuLog]});closeSync(emuLog);
  console.log('UI check compiled. Starting owned '+serial+'; boot is bounded to120 seconds.');
  let booted=false;const deadline=Date.now()+120000;
  while(Date.now()<deadline){if(emulator.exitCode!==null||adbServer.exitCode!==null)throw Error('Owned Android helper exited before boot.');try{if(device(['shell','getprop','sys.boot_completed'],5000).trim()==='1'){booted=true;break;}}catch{}await wait(2000);}
  if(!booted)throw Error('The disposable Android image did not finish booting.');
  summary.checks.push({name:'isolated Android boot',passed:true});console.log('Android booted. Installing the built app and UI check.');
  device(['install','-r',apk],60000);device(['install','-r',testApk],45000);
  summary.apk.installedVersion=device(['shell','dumpsys','package','dev.aika.match']).match(/versionName=([^\s]+)/)?.[1];
  device(['shell','pm','grant','dev.aika.match','android.permission.RECORD_AUDIO']);device(['shell','pm','grant','dev.aika.match','android.permission.POST_NOTIFICATIONS']);device(['shell','appops','set','dev.aika.match','SYSTEM_ALERT_WINDOW','allow']);device(['logcat','-c']);
  console.log('Running provider-free Veylo home, access, Settings and bound-session Stop checks.');
  let result='';
  try{result=device(['shell','am','instrument','-w','dev.aika.match.smoke/dev.aika.match.smoke.VeyloUiInstrumentation'],90000);writeFileSync(join(attempt,'instrumentation.txt'),result);console.log(result.trim());}
  catch(error){result=error.message;writeFileSync(join(attempt,'instrumentation.txt'),result);throw error;}
  finally{
    try{const logs=device(['logcat','-d','-v','threadtime'],10000);writeFileSync(join(attempt,'logcat.txt'),logs);summary.appFatalException=/FATAL EXCEPTION:[\s\S]{0,300}Process: dev\.aika\.match(?:,|\s)/.test(logs);}catch{}
    for(const name of['veylo-home-portrait','veylo-settings','veylo-home-landscape','veylo-failure']){
      // Only export evidence this invocation reports writing; older files cannot pass.
      if(!result.includes(name))continue;
      const output=spawnSync(adb,['-P',adbPort,'-s',serial,'exec-out','run-as','dev.aika.match','cat','files/'+name+'.png'],{env,windowsHide:true,timeout:10000,maxBuffer:4*1024*1024});
      if(output.status!==0||output.stdout?.subarray(0,8).toString('hex')!=='89504e470d0a1a0a')continue;
      const path=join(attempt,name+'.png');writeFileSync(path,output.stdout);summary.screenshots.push({name,path,sha256:createHash('sha256').update(output.stdout).digest('hex')});
    }
    summary.stages=result.split('\n').filter(line=>/^VEYLO_|^INSTRUMENTATION_RESULT|^INSTRUMENTATION_CODE/.test(line));
  }
  if(!result.includes('VEYLO_UI_PASS')||result.includes('VEYLO_UI_FAIL')||summary.appFatalException)throw Error('Veylo UI smoke did not pass; read its saved stages.');
  summary.checks.push({name:'home, saved controls, Settings, cancelled access, sample and bound Stop',passed:true});
  summary.checks.push({name:'actual portrait/settings/landscape screenshots',passed:['veylo-home-portrait','veylo-settings','veylo-home-landscape'].every(name=>summary.screenshots.some(s=>s.name===name))});
  summary.allPassed=summary.checks.every(c=>c.passed);
  if(!summary.allPassed)throw Error('Expected UI screenshot evidence could not be exported.');
}catch(error){summary.error=error.message;summary.allPassed=false;console.error(error.message);process.exitCode=1;}
finally{
  if(emulator?.pid){try{device(['emu','kill'],5000);}catch{}if(emulator.exitCode===null)await Promise.race([new Promise(resolve=>emulator.once('exit',resolve)),wait(5000)]);if(emulator.exitCode===null){if(process.platform==='win32')spawnSync('taskkill',['/PID',String(emulator.pid),'/T','/F'],{windowsHide:true});else emulator.kill();}}
  if(adbServer?.pid&&adbServer.exitCode===null)adbServer.kill();
  summary.finishedAt=new Date().toISOString();summary.limits='Only the owned Android emulator was used. No physical touch, live provider output, phone audibility, process-kill persistence or cross-app capture acceptance is claimed. Screens are actual UI captures; overlay display composition must be verified on the phone.';
  writeFileSync(join(attempt,'summary.json'),JSON.stringify(summary,null,2)+'\n');writeFileSync(join(work,'summary.json'),JSON.stringify(summary,null,2)+'\n');console.log('UI evidence: '+join(attempt,'summary.json'));
}
