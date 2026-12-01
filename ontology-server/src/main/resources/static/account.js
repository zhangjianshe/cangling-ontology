const tabs = [...document.querySelectorAll('[role="tab"]')];
function activate(tab) { tabs.forEach(item => { const active=item===tab; item.setAttribute('aria-selected',String(active)); item.tabIndex=active?0:-1; document.getElementById(item.getAttribute('aria-controls')).hidden=!active; }); }
tabs.forEach((tab,index)=>{ tab.addEventListener('click',()=>activate(tab)); tab.addEventListener('keydown',event=>{ const next=event.key==='ArrowRight'||event.key==='ArrowLeft'?1-index:event.key==='Home'?0:event.key==='End'?1:undefined; if(next!==undefined){event.preventDefault();activate(tabs[next]);tabs[next].focus();} }); });
for(const id of ['login-form','register-form']) document.getElementById(id).addEventListener('submit',async event=>{
  event.preventDefault();const form=event.target;const button=form.querySelector('button');const error=form.querySelector('.account-error');button.disabled=true;I18n.clearText(error);
  const values=Object.fromEntries(new FormData(form));
  try { if(id==='register-form') await ontologyAuth.request('/api/v1/auth/register',{method:'POST',body:JSON.stringify(values)}); await ontologyAuth.login(values.email,values.password);form.reset();location.assign(WorkspaceRoutes.safeNext(new URLSearchParams(location.search).get('next'))); }
  catch(problem){I18n.setText(error,problem.message);}
  finally{button.disabled=false;}
});
if(location.hash==='#register')activate(document.getElementById('register-tab'));
