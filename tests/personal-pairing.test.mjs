import test from 'node:test';
import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import {pair} from '../scripts/nexa-browser/pair.mjs';

test('a forged pairing offer is rejected before confirmation',async()=>{
  const original=globalThis.fetch;
  let confirmed=false;
  globalThis.fetch=async()=>Response.json({id:'bad',publicKey:'junk'});
  try{
    await assert.rejects(pair('brave',()=>{confirmed=true;}));
    assert.equal(confirmed,false);
  }finally{globalThis.fetch=original;}
});
test('background worker has no permanent access to web pages or password field',()=>{
  const read=name=>readFileSync(new URL('../scripts/nexa-browser/'+name,import.meta.url),'utf8');
  const mf=JSON.parse(read('manifest.json'));
  assert.equal(mf.background.type,'module');
  assert.deepEqual(mf.host_permissions,['http://127.0.0.1/*']);
  assert.deepEqual(mf.optional_host_permissions,['https://www.youtube.com/*','https://*/*']);
  assert.ok(!mf.permissions.includes('tabs'));
  assert.doesNotMatch(read('panel.html'),/<input/i);
  assert.doesNotMatch(read('worker.js'),/storage\.sync|storage\.local/);
});
