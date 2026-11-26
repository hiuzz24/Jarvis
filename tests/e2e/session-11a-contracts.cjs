const assert=require('node:assert/strict');const {pathToFileURL}=require('node:url');const path=require('node:path');
(async()=>{
 const root=path.resolve(__dirname,'../../jarvis-web/src/app/core/models');
 const {assistantPhase}=await import(pathToFileURL(path.join(root,'assistant-phase.ts')));
 const base={visible:true,connected:true,listening:false,thinking:false,waitingApproval:false,executing:false,playbackStarted:false,cancelled:false,failed:false,partial:false,completed:false};
 for(const [flag,phase] of Object.entries({listening:'LISTENING',thinking:'THINKING',waitingApproval:'WAITING_APPROVAL',executing:'EXECUTING',playbackStarted:'SPEAKING',cancelled:'CANCELLED',failed:'ERROR',partial:'PARTIAL_SUCCESS',completed:'COMPLETION'}))assert.equal(assistantPhase({...base,[flag]:true}),phase);
 assert.equal(assistantPhase({...base,visible:false,waitingApproval:true}),'HIDDEN');assert.equal(assistantPhase({...base,connected:false,listening:true}),'OFFLINE');assert.equal(assistantPhase({...base,waitingApproval:true,executing:true}),'WAITING_APPROVAL');assert.equal(assistantPhase(base),'IDLE');
 const {searchPresentation}=await import(pathToFileURL(path.join(root,'search-presentation.ts')));
 const url='https://www.youtube.com/watch?v=abcdefghijk';const text='1. Video ('+url+')\nKeep this unique explanation.';const turn={reply:null,toolResult:text};
 assert.equal(searchPresentation(text,turn,null,null),'Keep this unique explanation.');assert.equal(turn.toolResult,text);
 assert.equal(searchPresentation('A unique sentence with '+url,turn,null,null),'A unique sentence with '+url);
 assert.equal(searchPresentation('1. Local (file:///secret)',{reply:null,toolResult:''},null,null),'1. Local (file:///secret)');
 console.log('ASSISTANT_PHASE_13_AND_SEARCH_PRESENTATION_4_CHECKS_PASS');
})().catch(e=>{console.error(e);process.exitCode=1});
