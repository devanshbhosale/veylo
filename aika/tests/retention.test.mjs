import test from 'node:test';
import assert from 'node:assert/strict';
import vm from 'node:vm';
import { readFile } from 'node:fs/promises';
import { createUI } from '../web/ui.js';

class Element {
  constructor() { this.textContent='';this.value='';this.disabled=false;this.dataset={};this.style={setProperty(){}};this.classList={add(){},remove(){}}; }
  addEventListener() {}
  setAttribute() {}
}

test('UI replaces one caption and expiry/clear remove all current text without a history list', () => {
  const nodes=new Map();const node=id=>{if(!nodes.has(id))nodes.set(id,new Element());return nodes.get(id);};
  const saved={document:globalThis.document,localStorage:globalThis.localStorage,matchMedia:globalThis.matchMedia,setTimeout:globalThis.setTimeout,clearTimeout:globalThis.clearTimeout};
  let expire;const presentation=[];
  try {
    globalThis.document={getElementById:node,documentElement:{dataset:{}},querySelector:()=>({})};
    globalThis.localStorage={getItem:()=>null};globalThis.matchMedia=()=>({matches:false});
    globalThis.setTimeout=callback=>{expire=callback;return 1;};globalThis.clearTimeout=()=>{};
    const ui=createUI({onPresentationChange:patch=>presentation.push(patch)});
    ui.addCaption({english:'Old delivery',marathi:'जुनी कॉमेंट्री.'});
    ui.addCaption({english:'Current delivery',marathi:'सध्याची कॉमेंट्री.'});
    assert.equal(node('english-caption').textContent,'Current delivery');
    assert.equal(node('marathi-caption').textContent,'सध्याची कॉमेंट्री.');
    assert.equal(nodes.has('caption-history'),false);
    assert.equal(nodes.has('export-button'),false);
    expire();
    assert.equal(presentation.at(-1).caption,null);
    assert.notEqual(node('english-caption').textContent,'Current delivery');
  } finally { for(const [key,value] of Object.entries(saved)){if(value===undefined)delete globalThis[key];else globalThis[key]=value;} }
});

test('Stop releases the session and clears its displayed caption', async () => {
  const source=await readFile(new URL('../web/main.js',import.meta.url),'utf8');
  let cleared=0;const context=vm.createContext({ui:{clearCaptions(){cleared++;},setConnection(){},setAudioLevel(){},setBusy(){},setStatus(){}},cleanup(){},syncVideoState(){},window:{},});
  vm.runInContext(`let epoch=1,session={id:1},voiceUtterance=null;${source.slice(source.indexOf('function stop('),source.indexOf('async function preparedDemo('))}stop();globalThis.result={epoch,session,voiceUtterance};`,context);
  assert.equal(cleared,1);
  assert.equal(context.result.session,null);assert.equal(context.result.voiceUtterance,null);
});
