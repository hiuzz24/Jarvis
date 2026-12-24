const enc=new TextEncoder();
const dec=new TextDecoder();
export async function rpc(key,family,body,send=fetch,signal,agentPort=17863) {
  if(!Number.isSafeInteger(agentPort)||agentPort<1024||agentPort>65535)throw Error('invalid');
  const nonce=crypto.randomUUID();
  const iv=crypto.getRandomValues(new Uint8Array(12));
  const spec=(prefix,iv)=>({name:'AES-GCM',iv,additionalData:enc.encode(prefix+family+(prefix==='reply:'?':'+nonce:''))});
  const request=enc.encode(JSON.stringify({...body,nonce,time:Date.now()}));
  const sealed=await crypto.subtle.encrypt(spec('request:',iv),key,request);
  const res=await send('http://127.0.0.1:'+agentPort+'/v1/'+family,{
    method:'POST',cache:'no-store',credentials:'omit',redirect:'error',signal:signal?AbortSignal.any([signal,AbortSignal.timeout(16000)]):AbortSignal.timeout(16000),
    body:new Uint8Array([...iv,...new Uint8Array(sealed)])
  });
  if (!res.ok) throw Error('unpaired');
  const packet=new Uint8Array(await res.arrayBuffer());
  if (packet.length<28 || packet.length>4096) throw Error('invalid');
  const plain=await crypto.subtle.decrypt(spec('reply:',packet.slice(0,12)),key,packet.slice(12));
  return JSON.parse(dec.decode(plain));
}
