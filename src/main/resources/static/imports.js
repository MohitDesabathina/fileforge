'use strict';
const $=id=>document.getElementById(id);
const text=(id,msg)=>{$(id).textContent=msg};
const show=(id,v)=>{$(id).hidden=!v};
const el=(tag,msg,cls)=>{
  const item=document.createElement(tag);
  if(msg!=null)item.textContent=msg;
  if(cls)item.className=cls;
  return item;
};

const value=id=>$(id).value;
const displayTime=ms=>new Date(ms).toISOString().slice(0,19).replace('T',' ');

const storageKey='forge.correction.v1';
let dark=false,pending=null;
try{
  dark=localStorage.dark==='true';
  pending=JSON.parse(sessionStorage.getItem(storageKey));
}catch{}
function theme(d){
  document.body.classList.toggle('dark',d);
  text('theme',d?'Light mode':'Dark mode');
}
theme(location.hash==='#dark'||(!location.hash&&dark));
$('theme').onclick=()=>{
  const d=!document.body.classList.contains('dark');
  theme(d);
  try{localStorage.dark=String(d)}catch{}
};

let busy=false,paused=false,reading=false,serial=0,jobOffset=0,offset=0,selected='',editing=null;
let page,report,lastJobs='',lastRows='',timer;
const count=n=>n.toLocaleString('en-US');
async function api(path,body){
  const options=body?{method:'POST',headers:{'Content-Type':'application/json','X-Lab':'local'},body:JSON.stringify(body)}:{};
  const r=await fetch('/api/'+path,{...options,cache:'no-store',signal:AbortSignal.timeout(20000)});
  if(!r.ok)throw Object.assign(Error('Unable to process the request'),{status:r.status});
  return r.json();
}
function remember(body){
  pending=body;
  try{
    if(body)sessionStorage.setItem(storageKey,JSON.stringify(body));
    else sessionStorage.removeItem(storageKey);
  }catch{}
}
function controls(){
  $('submit').disabled=busy;
  $('refresh').disabled=busy;
  $('previous').disabled=busy||offset===0;
  $('next').disabled=busy||!report||offset+25>=report.matching;
  $('back').disabled=busy||!jobOffset;
  $('more').disabled=busy||!page||jobOffset+40>=page.matching;
  $('export').disabled=!report?.entries.length||busy;
  $('retry').disabled=busy;
  for(const button of document.querySelectorAll('#jobs button'))button.disabled=busy;
  for(const button of document.querySelectorAll('.correct'))button.disabled=busy||!!pending||!report?.reconciled||report.state!=='COMPLETE';
  show('recovery',!!pending);
  show('retry',!!pending);
  if(pending)text('recovery','Unconfirmed correction for '+pending.job.slice(0,8)+' · line '+pending.line+'. Retry with the same request ID.');
}
function message(msg=''){
  text('error',msg);
  show('error',!!msg);
}
function resetJob(){
  selected='';
  jobOffset=0;
  resetRows();
}
function resetRows(){
  offset=0;
  $('reason').value=$('search').value='';
  $('unresolved').checked=false;
}
async function submit(path,body){
  if(busy)return;
  busy=true;serial++;controls();message();text('notice','');
  if(path==='corrections')remember(body);
  try{
    const response=await api(path,body);
    if(path==='jobs'){
      $('find').value=$('status').value='';
      resetJob();
      selected=response.id;
      text('notice','Scheduled '+selected.slice(0,8));
    }else if(path==='corrections'){
      remember(null);
      text('notice',response.applied===false?'Correction already recorded.':'Correction saved.');
    }else text('notice','Retry requested.');
  }catch(e){
    if(e.status===400||e.status===409){
      if(path==='corrections')remember(null);
      message(e.status===409?'State changed. Review the latest job before trying again.':'Check input values and retry.');
    }else message('Could not confirm the action. Check the latest results before submitting again.');
  }finally{
    busy=false;
    await refresh();
  }
}
function inspect(id){
  selected=id;
  resetRows();
  refresh();
}
async function refresh(){
  if(busy)return;
  const id=++serial;
  reading=true;
  try{
    const params=new URLSearchParams({limit:40,offset:jobOffset});
    if(value('find').trim())params.set('q',value('find').trim());
    if(value('status'))params.set('state',value('status'));
    const jobs=await api('jobs?'+params);
    if(id!==serial)return;
    if(jobOffset && jobOffset>=jobs.matching){jobOffset=0;return refresh()}
    if(!selected)selected=jobs.entries[0]?.id||'';
    let result=null;
    if(selected){
      const query=new URLSearchParams({limit:25,offset,unresolved:$('unresolved').checked});
      if(value('search').trim())query.set('q',value('search').trim());
      if(value('reason'))query.set('reason',value('reason'));
      result=await api('triage/'+selected+'?'+query);
      if(id!==serial)return;
      if(offset && offset>=result.matching){offset=0;return refresh()}
    }
    show('offline',false);
    report=result;
    page=jobs;
    renderJobs();
    show('intro',!report);
    show('quarantine',!!report);
    show('reconciliation',!!report);
    if(report)renderRows();
  }catch{
    if(id===serial){
      show('offline',true);
      text('health','Unavailable');
      report=null;
    }
  }finally{
    if(id===serial){reading=false;controls()}
  }
}
function renderJobs(){
  const jobs=page.entries;
  text('health',jobs.filter(j=>j.state==='COMPLETE').length+' completed');
  text('activity',jobs.length?jobs.filter(j=>j.state==='RUNNING').length+' running · '+jobs.filter(j=>j.state==='FAILED').length+' failed on this page':'No matching imports.');
  text('count',page.matching+' jobs');
  show('job-pages',page.matching>40);
  text('job-page',(jobOffset+1)+'–'+(jobOffset+jobs.length));
  const key=JSON.stringify([selected,jobs]);
  if(lastJobs===key)return;
  lastJobs=key;
  const focus=document.activeElement?.dataset.job;
  $('jobs').replaceChildren();
  for(const j of jobs){
    const item=el('article',null,'job'),head=el('div',null,'row'),actions=el('div',null,'row');
    head.append(el('b',j.fmt+' · '+count(j.total)+' rows'),el('strong',j.state,j.state));
    const bar=el('progress');
    bar.max=j.total;bar.value=j.processed;bar.setAttribute('aria-label','Rows processed');
    const button=el('button','Inspect','inspect');
    button.dataset.job=j.id;
    button.setAttribute('aria-pressed',String(selected===j.id));
    button.setAttribute('aria-label','Inspect '+j.id.slice(0,8));
    button.onclick=()=>inspect(j.id);
    actions.append(el('small',j.accepted+' accepted · '+j.rejected+' rejected'),button);
    if(j.state==='FAILED'){
      const retry=el('button','Retry');
      retry.onclick=()=>submit('retry/'+j.id,{});
      actions.append(retry);
    }
    item.append(head,el('small','Due '+displayTime(j.due)+' UTC · '+j.id.slice(0,8)),bar,actions);
    if(j.failure)item.append(el('p',j.failure,'warning'));
    $('jobs').append(item);
    if(focus===j.id)button.focus({preventScroll:true});
  }
}
function renderRows(){
  const r=report;
  const j=page.entries.find(j=>j.id===selected);
  text('title',(j?.fmt||'Job')+' · '+selected.slice(0,8));
  text('verdict',r.state==='COMPLETE'?(r.reconciled?'Reconciled':'Check counts'):r.state);
  $('verdict').className=r.state==='COMPLETE'&&!r.reconciled?'flag':r.state;
  $('progress').max=r.total;
  $('progress').value=r.processed;
  text('progress-text',count(r.processed)+' of '+count(r.total)+' rows · '+(100*r.processed/r.total).toFixed(1)+'%'+(j?.checkpoints!=null?' · '+j.checkpoints+'/2 checkpoints':''));
  $('summary').replaceChildren();
  for(const [label,n,id] of [['Accepted',r.accepted],['Rejected',r.rejected],['Corrected',r.corrected],['Unresolved',r.remaining,'remaining'],['Adjusted rows',r.adjustedAccepted],['Adjusted units',r.adjustedUnits]]){
    const group=el('div'),dd=el('dd',count(n));
    if(id)dd.id=id;
    group.append(el('dt',label),dd);
    $('summary').append(group);
  }
  $('breakdown').replaceChildren(...[r.accepted,r.corrected,r.remaining].map(n=>{
    const s=el('span');s.style.width=100*n/r.total+'%';return s;
  }));
  text('totals',count(r.units)+' initial units + '+count(r.adjustedUnits-r.units)+' corrected units = '+count(r.adjustedUnits)+' adjusted units');
  text('qtitle','Quarantine · '+count(r.rejected)+' rejected');
  const opts=JSON.stringify(r.reasons);
  if($('reason').dataset.seen!==opts){
    const prior=value('reason');
    $('reason').replaceChildren(new Option('All reasons',''),...r.reasons.map(v=>new Option(v.reason+' ('+v.count+')',v.reason)));
    if(prior)$('reason').value=prior;
    $('reason').dataset.seen=opts;
  }
  text('results',r.matching?count(r.matching)+' matches · '+r.entries.length+' shown':'No matches for this selection.');
  text('page',r.matching?(offset+1)+'–'+(offset+r.entries.length)+' of '+r.matching:'0 results');
  const key=JSON.stringify([selected,r.entries]);
  if(lastRows===key)return;
  lastRows=key;
  $('bad').replaceChildren();
  for(const entry of r.entries){
    const row=$('bad').insertRow();
    for(const v of [entry.line_no,entry.reason,entry.raw_line])row.insertCell().textContent=v;
    const cell=row.insertCell();
    if(entry.corrected){
      cell.append(el('b',entry.code),el('small',count(entry.amount)+' units'),el('small',displayTime(entry.corrected_at)+' UTC'));
    }else{
      const b=el('button','Correct','correct');
      b.setAttribute('aria-label','Correct line '+entry.line_no);
      b.onclick=()=>edit(entry);
      cell.append(b);
    }
  }
}
function edit(entry){
  if(!report||report.job!==selected)return;
  editing={job:report.job,line:entry.line_no};
  text('origin',report.job.slice(0,8)+' · Line '+entry.line_no+' · '+entry.reason);
  text('original',entry.raw_line);
  $('code').value=entry.raw_line.match(/A[0-9]{6}/)?.[0]||'';
  $('amount').value='';
  $('editor').showModal();
  if(value('code'))$('amount').focus();
}
$('repair').onsubmit=e=>{
  e.preventDefault();
  const command={...editing,requestId:crypto.randomUUID(),code:value('code'),amount:Number(value('amount'))};
  $('editor').close();
  submit('corrections',command);
};
$('cancel').onclick=()=>$('editor').close();
$('schedule').onsubmit=e=>{
  e.preventDefault();
  submit('jobs',{format:value('format'),rows:Number(value('rows')),delay:Number(value('delay'))});
};
$('rows').oninput=()=>text('forecast',$('rows').validity.valid?Math.floor(Number(value('rows'))/17)+' expected rejections. Every 17th row has a zero amount.':'Choose 2 to 50,000 rows.');
$('rows').oninput();
$('retry').onclick=()=>submit('corrections',pending);
$('refresh').onclick=refresh;
$('pause').onclick=()=>{
  paused=!paused;
  text('pause',paused?'Resume updates':'Pause updates');
  if(!paused)refresh();
};
function debounce(){clearTimeout(timer);timer=setTimeout(refresh,225)}
$('find').oninput=()=>{resetJob();debounce()};
$('status').onchange=()=>{resetJob();refresh()};
$('back').onclick=()=>{const n=jobOffset;resetJob();jobOffset=Math.max(0,n-40);refresh()};
$('more').onclick=()=>{const n=jobOffset;resetJob();jobOffset=n+40;refresh()};
$('search').oninput=()=>{offset=0;debounce()};
$('reason').onchange=$('unresolved').onchange=()=>{offset=0;refresh()};
$('clear').onclick=()=>{resetRows();refresh()};
$('next').onclick=()=>{offset+=25;refresh()};
$('previous').onclick=()=>{offset=Math.max(0,offset-25);refresh()};
function cell(value){
  const s=String(value??'');
  return '"'+(/^[\s]*[=+@-]/.test(s)?"'":'')+s.replaceAll('"','""')+'"';
}
$('export').onclick=()=>{
  const records=report.entries.map(e=>[report.job,e.line_no,e.reason,e.raw_line,e.corrected,e.code,e.amount,e.corrected_at].map(cell).join(','));
  const csv=['job,line,reason,source,corrected,code,amount,corrected_at',...records].join('\r\n')+'\r\n';
  const a=el('a');
  a.href=URL.createObjectURL(new Blob([csv],{type:'text/csv;charset=utf-8'}));
  a.download='quarantine-'+report.job.slice(0,8)+'-'+(offset+1)+'.csv';
  a.click();
  setTimeout(()=>URL.revokeObjectURL(a.href),30000);
};
controls();refresh();
setInterval(()=>{if(!busy&&!paused&&!reading&&!$('editor').open)refresh()},1500);

