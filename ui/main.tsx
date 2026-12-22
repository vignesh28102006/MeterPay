import {useEffect,useState} from 'react';
import {createRoot} from 'react-dom/client';

type Invoice = {cycle:number; plan:string; units:number; cents:number; paid:boolean; declines:number};
type Entry = {cycle:number; debit:string; credit:string; cents:number};
type Report = {
  account:{tenant:string; cycle:number; plan:string; revision:number};
  token:string; viewer:boolean; units:number; included:number; estimate:number; base:number;
  end:string; invoices:Invoice[]; journal:Entry[];
};
const money = (n:number) => (n/100).toLocaleString('en-US',{style:'currency',currency:'USD'});

function Dashboard() {
  const [data,setData] = useState<Report>();
  const [live,setLive] = useState(false);
  const [busy,setBusy] = useState(false);
  const [notice,message] = useState('');
  const [quantity,setQuantity] = useState('12000');

  async function refresh() {
    try {
      const r = await fetch('/api');
      if (r.redirected) return location.assign('/login');
      if (!r.ok) throw Error();
      const next:Report = await r.json();
      setData(old => old && old.account.revision > next.account.revision ? old : next);
    } catch { message('Unable to refresh. Check your connection and reload.'); }
  }

  useEffect(()=>{
    let stopped=false, timer:number, socket:WebSocket;
    function connect() {
      socket = new WebSocket((location.protocol==='https:'?'wss://':'ws://')+location.host+'/live');
      socket.onopen = ()=>{ setLive(true); void refresh(); };
      socket.onmessage = ()=>void refresh();
      socket.onclose = ()=>{
        setLive(false);
        if (!stopped) timer=window.setTimeout(connect,4000);
      };
    }
    void refresh();
    connect();
    const poll=window.setInterval(refresh,60000);
    return ()=>{ stopped=true; clearInterval(poll); clearTimeout(timer); socket.close(); };
  },[]);

  async function submit(path:string,body:object) {
    if (!data || busy) return;
    setBusy(true);
    message('');
    try {
      const r = await fetch('/api'+path,{method:'POST',body:JSON.stringify(body),
        headers:{'Content-Type':'application/json','X-CSRF-TOKEN':data.token}});
      if (!r.ok) message((await r.json()).message || 'Action rejected');
      await refresh();
    } catch { message('Result uncertain. Check the balance before retrying.'); }
    finally { setBusy(false); }
  }

  if (!data) return <main role="status">{notice || 'Loading account…'}</main>;
  const {account:{tenant,cycle,plan},units,included,estimate,base,viewer,invoices,journal,end}=data;
  const next = plan==='PRO'?'STARTER':'PRO';
  return <>
    <header><nav><strong><i>///</i> MeterPay</strong><small>SIMULATION</small>
      <span id="live">{live?'● Live':'Reconnecting'}</span><a href="/logout">Sign out</a></nav></header>
    <main>
      <p role="status" id="notice">{notice}</p>
      <h1 id="title">{tenant} / Cycle {cycle}</h1>
      <article>
        <div><small>{plan} · API REQUESTS</small><h2 id="usage">{units.toLocaleString()}</h2>
          <progress value={Math.min(units,included)} max={included}/>
          <p>{included.toLocaleString()} included · {Math.max(0,units-included).toLocaleString()} overage</p></div>
        <div><small>ESTIMATED INVOICE</small><h2 id="amount">{money(estimate)}</h2>
          <p>{money(base)} base · Closes {end.slice(0,10)} UTC</p></div>
      </article>
      {!viewer && <form id="controls" onSubmit={e=>{e.preventDefault(); void submit('/usage',
        {id:crypto.randomUUID(),cycle,units:Number(quantity)});}}>
        <label>API requests <input type="number" min="1" max="1000000000" required value={quantity}
          onChange={e=>setQuantity(e.target.value)}/></label>
        <button disabled={busy}>Record usage</button>
        <button disabled={busy} type="button" onClick={()=>{
          if(confirm('Prorate the base fee and allowance? The final plan sets the overage rate.'))
            void submit('/plan',{plan:next,cycle});
        }}>Switch to {next}</button>
        <button disabled={busy} type="button" id="closeCycle" onClick={()=>{
          if(confirm('Simulate a full cycle now? This issues the estimated invoice and starts another cycle.'))
            void submit('/cycles/'+cycle+'/close',{});
        }}>Close cycle →</button>
      </form>}
      <h3>Invoices</h3><div className="scroll"><table>
        <thead><tr><th>Cycle</th><th>Plan</th><th>Requests</th><th>Amount</th><th>Declines</th><th>Settlement</th></tr></thead>
        <tbody id="invoices">
          {!invoices.length && <tr><td colSpan={6}>No invoices yet.</td></tr>}
          {invoices.map(i=><tr key={i.cycle}><td>{i.cycle}</td><td>{i.plan}</td><td>{i.units.toLocaleString()}</td>
            <td>{money(i.cents)}</td><td>{i.declines}</td><td>{i.paid?'Paid':viewer?'Open':
              [false,true].map(approved=><button key={String(approved)} disabled={busy}
                className={approved?'primary':''} onClick={()=>submit('/invoices/'+i.cycle+'/payments',
                {id:crypto.randomUUID(),approved})}>{approved?'Pay':'Decline'}</button>)}</td></tr>)}
        </tbody></table></div>
      <h3>Journal</h3><div className="scroll"><table>
        <thead><tr><th>Cycle</th><th>Debit</th><th>Credit</th><th>Amount</th></tr></thead>
        <tbody id="journal">
          {!journal.length && <tr><td colSpan={4}>No postings yet.</td></tr>}
          {journal.map(j=><tr key={j.cycle+j.debit}><td>{j.cycle}</td><td>{j.debit}</td><td>{j.credit}</td><td>{money(j.cents)}</td></tr>)}
        </tbody></table></div>
      <footer>Latest 30 records per table · Simulated payments only</footer>
    </main>
  </>;
}

createRoot(document.getElementById('root')!).render(<Dashboard/>);
