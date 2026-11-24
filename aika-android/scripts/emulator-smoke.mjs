import { existsSync, mkdirSync, readdirSync, readFileSync, writeFileSync, openSync, closeSync, rmSync } from 'node:fs';
import { resolve, join } from 'node:path';
import { homedir } from 'node:os';
import { fileURLToPath } from 'node:url';
import { spawn, spawnSync } from 'node:child_process';
import { createHash } from 'node:crypto';

// Uses only a disposable workspace AVD and a dedicated ADB server. Never selects
// a USB device, existing emulator or existing user AVD.
const root = resolve(fileURLToPath(new URL('..', import.meta.url)));
const work = join(root, 'build', 'emulator');
const volumeOnly = process.argv.includes('--volume-only');
const screenshotNames = ['captions-minimal', 'controller-open', 'captions-landscape', 'island-capture-self-test', 'volume-setup', 'volume-controller-portrait', 'volume-controller-landscape', 'island-failure'];
const sdk = process.env.ANDROID_SDK_ROOT || process.env.ANDROID_HOME || join(homedir(), 'AppData/Local/Android/Sdk');
const jdk = process.env.JAVA_HOME || 'C:/Program Files/Android/Android Studio/jbr';
const exe = process.platform === 'win32' ? '.exe' : '';
const adb = join(sdk, 'platform-tools', 'adb' + exe);
const emulator = join(sdk, 'emulator', 'emulator' + exe);
const avdHome = join(work, 'avd');
const avd = join(avdHome, 'aika-smoke.avd');
const adbPort = '5049', emulatorPort = '5588', serial = 'emulator-' + emulatorPort;
const env = { ...process.env, ANDROID_SDK_HOME: work, ANDROID_AVD_HOME: avdHome, ANDROID_USER_HOME: join(work, 'android-home'), ANDROID_EMULATOR_HOME: join(work, 'emulator-home'), ANDROID_ADB_SERVER_PORT: adbPort, ADB_SERVER_SOCKET: 'tcp:' + adbPort };
mkdirSync(work, { recursive: true });
for (const name of screenshotNames) rmSync(join(work, name + '.png'), { force: true });
function run(command, args, timeout = 30000) {
  const result = spawnSync(command, args, { env, encoding: 'utf8', windowsHide: true, timeout, maxBuffer: 6 * 1024 * 1024 });
  if (result.status !== 0) throw Error([command, ...args].join(' ') + '\n' + (result.error?.message || '') + result.stdout + result.stderr);
  return result.stdout;
}
function device(args, timeout) { return run(adb, ['-P', adbPort, '-s', serial, ...args], timeout); }
const wait = ms => new Promise(resolve => setTimeout(resolve, ms));
let emu, adbServer;
const summary = { serial, adbPort, avd, mode: volumeOnly ? 'volume-only' : 'full', startedAt: new Date().toISOString(), checks: [] };
writeFileSync(join(work, 'instrumentation.txt'), 'NOT RUN: this attempt has not reached instrumentation.\n');
writeFileSync(join(work, 'logcat.txt'), 'NOT CAPTURED: this attempt has not reached instrumentation.\n');
try {
  const acceleration = run(join(sdk, 'emulator', 'emulator-check' + exe), ['accel']);
  writeFileSync(join(work, 'acceleration.txt'), acceleration);
  summary.checks.push({ name: 'hardware acceleration', passed: true, evidence: acceleration.trim() });
  const image = join(sdk, 'system-images', 'android-37.0', 'google_apis_playstore', 'x86_64');
  if (!existsSync(join(image, 'system.img'))) throw Error('The installed Android 37 image is missing; no SDK download was attempted.');
  const apk = join(root, 'build', 'aika-android-debug.apk');
  if (!existsSync(apk)) throw Error('Build the app first with node aika-android/build.mjs.');
  summary.apk = { path: apk, sha256: createHash('sha256').update(readFileSync(apk)).digest('hex') };
  // Refuse a port collision instead of attaching to somebody else's ADB server.
  const { createServer } = await import('node:net');
  for (const port of [Number(adbPort), Number(emulatorPort), Number(emulatorPort) + 1]) {
    const server = createServer();
    await new Promise((resolve, reject) => server.once('error', reject).listen(port, '127.0.0.1', resolve));
    await new Promise(resolve => server.close(resolve));
  }
  mkdirSync(avd, { recursive: true });
  mkdirSync(env.ANDROID_USER_HOME, { recursive: true });
  mkdirSync(env.ANDROID_EMULATOR_HOME, { recursive: true });
  mkdirSync(join(work, '.android'), { recursive: true });
  writeFileSync(join(avdHome, 'aika-smoke.ini'), `avd.ini.encoding=UTF-8\npath=${avd}\ntarget=android-37\n`);
  writeFileSync(join(avd, 'config.ini'), [
    'AvdId=aika-smoke', 'avd.ini.encoding=UTF-8', 'abi.type=x86_64', 'hw.cpu.arch=x86_64', 'hw.cpu.ncore=2',
    'hw.ramSize=2048', 'hw.lcd.width=720', 'hw.lcd.height=1280', 'hw.lcd.density=320', 'hw.gpu.enabled=yes',
    'hw.gpu.mode=swiftshader', 'hw.keyboard=yes', 'hw.audioInput=yes', 'hw.audioOutput=yes',
    'disk.dataPartition.size=2G', 'showDeviceFrame=no', 'fastboot.forceColdBoot=yes',
    'PlayStore.enabled=true', 'tag.id=google_apis_playstore', 'tag.display=Google Play',
    `image.sysdir.1=${image.replaceAll('\\', '/')}/`,
  ].join('\n') + '\n');
  const adbLog = openSync(join(work, 'adb-server.log'), 'w');
  adbServer = spawn(adb, ['-L', 'tcp:' + adbPort, 'server', 'nodaemon'], { env, windowsHide: true, stdio: ['ignore', adbLog, adbLog] });
  closeSync(adbLog);
  const emuLog = openSync(join(work, 'emulator.log'), 'w');
  emu = spawn(emulator, ['-avd', 'aika-smoke', '-port', emulatorPort, '-no-window', '-no-snapshot', '-no-boot-anim', '-gpu', 'swiftshader', '-accel', 'on', '-no-metrics'], { env, windowsHide: true, stdio: ['ignore', emuLog, emuLog] });
  closeSync(emuLog);
  writeFileSync(join(work, 'owned-pids.json'), JSON.stringify({ adb: adbServer.pid, emulator: emu.pid }, null, 2));
  console.log(`Started isolated ${serial}; waiting up to 120 seconds for boot.`);
  let booted = false;
  const deadline = Date.now() + 120000;
  while (Date.now() < deadline) {
    if (emu.exitCode !== null) throw Error('Emulator exited before boot. See build/emulator/emulator.log.');
    if (adbServer.exitCode !== null) throw Error('Dedicated ADB server exited. See build/emulator/adb-server.log.');
    try { if (device(['shell', 'getprop', 'sys.boot_completed'], 5000).trim() === '1') { booted = true; break; } } catch {}
    await wait(2000);
  }
  if (!booted) throw Error('Emulator did not finish booting within 120 seconds.');
  summary.checks.push({ name: 'isolated Android boot', passed: true, evidence: device(['shell', 'getprop', 'ro.build.version.release']).trim() });
  console.log('Android booted; installing the app and native instrumentation smoke.');
  device(['install', '-r', apk], 60000);
  summary.apk.installedVersion = device(['shell', 'dumpsys', 'package', 'dev.aika.match']).match(/versionName=([^\s]+)/)?.[1] || 'unknown';
  device(['shell', 'pm', 'grant', 'dev.aika.match', 'android.permission.RECORD_AUDIO']);
  device(['shell', 'pm', 'grant', 'dev.aika.match', 'android.permission.POST_NOTIFICATIONS']);
  device(['shell', 'appops', 'set', 'dev.aika.match', 'SYSTEM_ALERT_WINDOW', 'allow']);
  const sort = (a, b) => a.localeCompare(b, undefined, { numeric: true });
  const tools = join(sdk, 'build-tools', readdirSync(join(sdk, 'build-tools')).sort(sort).at(-1));
  const platform = readdirSync(join(sdk, 'platforms')).filter(name => existsSync(join(sdk, 'platforms', name, 'android.jar'))).sort(sort).at(-1);
  const android = join(sdk, 'platforms', platform, 'android.jar');
  const classes = join(work, 'test-classes'), dex = join(work, 'test-dex');
  mkdirSync(classes, { recursive: true }); mkdirSync(dex, { recursive: true });
  const java = (tool, args) => run(join(jdk, 'bin', tool + exe), args, 45000);
  java('javac', ['-encoding', 'UTF-8', '--release', '8', '-classpath', android, '-d', classes, join(root, 'tests/smoke/SmokeInstrumentation.java')]);
  const smokeClassDirectory = join(classes, 'dev/aika/match/smoke');
  const smokeClasses = readdirSync(smokeClassDirectory).filter(name => name.startsWith('SmokeInstrumentation') && name.endsWith('.class')).map(name => join(smokeClassDirectory, name));
  java('java', ['-cp', join(tools, 'lib/d8.jar'), 'com.android.tools.r8.D8', '--lib', android, '--min-api', '29', '--output', dex, ...smokeClasses]);
  const unsigned = join(work, 'smoke-unsigned.apk'), aligned = join(work, 'smoke-aligned.apk'), testApk = join(work, 'smoke.apk');
  run(join(tools, 'aapt2' + exe), ['link', '--manifest', join(root, 'tests/smoke/AndroidManifest.xml'), '-I', android, '-o', unsigned, '--min-sdk-version', '29', '--target-sdk-version', '35']);
  java('jar', ['uf', unsigned, '-C', dex, 'classes.dex']);
  run(join(tools, 'zipalign' + exe), ['-f', '4', unsigned, aligned]);
  java('java', ['-jar', join(tools, 'lib/apksigner.jar'), 'sign', '--ks', join(root, 'build/debug.keystore'), '--ks-pass', 'pass:android', '--key-pass', 'pass:android', '--out', testApk, aligned]);
  device(['install', '-r', testApk], 45000);
  device(['logcat', '-c']);
  const screenshotOrigin = '/sdcard/Android/data/dev.aika.match/files/';
  // Remove only this harness's fixed evidence files, so reused AVD storage cannot
  // supply screenshots from a different APK or failed earlier invocation.
  device(['shell', 'rm', '-f', ...screenshotNames.map(name => screenshotOrigin + name + '.png')]);
  let result, logs = '';
  console.log(`Running native ${volumeOnly ? 'volume-slider' : 'island/capture'} checks; instrumentation is bounded to 90 seconds.`);
  try {
    result = device(['shell', 'am', 'instrument', '-w', ...(volumeOnly ? ['-e', 'volumeOnly', 'true'] : []), 'dev.aika.match.smoke/dev.aika.match.smoke.SmokeInstrumentation'], 90000);
    writeFileSync(join(work, 'instrumentation.txt'), result);
    console.log(result.trim());
  } catch (error) {
    // spawnSync includes any sendStatus output accumulated before a timeout.
    writeFileSync(join(work, 'instrumentation.txt'), error.message + '\n');
    throw error;
  } finally {
    // Preserve failures too: stage markers and the last UI screenshot are most
    // useful when instrumentation stops before returning its final bundle.
    try { logs = device(['logcat', '-d', '-v', 'threadtime'], 10000); writeFileSync(join(work, 'logcat.txt'), logs); }
    catch (error) { writeFileSync(join(work, 'logcat.txt'), 'CAPTURE FAILED: ' + error.message + '\n'); }
    summary.screenshots = [];
    for (const name of screenshotNames) {
      const target = join(work, name + '.png');
      try {
        device(['pull', screenshotOrigin + name + '.png', target], 10000);
        const bytes = readFileSync(target);
        if (bytes.subarray(0, 8).toString('hex') !== '89504e470d0a1a0a') throw Error('Not a PNG');
        summary.screenshots.push({ name, path: target, sha256: createHash('sha256').update(bytes).digest('hex') });
      } catch { /* A stage not reached must not be represented as a screenshot pass. */ }
    }
    summary.instrumentationStages = logs.split('\n').filter(line => /AikaSmoke.*AIKA_/.test(line));
  }
  if (result.includes('INSTRUMENTATION_ABORTED')) throw Error('Android aborted instrumentation after partial checks; the native run did not complete.');
  if (!result.includes('AIKA_SMOKE_PASS')) throw Error('Native instrumentation did not pass.');
  if (!result.includes('AIKA_OVERLAY_PASS')) throw Error('Native island expand/collapse/details checks did not pass.');
  if (volumeOnly && !result.includes('AIKA_VOLUME_PASS')) throw Error('Native translation-volume checks did not pass.');
  if (/FATAL EXCEPTION:[\s\S]{0,300}Process: dev\.aika\.match(?:,|\s)/.test(logs)) throw Error('Aika fatal exception found in logcat.');
  summary.checks.push({ name: 'launch, prepared overlay and Stop', passed: true, evidence: result.trim() });
  summary.checks.push({ name: volumeOnly ? 'volume controller open/close and portrait/landscape' : 'subtitle controller open/close, details and landscape', passed: true, evidence: result.split('\n').filter(line => /AIKA_OVERLAY_PASS/.test(line)).join('\n') });
  const expectedScreenshots = volumeOnly ? ['volume-setup', 'volume-controller-portrait', 'volume-controller-landscape'] : ['captions-minimal', 'controller-open', 'captions-landscape'];
  summary.checks.push({ name: volumeOnly ? 'setup screenshot and portrait/landscape native controller View renders' : 'minimal, controller and landscape native screenshots', passed: expectedScreenshots.every(name => summary.screenshots.some(image => image.name === name)), evidence: summary.screenshots.map(image => image.path).join('\n') });
  if(volumeOnly) summary.checks.push({ name: 'native slider actions, service gain state, persistence and system-volume invariants', passed: result.includes('AIKA_VOLUME_PASS'), evidence: result.split('\n').filter(line => /AIKA_VOLUME_/.test(line)).join('\n') });
  else summary.checks.push({ name: 'own-sample playback capture and Stop', passed: result.includes('AIKA_CAPTURE_PASS'), evidence: result.split('\n').filter(line => /AIKA_CAPTURE_/.test(line)).join('\n') });
  summary.checks.push({ name: 'app fatal exceptions', passed: true, evidence: 'No Aika FATAL EXCEPTION in captured logcat.' });
  summary.limits = volumeOnly ? 'Native SeekBar accessibility progress actions and service/preference state were exercised inside the app process. Setup uses a screen capture; controller images draw its actual native View, because UiAutomation display screenshots omitted overlay windows. Overlay display composition, physical touch, audible gain, original-media isolation, player touch-through, YouTube capture and network translation remain unverified. Isolated Android emulator only; prepared preview made no provider calls. Capture self-test deliberately skipped in volume-only mode.' : 'Native view callbacks were exercised inside the app process; physical touch and player touch-through remain unverified. Isolated Android emulator only. The own-sample self-test calls no providers. Real-device playback capture, YouTube, Marathi output and network translation were not exercised.';
} catch (error) {
  summary.error = error.message;
  summary.limits = 'This attempt did not complete the requested runtime checks. Read checks and error; older successful runs do not establish acceptance for this APK.';
  console.error(error.message);
  process.exitCode = 1;
} finally {
  // Both handles were created by this invocation. Never issue an unscoped adb kill-server.
  if (emu?.pid) {
    try { device(['emu', 'kill'], 5000); } catch {}
    if (emu.exitCode === null) await Promise.race([new Promise(resolve => emu.once('exit', resolve)), wait(5000)]);
    if (emu.exitCode === null && process.platform === 'win32') spawnSync('taskkill', ['/PID', String(emu.pid), '/T', '/F'], { windowsHide: true });
    else if (emu.exitCode === null) emu.kill();
  }
  if (adbServer?.pid && adbServer.exitCode === null) adbServer.kill();
  summary.finishedAt = new Date().toISOString();
  writeFileSync(join(work, 'summary.json'), JSON.stringify(summary, null, 2) + '\n');
}
