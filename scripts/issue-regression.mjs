// Select only checked-in synthetic cases. Never copy text or identifiers from issue files.
import {readFileSync,writeFileSync} from 'node:fs';
import {resolve} from 'node:path';
import {fileURLToPath} from 'node:url';

export function suite(input) {
  const groups=input?.cases ?? input?.groups;
  if(input?.version!==1 || !Array.isArray(groups) || groups.length>1000) throw Error('Invalid issue list');
  const lines=readFileSync(new URL('../tests/command-intelligence/vi-v4.tsv',import.meta.url),'utf8')
    .split(/\r?\n/).filter(line=>line.trim() && !line.startsWith('#'));
  const corpus=lines.map(line=>{
    const columns=line.split('\t');
    if(columns.length!==5) throw Error('Corpus shape');
    const plan=JSON.parse(columns[1]);
    return {line,kind:plan.requestType,tools:new Set(plan.steps.map(s=>s.tool))};
  });
  const selected=new Set();
  const unmatched=[];
  groups.forEach((group,index)=>{
    const tools=Array.isArray(group.tools)?group.tools:[];
    const kind=group.category==='UNSUPPORTED'?'NO_ACTION':group.category==='CLARIFICATION'?'CLARIFICATION':'ACTION';
    const matches=corpus.filter(row=>row.kind===kind &&
      (kind!=='ACTION' || (tools.length>0 && tools.every(t=>row.tools.has(t)))));
    if(!matches.length) unmatched.push(index+1);
    for(const row of matches) selected.add(row.line);
  });
  return {rows:[...selected],unmatched};
}

if(process.argv[1] && resolve(process.argv[1])===fileURLToPath(import.meta.url)) {
  const [, , source, target]=process.argv;
  if(!source || !target?.endsWith('.tsv')) throw Error('Expected issue JSON and new TSV path');
  const result=suite(JSON.parse(readFileSync(source,'utf8')));
  console.log('Synthetic rows',result.rows.length,'Unmatched group numbers',result.unmatched);
  if(result.rows.length) writeFileSync(target,result.rows.join('\n')+'\n',{flag:'wx'});
  else process.exitCode=2;
}
