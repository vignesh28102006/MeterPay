const el = id => document.getElementById(id);
const money = cents => (cents/100).toLocaleString('en-US',{style:'currency',currency:'USD'});
let state, busy = false;

function row(id, ...values) {
  const tr = el(id).insertRow();
  for (const value of values) tr.insertCell().textContent = value;
  return tr;
}

async function refresh() {
  const response = await fetch('/api');
  if (response.redirected) return location.assign('/login');
  if (!response.ok) throw Error('Could not load account');
  state = await response.json();
  const {account,units,included,estimate,viewer,invoices,journal} = state;
  el('workspace').hidden = false;
  el('title').textContent = account.tenant + ' / Cycle ' + account.cycle;
  el('plan').textContent = account.plan + ' · API REQUESTS';
  el('usage').textContent = units.toLocaleString();
  el('amount').textContent = money(estimate);
  el('meter').max = included;
  el('meter').value = units;
  el('quota').textContent = included.toLocaleString() + ' included · ' +
    Math.max(0,units-included).toLocaleString() + ' overage';
  el('controls').hidden = viewer;
  el('change').disabled = units > 0;
  const next = account.plan === 'PRO' ? 'STARTER' : 'PRO';
  el('change').textContent = 'Switch to ' + next;
  el('change').onclick = () => post('/plan',{plan:next,cycle:account.cycle});
  el('invoices').replaceChildren();
  el('journal').replaceChildren();
  if (!invoices.length) row('invoices','Close a cycle to issue an invoice.').cells[0].colSpan = 6;
  if (!journal.length) row('journal','No postings yet.').cells[0].colSpan = 4;
  for (const invoice of invoices) {
    const {cycle,plan,units,cents,declines,paid} = invoice;
    const cell = row('invoices',cycle,plan,units.toLocaleString(),money(cents),declines).insertCell();
    if (paid || viewer) cell.textContent = paid ? 'Paid' : 'Open';
    else for (const approved of [false,true]) {
      const button = document.createElement('button');
      button.textContent = approved ? 'Pay' : 'Decline';
      if (approved) button.className = 'primary';
      button.onclick = () => post('/invoices/'+cycle+'/payments',{id:crypto.randomUUID(),approved});
      cell.append(button);
    }
  }
  for (const j of journal) row('journal',j.cycle,j.debit,j.credit,money(j.cents));
}

async function post(path,body) {
  if (busy) return;
  busy = true;
  el('notice').textContent = '';
  try {
    const r = await fetch('/api'+path,{method:'POST',body:JSON.stringify(body),
      headers:{'Content-Type':'application/json','X-CSRF-TOKEN':state.token}});
    if (!r.ok) el('notice').textContent = (await r.json()).message || 'Request rejected';
    await refresh();
  } catch {
    el('notice').textContent = 'Result uncertain. Reload and check the balance before retrying.';
  } finally { busy = false; }
}

el('controls').onsubmit = event => {
  event.preventDefault();
  post('/usage',{id:crypto.randomUUID(),cycle:state.account.cycle,units:Number(event.target.elements[0].value)});
};
el('closeCycle').onclick = () => {
  if (confirm('Issue this invoice and start a new cycle?')) post('/cycles/'+state.account.cycle+'/close',{});
};
refresh().then(()=>el('notice').textContent='').catch(e=>el('notice').textContent=e.message);
