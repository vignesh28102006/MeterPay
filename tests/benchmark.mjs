// Run against a disposable local instance. This adds actual demo usage.
import assert from 'node:assert/strict';
const base = 'http://127.0.0.1:'+(process.env.SERVER_PORT || 8080);
const password = process.env.DEMO_PASSWORD;
assert(password,'Set DEMO_PASSWORD');
let cookie;
async function request(path,opts={}) {
  const response=await fetch(base+path,{redirect:'manual',...opts,
    headers:{...(cookie?{cookie}:{}),...opts.headers}});
  cookie=response.headers.get('set-cookie')?.split(';')[0] || cookie;
  return response;
}
const html=await (await request('/login')).text();
const csrf=html.match(/name="_csrf"[^>]*value="([^"]+)"/)[1];
const login=await request('/login',{method:'POST',
  body:new URLSearchParams({username:'acme',password,_csrf:csrf})});
assert.equal(login.status,302);
const snapshot=async()=> (await request('/api')).json();
const initial=await snapshot();
const cycle=initial.account.cycle;
const events=Array.from({length:1000},()=>({id:crypto.randomUUID(),cycle,units:1}));
async function send(event,expected) {
  const r=await request('/api/usage',{method:'POST',
    headers:{'Content-Type':'application/json','X-CSRF-TOKEN':initial.token},
    body:JSON.stringify(event)});
  assert.equal(r.status,200);
  assert.equal((await r.json()).accepted,expected);
}
async function run(batch,expected) {
  const timings=[];
  let next=0;
  const start=performance.now();
  await Promise.all(Array.from({length:8},async()=>{
    while(next<batch.length) {
      const event=batch[next++];
      const t=performance.now();
      await send(event,expected);
      timings.push(performance.now()-t);
    }
  }));
  const elapsed=performance.now()-start;
  timings.sort((a,b)=>a-b);
  const percentile=p=>Number(timings[Math.ceil(p*timings.length)-1].toFixed(2));
  return {requests:batch.length,requestsPerSecond:Math.round(batch.length*1000/elapsed),
    p50ms:percentile(.5),p95ms:percentile(.95),p99ms:percentile(.99)};
}
await run(events.slice(0,100).map(e=>({...e,id:crypto.randomUUID()})),true);
const writes=await run(events,true);
const replays=await run(events,false);
const final=await snapshot();
assert.equal(final.units-initial.units,1100);
console.log(JSON.stringify({concurrency:8,warmup:100,writes,replays,unitsAdded:1100},null,2));
