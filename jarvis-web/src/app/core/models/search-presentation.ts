import type { Turn, TaskView } from '../services/chat-service';
import type { ToolRequest } from './tool';
const rowPattern=/^\d+\.\s+(.+?)\s+\((https:\/\/www\.youtube\.com\/watch\?v=[^)\s]+)\)$/;
function safe(value:unknown):value is string {if(typeof value!=='string')return false;try{const u=new URL(value);return u.protocol==='https:'&&['www.youtube.com','youtube.com'].includes(u.hostname);}catch{return false;}}
/** Removes only list rows already represented by cards. Stored messages and unique prose stay intact. */
export function searchPresentation(text:string|null,turn:Turn,task:TaskView|null,tool:ToolRequest|null):string {
 if(!text)return '';const urls:string[]=[];
 const add=(raw:unknown)=>{if(Array.isArray(raw))for(const item of raw){if(item&&typeof item==='object'&&safe(item.url)&&!urls.includes(item.url))urls.push(item.url);}};
 for(const step of task?.steps??[])if(step.code==='youtube_entities')add(step.verifiedResult?.['videos']);
 if(!urls.length&&tool?.toolCode==='youtube_entities')add(tool.execution?.output?.['videos']);
 if(!urls.length)for(const line of ((turn.toolResult??'')+'\n'+(turn.reply??'')).split('\n')){const m=line.match(rowPattern);if(m&&safe(m[2])&&!urls.includes(m[2]))urls.push(m[2]);}
 const rendered=new Set(urls.slice(0,5));return text.split('\n').filter(line=>{const m=line.match(rowPattern);return !m||!rendered.has(m[2]);}).join('\n').trim();
}
