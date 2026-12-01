import { readFile, writeFile, mkdir } from 'node:fs/promises';
import { fileURLToPath } from 'node:url';
import { LiveSession } from '../web/live.js';
import { createLiveTokenHandler } from '../api/live-token.js';

// Explicit authored-fixture check, not a phone playback or native-speaker acceptance test.
if (!process.argv.includes('--live')) { console.log('Dry run. Add --live for one <=18-second free-project client protocol check.'); process.exit(0); }
process.loadEnvFile(fileURLToPath(new URL('../.env.local', import.meta.url)));
if(process.env.GEMINI_FREE_TIER_CONFIRMED!=='true')throw Error('A confirmed free-tier project is required.');
const production=process.argv.includes('--production');
const env={...process.env,LIVE_TRANSLATE_ENABLED:'true',LIVE_DEMO_CODE:production?process.env.LIVE_DEMO_CODE:'client-check-memory-only'};
const handler=createLiveTokenHandler({env});
const report={at:new Date().toISOString(),kind:'authored-fixture-client-protocol',endpoint:production?'https://aika-marathi.vercel.app':'local handler',platform:'Node with simulated audio sink',ready:false,scheduledPcmBytes:0,transcript:'',maximumScheduledSeconds:0,passed:false};
const start=performance.now();
class Sink {
  constructor(){this.started=performance.now();this.destination={};}
  get currentTime(){return (performance.now()-this.started)/1000;}
  resume(){return Promise.resolve();}
  close(){return Promise.resolve();}
  createBuffer(_channels,count,rate){const samples=new Float32Array(count);return{duration:count/rate,getChannelData:()=>samples};}
  createGain(){return{gain:{value:1},connect(){},disconnect(){}};}
  createBufferSource(){let timer;const context=this;return{connect(){},disconnect(){},stop(){clearTimeout(timer);},start(at){report.scheduledPcmBytes+=this.buffer.duration*24000*2;if(!report.firstAudioMs)report.firstAudioMs=Math.round(performance.now()-start);report.maximumScheduledSeconds=Math.max(report.maximumScheduledSeconds,at+this.buffer.duration-context.currentTime);timer=setTimeout(()=>this.onended?.(),Math.max(0,(at+this.buffer.duration-context.currentTime)*1000));}};}
}
const fetchImpl=async(_route,options)=>{
  if(production)return fetch('https://aika-marathi.vercel.app/api/live-token',options);
  let status=200,body;const headers={};
  await handler({method:'POST',headers:{'content-type':'application/json'},body:options.body},{set statusCode(value){status=value;},get statusCode(){return status;},setHeader(key,value){headers[key]=value;},end(value){body=value;}});
  return new Response(body,{status,headers});
};
const client=new LiveSession({language:'mr',demoCode:env.LIVE_DEMO_CODE,fetchImpl,AudioContextImpl:Sink,
  onReady(){report.ready=true;report.readyMs=Math.round(performance.now()-start);},onTranscript(caption){report.transcript=caption.translatedText;},onFailure(error){report.error=error.message;}});
const sleep=ms=>new Promise(resolve=>setTimeout(resolve,ms));
try{
  await client.connect();
  const wav=await readFile(new URL('../web/assets/sample-4.wav',import.meta.url));let data,rate,channels;
  for(let at=12;at+8<wav.length;){const size=wav.readUInt32LE(at+4);const kind=wav.toString('ascii',at,at+4);if(kind==='fmt '){if(wav.readUInt16LE(at+8)!==1||wav.readUInt16LE(at+22)!==16)throw Error('Expected PCM16 fixture');channels=wav.readUInt16LE(at+10);rate=wav.readUInt32LE(at+12);}if(kind==='data')data=wav.subarray(at+8,at+8+size);at+=8+size+(size%2);}
  if(!data||!rate||!channels)throw Error('Invalid fixture');
  const samples=new Float32Array(data.length/(channels*2));for(let index=0;index<samples.length;index++)for(let channel=0;channel<channels;channel++)samples[index]+=data.readInt16LE((index*channels+channel)*2)/(32768*channels);
  for(let offset=0;offset<samples.length&&!client.closed;offset+=Math.round(rate/10)){client.sendPcm(samples.slice(offset,offset+Math.round(rate/10)),rate);await sleep(100);}
  for(let i=0;i<12&&!client.closed;i++){client.sendPcm(new Float32Array(1600),16000);await sleep(100);}
  client.endInput();const until=start+18000;while(performance.now()<until&&!client.closed)await sleep(100);
  report.passed=report.ready&&report.scheduledPcmBytes>0&&Boolean(report.transcript)&&!report.error;
}catch(error){report.error=error.message;}
finally{await client.close();}
report.elapsedMs=Math.round(performance.now()-start);
await mkdir(new URL('../../test-results/',import.meta.url),{recursive:true});
await writeFile(new URL(production?'../../test-results/live-client-production.json':'../../test-results/live-client-check.json',import.meta.url),JSON.stringify(report,null,2)+'\n');
console.log(JSON.stringify(report,null,2));if(!report.passed)process.exitCode=1;
