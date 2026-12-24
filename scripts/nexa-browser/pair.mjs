// Stored only in this extension profile. Never serialize a raw AES key.
export async function vault(change) {
  const db=await new Promise((resolve,reject)=>{
    const request=indexedDB.open('nexa-link',1);
    request.onupgradeneeded=()=>request.result.createObjectStore('pair');
    request.onsuccess=()=>resolve(request.result);
    request.onerror=()=>reject(request.error);
  });
  try{
    return await new Promise((resolve,reject)=>{
      const tx=db.transaction('pair',change===undefined?'readonly':'readwrite');
      const slot=tx.objectStore('pair');
      const req=change===undefined?slot.get('agent'):change===null?slot.delete('agent'):slot.put(change,'agent');
      tx.oncomplete=()=>resolve(req.result);
      tx.onabort=()=>reject(tx.error);
    });
  }finally{db.close();}
}

export async function browserFamily(){
  if(navigator.brave && await navigator.brave.isBrave())return 'brave';
  return /Edg\//.test(navigator.userAgent)?'edge':'chrome';
}

export async function pair(family,show){
  const request=async body=>{
    const r=await fetch('http://127.0.0.1:17863/v1/pair/'+family,{
      method:'POST',body:JSON.stringify(body),credentials:'omit',redirect:'error',
      cache:'no-store',signal:AbortSignal.timeout(26000)
    });
    if(!r.ok)throw Error('denied');
    return r.json();
  };
  const algo={name:'ECDH',namedCurve:'P-256'};
  const subtle=crypto.subtle;
  const keys=await subtle.generateKey(algo,false,['deriveBits']);
  const publicKey=btoa(String.fromCharCode(...new Uint8Array(await subtle.exportKey('spki',keys.publicKey))));
  const offer=await request({publicKey});
  if(!/^[a-f0-9-]{36}$/.test(offer.id))throw Error('invalid');
  const peer=await subtle.importKey('spki',Uint8Array.from(atob(offer.publicKey),c=>c.charCodeAt(0)),algo,false,[]);
  const secret=new Uint8Array(await subtle.deriveBits({name:'ECDH',public:peer},keys.privateKey,256));
  const context=['nexa1',family,location.origin,offer.id,publicKey,offer.publicKey].join('|');
  const derive=prefix=>subtle.digest('SHA-256',new Uint8Array([...new TextEncoder().encode(prefix+'|'+context),...secret]));
  try{
    const check=new Uint8Array(await derive('check')).slice(0,4);
    const key=await subtle.importKey('raw',await derive('key'),'AES-GCM',false,['encrypt','decrypt']);
    show(Array.from(check,b=>b.toString(16).padStart(2,'0')).join('').toUpperCase());
    await request({id:offer.id});
    return {key,family,enabled:true};
  }finally{secret.fill(0);}
}
