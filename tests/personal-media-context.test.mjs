import test from 'node:test';
import assert from 'node:assert/strict';
import {createMediaContext} from '../scripts/nexa-browser/media-context.mjs';
const tab={id:1,windowId:2,documentId:'doc',url:'https://www.youtube.com/results?search_query=%E2%80%9C%C4%90%C6%B0%E1%BB%9Dng%20v%E1%BB%81%E2%80%9D'};
const query='“Đường về”';const rows=[{id:'aaaaaaaaaaa',title:'Tập 12',channel:'Một'},{id:'bbbbbbbbbbb',title:'Tập 1',channel:'Hai'}];
test('search receipt is not a verified list; query and display order stay exact and local',()=>{
 const ctx=createMediaContext();ctx.search(tab,query);assert.equal(ctx.list(tab),undefined);
 ctx.verify(tab,rows);const list=ctx.list(tab);assert.equal(list.query,query);assert.deepEqual(list.rows,rows);
 list.rows.reverse();assert.deepEqual(ctx.list(tab).rows,rows);
});
test('list TTL, document, URL, order and invalidation reject old context',()=>{
 let time=1;const ctx=createMediaContext({now:()=>time,ttlMs:10});ctx.search(tab,query);ctx.verify(tab,rows);
 assert.equal(ctx.list({...tab,documentId:'other'}),undefined);assert.equal(ctx.list(tab),undefined);
 ctx.search(tab,query);ctx.verify(tab,rows);assert.equal(ctx.list(tab,rows.toReversed()),undefined);
 ctx.search(tab,query);ctx.verify(tab,rows);time=11;assert.equal(ctx.list(tab),undefined);
 ctx.search(tab,query);ctx.verify(tab,rows);ctx.invalidateTab(1);assert.equal(ctx.list(tab),undefined);
});
test('known current media is identity bound and never fabricates a result or URL',()=>{
 const ctx=createMediaContext();const video={...tab,url:'https://www.youtube.com/watch?v=aaaaaaaaaaa',documentId:'watch'};
 ctx.playing(video,'aaaaaaaaaaa');assert.equal(ctx.current(video).videoId,'aaaaaaaaaaa');assert.equal(ctx.list(video),undefined);
 assert.equal(ctx.current({...video,documentId:'new'}),undefined);assert.equal(ctx.known(),undefined);
});
test('contexts are bounded, isolated by owner instance and expire without another observation',()=>{
 let time=0;const a=createMediaContext({now:()=>time,ttlMs:10,maxContexts:1}),b=createMediaContext();
 a.search(tab,query);a.verify(tab,rows);assert.equal(b.list(tab),undefined);
 a.search({...tab,id:2},query);assert.equal(a.list(tab),undefined);
 const video={...tab,url:'https://www.youtube.com/watch?v=aaaaaaaaaaa'};a.playing(video,'aaaaaaaaaaa');time=10;assert.equal(a.known(),undefined);
});
