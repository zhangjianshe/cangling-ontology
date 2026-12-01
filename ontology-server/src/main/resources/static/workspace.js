const t = (...args) => I18n.t(...args);
const $ = selector => document.querySelector(selector);
const root = '/api/v1/ontologies';
const pageRoute=WorkspaceRoutes.parse(location.href);
let routeGeneration=0;
function pageHref(route){return WorkspaceRoutes.href({space:spaceId,...route});}
function go(route){const node=$('#operation-feedback');if(node&&!node.hidden&&node.dataset.successKey){try{sessionStorage.setItem('ontology-operation-success',JSON.stringify({key:node.dataset.successKey,time:Date.now()}));}catch{}}location.assign(pageHref(route));}
const countLabel = (count, singular, plural = singular + 's') => t(`{count} ${count === 1 ? singular : plural}`,{count});
let projects = [], allProjects = [], teams = [], currentAccount, spaceId = 'personal', projectId = '', projectGeneration = 0, detailRevision = 0;
let allOwnedOntologies = [], managementView = 'ontologies', editorVisible = false;
let settingsProject, settingsRequest = 0, teamDetailRequest = 0, memberDetailRequest = 0;
const canvasLayouts = new Map();
const loadedCanvasLayouts=new Set();
let suppressNodeClick = false;
function canvasLayout() { if(!canvasLayouts.has(ontologyId)) canvasLayouts.set(ontologyId,{positions:new Map(),view:{x:0,y:0,scale:1}}); return canvasLayouts.get(ontologyId); }
let allEndpointVersions=[],linkEditorContext=null,linkEditorRequest=0;
let selectedLinkId='';let objectPresentations=new Map(),iconEditorContext=null;
let ontologies = [], types = [], links = [], endpoints = [], ontologyId = '', selectedType = '', loadId = 0;
function element(tag, text, className) {
  const node = document.createElement(tag); if (text !== undefined) node.textContent = text;
  if (className) node.className = className;
  if (className?.split(' ').some(name=>['empty-state','loading-state','form-error'].includes(name))) node.setAttribute('role',className.includes('form-error')?'alert':'status');
  return node;
}
let confirmationPending = false;
async function confirmAction(action, target, impact) {
  if(confirmationPending) return false;
  confirmationPending = true;
  const dialog=$('#action-confirmation');
  I18n.setText($('#action-confirmation-title'),action);
  $('#action-confirmation-target').textContent=target;
  I18n.setText($('#action-confirmation-impact'),impact);
  I18n.setText($('#action-confirmation-submit'),action);
  dialog.returnValue='cancel';
  return new Promise(resolve=>{
    dialog.addEventListener('close',()=>{confirmationPending=false;resolve(dialog.returnValue==='confirm');},{once:true});
    dialog.showModal();
  });
}
function message(text, error = false, values = {}) { I18n.setText($('#workspace-message'),text,values); $('#workspace-message').classList.toggle('error', error); }
let mutationPending=false, feedbackTimer;
function operationFeedback(key, pending=false) {
  const node=$('#operation-feedback');clearTimeout(feedbackTimer);
  const openDialog=[...document.querySelectorAll('dialog[open]')].pop();(openDialog||document.body).append(node);
  I18n.setText(node,key);node.dataset.successKey=pending?'':key;node.hidden=false;node.classList.toggle('loading-state',pending);
  node.classList.toggle('operation-success',!pending);
  if(!pending) feedbackTimer=setTimeout(()=>{node.hidden=true;},5000);
}
function mutationSuccess(path, method) {
  if(method==='DELETE')return 'Removed successfully.';
  if(path.endsWith('/publish'))return 'Published successfully.';
  if(path.includes('/change-sets/')&&path.endsWith('/resources'))return 'Saved successfully.';
  if(path.endsWith('/transfer'))return 'Ownership transferred successfully.';
  if(method==='PATCH'||method==='PUT')return 'Saved successfully.';
  if(path.endsWith('/members')||path.endsWith('/project-shares'))return 'Access saved successfully.';
  return 'Created successfully.';
}
async function request(path, options = {}) {
  const method=(options.method||'GET').toUpperCase(),mutating=!['GET','HEAD'].includes(method)&&!path.endsWith('/upgrade-preview');
  if(mutating&&mutationPending)throw new Error(t('An operation is already in progress.'));
  const controls=mutating?[...document.querySelectorAll('button,select')].map(node=>[node,node.disabled]):[];
  const active=mutating?document.activeElement:null;
  if(mutating){mutationPending=true;controls.forEach(([node])=>node.disabled=true);active?.setAttribute('aria-busy','true');active?.classList.add('operation-busy');operationFeedback('Processing…',true);}
  try {
    const result=await ontologyAuth.request(path, options);
    if(mutating){const key=mutationSuccess(path,method);operationFeedback(key);}
    return result;
  } catch(error) {
    if(mutating)$('#operation-feedback').hidden=true;
    if(error.status===401) location.assign('/account.html?next='+encodeURIComponent(location.pathname+location.search)); throw error;
  } finally {
    if(mutating){mutationPending=false;controls.forEach(([node,disabled])=>{if(node.isConnected)node.disabled=disabled;});active?.removeAttribute('aria-busy');active?.classList.remove('operation-busy');}
  }
}
try{const saved=JSON.parse(sessionStorage.getItem('ontology-operation-success'));sessionStorage.removeItem('ontology-operation-success');if(saved&&Date.now()-saved.time<10000)operationFeedback(saved.key);}catch{}

async function all(path) {
  const result = [];
  for (let offset = 0; ; offset += 100) {
    const page = await request(`${path}?limit=100&offset=${offset}`);
    if (!Array.isArray(page)) throw new Error(t('The metadata API returned an unexpected response.'));
    result.push(...page); if (page.length < 100) return result;
  }
}
function setControls(connected) {
  const project = allProjects.find(p=>p.id===projectId);
  const ontology = ontologies.find(o=>o.id===ontologyId);
  const writable = ontology && ontology.role !== 'VIEWER';
  $('[data-dialog="project-dialog"]').disabled = !connected || teams.find(team=>team.id===spaceId)?.role === 'MEMBER';
  $('[data-dialog="team-dialog"]').disabled = !connected;
  $('#space-select').disabled = !connected;
  $('[data-dialog="team-manage-dialog"]').hidden = !connected || !teams.some(team=>team.id===spaceId);
  $('#project-select').disabled = !connected;
  $('[data-dialog="ontology-dialog"]').disabled = !connected || teams.find(team=>team.id===spaceId)?.role==='MEMBER';
  $('#refresh-resources').disabled=!connected;
  document.querySelectorAll('[data-dialog="object-dialog"]').forEach(button => button.disabled = !connected || !ontologyId || !writable);
  $('[data-dialog="link-dialog"]').disabled = !connected || !allEndpointVersions.length || !writable;
}
function renderSpaces() {
  const select=$('#space-select'); select.replaceChildren();
  for(const [id,key] of [['personal','Personal space'],['shared','Shared with me']]){const option=element('option',t(key));option.value=id;select.append(option);}
  for(const team of teams){const option=element('option',`${t('Team')} / ${team.name}`);option.value=team.id;select.append(option);}
  if(!['personal','shared'].includes(spaceId)&&!teams.some(team=>team.id===spaceId))spaceId='personal';select.value=spaceId;
}
function renderProjects() {
  projects=allProjects.filter(project=>spaceId==='all'||spaceId==='personal'&&project.ownerAccountId===currentAccount.id||spaceId==='shared'&&project.ownerAccountId!==currentAccount.id&&!teams.some(team=>team.id===project.ownerTeamId)||project.ownerTeamId===spaceId);
  const select=$('#project-select');select.replaceChildren();
  for(const project of projects){const option=element('option',`${project.ownerName} / ${project.name}`);option.value=project.id;select.append(option);}

  if(projects.some(project=>project.id===projectId))select.value=projectId;
}
async function loadProjects() {
  const generation=++routeGeneration;++loadId;++projectGeneration;
  setControls(false);I18n.setText($('#resource-message'),'Loading resources…');$('#resource-message').classList.remove('error');$('#resource-message').classList.add('loading-state');
  try {
    currentAccount=await request('/api/v1/auth/me');$('#account-name').textContent=currentAccount.displayName;
    const data=await Promise.all([all('/api/v1/projects'),all('/api/v1/teams'),all('/api/v1/ontologies')]);
    if(generation!==routeGeneration)return;
    [allProjects,teams,allOwnedOntologies]=data;
    if(pageRoute.kind==='not-found')throw new Error('Page not found.');
    let entity,contextProject;
    if(pageRoute.kind==='project')entity=await request(`/api/v1/projects/${pageRoute.id}`);
    if(pageRoute.kind==='ontology'){
      entity=await request(`${root}/${pageRoute.id}`);
      if(pageRoute.project){contextProject=await request(`/api/v1/projects/${pageRoute.project}`);const references=await all(`/api/v1/projects/${pageRoute.project}/ontologies`);if(!references.some(o=>o.id===entity.id))throw new Error('This project no longer references the ontology.');}
    }
    if(generation!==routeGeneration)return;
    spaceId=pageRoute.space|| (entity?ownerScope(contextProject||entity):'personal');
    if(!['personal','shared'].includes(spaceId)&&!teams.some(team=>team.id===spaceId))throw new Error('Space not found or unavailable.');
    pageRoute.space=spaceId;history.replaceState(null,'',pageHref(pageRoute));
    renderSpaces();renderProjects();renderResourceLists();updatePageNavigation();
    if(pageRoute.kind==='ontology-list'||pageRoute.kind==='project-list'){
      projectId='';ontologyId='';renderManagement(pageRoute.kind==='project-list'?'projects':'ontologies');setControls(true);
    }else if(pageRoute.kind==='project'){
      projectId=entity.id;ontologyId='';if(!allProjects.some(p=>p.id===entity.id))allProjects.push(entity);
      await refreshProjectDetail();
    }else{
      projectId=pageRoute.project||'';ontologyId=entity.id;selectedType=pageRoute.type||'';selectedLinkId=pageRoute.link||'';
      if(contextProject&&!allProjects.some(p=>p.id===contextProject.id))allProjects.push(contextProject);
      ontologies=projectId?await all(`/api/v1/projects/${projectId}/ontologies`):ownedOntologies();
      if(!ontologies.some(o=>o.id===entity.id))ontologies.push(entity);
      showEditor();renderOwnership();activate(document.getElementById(ontologyTabIds[pageRoute.view]),false);await loadModel();
    }
  }catch(error){if(generation===routeGeneration)showPageError(error.message);}
}
function ownerScope(resource){return resource.ownerAccountId===currentAccount.id?'personal':resource.ownerTeamId&&teams.some(team=>team.id===resource.ownerTeamId)?resource.ownerTeamId:'shared';}
function updatePageNavigation(){
 const projectPage=pageRoute.kind==='project'||pageRoute.kind==='project-list';
 for(const [id,kind,active] of [['nav-ontologies','ontology-list',!projectPage],['nav-projects','project-list',projectPage]]){const link=document.getElementById(id);link.href=pageHref({kind});if(active)link.setAttribute('aria-current','page');else link.removeAttribute('aria-current');}
 $('#back-to-projects').href=pageHref({kind:'project-list'});
 $('#back-to-resources').href=pageHref({kind:'ontology-list'});
 I18n.setText($('#back-to-resources'),'Back to list');
}
function hidePages(){for(const id of ['page-loading','resource-manager','project-detail','page-error','editor-navigation','model-editor'])document.getElementById(id).hidden=true;}
function showPageError(detail){if(currentAccount){spaceId=pageRoute.space&&(['personal','shared'].includes(pageRoute.space)||teams.some(team=>team.id===pageRoute.space))?pageRoute.space:'personal';renderSpaces();renderProjects();updatePageNavigation();}hidePages();$('#page-error').hidden=false;I18n.setText($('#page-error-message'),detail);$('#page-error-back').href=pageHref({kind:'ontology-list',space:'personal'});$('#space-select').disabled=false;$('#refresh-resources').disabled=false;$('.skip-link').href='#page-error';I18n.setText(document.querySelector('title'),'Page unavailable — Cangling Ontology');}
async function refreshProjectDetail(){
 const id=projectId,generation=routeGeneration;
 const [project,references]=await Promise.all([request(`/api/v1/projects/${id}`),all(`/api/v1/projects/${id}/ontologies`)]);
 if(id!==projectId||generation!==routeGeneration)return;
 renderProjectDetail(project,references);await loadActiveProjectTab();
}
function renderProjectDetail(project,references){
 const id=project.id;
 allProjects=allProjects.map(p=>p.id===id?project:p);ontologies=references;ontologyId='';
 hidePages();$('#project-detail').hidden=false;editorVisible=false;$('.skip-link').href='#project-detail';
 $('#project-detail-name').textContent=project.name;$('#project-detail-name').title=project.name;
 renderProjectReferences(references,project.role==='OWNER');
 setControls(true);updatePageNavigation();paintProjectTab();I18n.setText(document.querySelector('title'),'Project details — Cangling Ontology');
}
function renderOwnership() {
  const project=allProjects.find(p=>p.id===projectId);
  $('#project-role').textContent=I18n.role(project?.role);
  const ontology=ontologies.find(o=>o.id===ontologyId);
  $('#navigation-model-name').textContent=ontology?.displayName||t('Ontology');
  $('#navigation-model-name').title=ontology?`${ontology.displayName} (${ontology.apiName})`:'';
  $('#project-owner-summary').textContent=project?`${t(project.ownerType==='TEAM'?'Team project':'Personal project')} · ${project.ownerName}`:'';
}
async function loadModel() {
  const generation = ++loadId; const id = ontologyId; setControls(false);
  message(id ? t('Loading the shared model…') : projectId ? t('Reference an existing ontology or create an independent ontology.') : t('Create an ontology owned by you or your team.'));
  types = []; links = []; endpoints = []; allEndpointVersions=[];renderModel();
  updateModelHeading();
  try {
    if (id) {
      const [newTypes, newLinks,presentations,savedLayout] = await Promise.all([all(`${root}/${id}/object-types`), all(`${root}/${id}/link-types`),all(`${root}/${id}/object-type-presentations`),request(`${root}/${id}/canvas-layout`)]);
      const versions = await Promise.all(newTypes.map(async type => ({type, versions: await all(`${root}/${id}/object-types/${type.id}/versions`)})));
      if (generation !== loadId) return;
      if(!loadedCanvasLayouts.has(id)){canvasLayouts.set(id,{positions:new Map(Object.entries(savedLayout.layout.positions||{})),view:savedLayout.layout.view||{x:0,y:0,scale:1},revision:savedLayout.revision});loadedCanvasLayouts.add(id);}
      types = newTypes; links = newLinks;objectPresentations=new Map(presentations.map(item=>[item.objectTypeId,item]));
      allEndpointVersions=versions.flatMap(({type,versions})=>versions.map(version=>({type,version})));
      endpoints = allEndpointVersions.filter(entry=>entry.version.status==='PUBLISHED');
      renderModel();
      message('{count} object types · {links} relationships. Changes are saved to PostgreSQL.',false,{count:types.length,links:links.length});
      if(selectedLinkId){if(!links.some(link=>link.id===selectedLinkId))throw new Error('Link type not found');await selectLink(selectedLinkId,pageRoute.linkVersion);}else if (types.length) await selectType(types.find(t => t.id === selectedType)?.id || types[0].id);
    }
    if (generation === loadId){setControls(true);if(pageRoute.view==='versions')await loadOntologyReleases();}
  } catch (error) { if (generation === loadId) { message(error.message, true); } }
}
function updateModelHeading() {
  const ontology=ontologies.find(o=>o.id===ontologyId);
  for(const id of ['space-select','project-select']) { const select=document.getElementById(id); select.title=select.selectedOptions[0]?.textContent||''; }
  for(const [selector,value,fallback] of [['#ontology-name',ontology?.displayName,'Your first shared model'],['#ontology-api',ontology?.apiName,'A place for your business concepts']]) {
    const node=$(selector); node.removeAttribute('data-i18n'); node.removeAttribute('data-i18n-values');
    if(value!==undefined)node.textContent=value;else I18n.setText(node,fallback);
  }
}
function renderModel() {
  $('#live-object-list').replaceChildren(); $('#type-cards').replaceChildren(); $('#link-cards').replaceChildren();
  $('#canvas-save').hidden=!['OWNER','EDITOR'].includes(ontologies.find(o=>o.id===ontologyId)?.role);
  const filter = $('#type-filter').value.trim().toLowerCase();
  for (const type of types) {
    if (`${type.apiName} ${type.displayName}`.toLowerCase().includes(filter)) {
      const item = element('button', undefined, `object-item${selectedType === type.id ? ' selected' : ''}`);
      const listIcon=element('span',undefined,'object-list-icon');listIcon.innerHTML=iconMarkup(objectPresentations.get(type.id)?.icon||'diamond');item.append(listIcon,element('span',type.displayName,'object-list-name'));
      item.dataset.typeId=type.id;item.type = 'button'; item.title = type.displayName; item.setAttribute('aria-pressed', String(selectedType === type.id)); item.addEventListener('click', () => selectType(type.id,{reuse:true})); $('#live-object-list').append(item);
    }
    const card = element('article', undefined, `type-card${selectedType === type.id ? ' selected' : ''}`);
    card.setAttribute('role','button');card.tabIndex=0;card.setAttribute('aria-pressed', String(selectedType === type.id));
    card.addEventListener('keydown',event=>{if(event.target===card&&['Enter',' '].includes(event.key)){event.preventDefault();selectType(type.id,{reuse:true});}});
    card.append(objectTypeIcon(type.id), element('h3', type.displayName), element('p', type.apiName), element('small', countLabel(type.properties.length, 'property', 'properties')));
    if(['OWNER','EDITOR'].includes(ontologies.find(o=>o.id===ontologyId)?.role)){
      const handle=element('button',undefined,'link-handle');handle.type='button';handle.title=t('Drag to another object to create a relationship');handle.setAttribute('aria-label',t('Create relationship from {name}',{name:type.displayName}));
      handle.innerHTML='<svg width="16" height="16" viewBox="0 0 16 16" fill="none" aria-hidden="true"><circle cx="3" cy="12" r="2" stroke="currentColor" stroke-width="1.5"/><path d="M4.5 10.5 12 3M7 3h5v5" stroke="currentColor" stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round"/></svg>';
      handle.addEventListener('click',event=>{event.stopPropagation();if(event.detail===0)openCanvasRelationship(type.id);});card.append(handle);
    }
    card.addEventListener('dblclick',event=>{if(event.target.closest('.object-type-icon,.link-handle'))return;event.preventDefault();openCanvasObjectDraft(type.id);});
    card.dataset.typeId=type.id; card.addEventListener('click',event => { if(!suppressNodeClick&&!event.target.closest('.link-handle')) selectType(type.id,{reuse:true}); }); $('#type-cards').append(card);
  }
  renderModelConnections();
  if (!$('#live-object-list').children.length) $('#live-object-list').append(element('p', types.length ? t('No matching object types.') : t('No object types yet.'), 'empty-state'));
  if (!types.length) $('#type-cards').append(element('div', ontologyId ? t('Create an object type, then publish its first definition.') : projectId ? t('Reference an existing ontology to begin.') : t('Create a project to begin.'), 'empty-state'));
  for (const link of links) {
    const card = element('article', undefined, 'link-card');
    card.append(element('h3', link.displayName), element('p', link.apiName));
    if (link.description) card.append(element('p', link.description));
    const row = element('div', undefined, 'endpoint-row');
    const name = (id, version) => allEndpointVersions.find(e => e.type.id === id && e.version.version === version)?.version.displayName || types.find(t => t.id === id)?.displayName || id;
    row.append(element('span', `${name(link.sourceObjectTypeId, link.sourceVersion)} · v${link.sourceVersion}`), element('i'), element('span', `${name(link.targetObjectTypeId, link.targetVersion)} · v${link.targetVersion}`));
    card.append(row, element('p', I18n.cardinality(link.cardinality)));
    card.append(element('p',`v${link.version} · ${t(link.status)} · ${t('Revision')} ${link.revision}`,'link-version-meta'));
    const history=element('div',undefined,'link-version-history');history.hidden=true;
    const versions=element('button',t('Relationship versions'),'outline-button');versions.type='button';
    versions.addEventListener('click',()=>{history.hidden=!history.hidden;if(!history.hidden)loadLinkHistory(link,history);});card.append(versions,history);$('#link-cards').append(card);
  }
  if (!links.length) $('#link-cards').append(element('div', allEndpointVersions.length ? t('Create a relationship draft and choose its endpoint versions.') : t('Create an object type before creating a relationship.'), 'empty-state'));
  if (!types.length&&!selectedLinkId) {
    $('#version-type-name').textContent='';$('#type-version-list').replaceChildren(element('p',t('No object types yet.'),'empty-state'));
    $('#live-inspector').replaceChildren(element('p', t('Definition'), 'inspector-label'), element('h2', t('Select an object type')), element('p', t('Select an object type to view its properties.')));
  }
}
// A stable grid keeps nodes readable as the live ontology grows. Edges use persisted relationships only.
function renderModelConnections() {
  const canvas = $('#type-cards');
  if (!types.length) { canvas.style.width = ''; canvas.style.height = ''; applyCanvasView(); return; }
  const columns = types.length === 1 ? 1 : types.length <= 6 ? 2 : 3;
  const width = Math.max(540, columns * 320 + 40);
  const height = Math.max(340, Math.ceil(types.length / columns) * 150 + 80);
  canvas.style.width = `${width}px`; canvas.style.height = `${height}px`;
  const layout = canvasLayout(); const positions = layout.positions;const sizes=new Map();
  [...canvas.querySelectorAll('.type-card')].forEach((card, index) => {
    const x = columns === 1 ? width / 2 : 150 + index % columns * 320;
    const y = 90 + Math.floor(index / columns) * 150 + (index % columns === 1 ? 70 : 0);
    if(!positions.has(types[index].id)) positions.set(types[index].id, {x,y});
    const position=positions.get(types[index].id); card.style.left = `${position.x}px`; card.style.top = `${position.y}px`;sizes.set(types[index].id,{width:card.offsetWidth,height:card.offsetHeight});
  });
  canvas.querySelector('.model-connections')?.remove();
  const ns = 'http://www.w3.org/2000/svg';
  const svg = document.createElementNS(ns,'svg'); svg.setAttribute('class','model-connections');
  svg.setAttribute('width',width); svg.setAttribute('height',height);svg.setAttribute('role','group'); svg.setAttribute('aria-label',t('Relationships'));
  const visibleLinks=CanvasGeometry.visibleLinks(links);
  visibleLinks.forEach((link,index) => {
    const source = positions.get(link.sourceObjectTypeId), target = positions.get(link.targetObjectTypeId);
    if (!source || !target) return;
    const group=document.createElementNS(ns,'g');group.setAttribute('class',`model-link${link.status==='DRAFT'?' draft-link':''}`);group.dataset.linkId=link.id;group.setAttribute('role','button');group.setAttribute('tabindex','0');group.setAttribute('aria-label',t('Relationship {name}',{name:link.displayName}));group.setAttribute('aria-pressed',String(selectedLinkId===link.id));
    const choose=()=>{if(!suppressNodeClick)selectLink(link.id,undefined,{reuse:true});};group.addEventListener('click',choose);group.addEventListener('keydown',event=>{if(['Enter',' '].includes(event.key)){event.preventDefault();choose();}});
    const path = document.createElementNS(ns,'path');path.setAttribute('class','link-line');
    const offset=CanvasGeometry.edgeOffset(visibleLinks,link),curve=CanvasGeometry.relationCurve(source,target,sizes.get(link.sourceObjectTypeId),sizes.get(link.targetObjectTypeId),offset,link.sourceObjectTypeId===link.targetObjectTypeId);
    path.setAttribute('d',`M ${curve.start.x} ${curve.start.y} C ${curve.c1.x} ${curve.c1.y}, ${curve.c2.x} ${curve.c2.y}, ${curve.end.x} ${curve.end.y}`);
    const markerId=`relation-arrow-${link.id}`,defs=document.createElementNS(ns,'defs'),marker=document.createElementNS(ns,'marker');
    marker.id=markerId;marker.setAttribute('viewBox','0 0 10 10');marker.setAttribute('refX','9');marker.setAttribute('refY','5');marker.setAttribute('markerWidth','10');marker.setAttribute('markerHeight','10');marker.setAttribute('orient','auto');marker.setAttribute('markerUnits','userSpaceOnUse');
    const arrow=document.createElementNS(ns,'path');arrow.setAttribute('d','M 0 0 L 10 5 L 0 10 Z');arrow.setAttribute('class','relation-arrow');marker.append(arrow);defs.append(marker);group.append(defs);path.setAttribute('marker-end',`url(#${markerId})`);
    path.classList.toggle('selected',selectedLinkId?selectedLinkId===link.id:link.sourceObjectTypeId === selectedType || link.targetObjectTypeId === selectedType);
    const hit=document.createElementNS(ns,'path');hit.setAttribute('class','link-hit');hit.setAttribute('d',path.getAttribute('d'));group.append(hit);
    const title = document.createElementNS(ns,'title'); title.textContent = `${link.displayName} · ${I18n.cardinality(link.cardinality)}`; path.append(title);group.append(path);
    const center=CanvasGeometry.cubicPoint(curve,.5),label = document.createElementNS(ns,'text');label.setAttribute('x',center.x);label.setAttribute('y',center.y-10);label.setAttribute('text-anchor','middle');label.textContent=link.status==='DRAFT'?`${link.displayName} · ${t('Draft')}`:link.displayName;label.setAttribute('class','link-label');group.append(label);
    const ends=CanvasGeometry.cardinalityEnds(link.cardinality);
    [.14,.86].forEach((at,index)=>{const point=CanvasGeometry.cubicPoint(curve,at),before=CanvasGeometry.cubicPoint(curve,at-.01),after=CanvasGeometry.cubicPoint(curve,at+.01),dx=after.x-before.x,dy=after.y-before.y,length=Math.hypot(dx,dy)||1;
      const cardinality=document.createElementNS(ns,'text');cardinality.setAttribute('class','link-cardinality');cardinality.setAttribute('x',point.x-dy/length*14);cardinality.setAttribute('y',point.y+dx/length*14);cardinality.setAttribute('text-anchor','middle');cardinality.setAttribute('dominant-baseline','middle');cardinality.textContent=ends[index];const tip=document.createElementNS(ns,'title');tip.textContent=t(index===0?'Source cardinality: {value}':'Target cardinality: {value}',{value:ends[index]});cardinality.append(tip);group.append(cardinality);
    });
    svg.append(group);
  });
  canvas.prepend(svg); applyCanvasView();
}
const inspectorVersions=new Map();
function chooseObjectVersion(versions,preferred){
 const sorted=[...versions].sort((a,b)=>b.version-a.version);
 return sorted.find(version=>version.version===Number(preferred))||sorted.find(version=>version.status==='PUBLISHED')||sorted[0];
}
function renderObjectInspector(type,versions){
 const inspector=$('#live-inspector'),key=`${ontologyId}/${type.id}`;
 inspector.replaceChildren(element('p',t('Object definition'),'inspector-label'));
 const heading=element('div',undefined,'definition-version-heading');heading.append(objectTypeIcon(type.id));
 const select=element('select');select.id='object-definition-version';select.setAttribute('aria-label',t('Object type version'));
 versions.forEach(version=>{const option=element('option',`v${version.version} · ${t(version.status)}`);option.value=version.version;select.append(option);});
 const chosen=chooseObjectVersion(versions,inspectorVersions.get(key));select.disabled=!chosen;
 heading.append(select);inspector.append(heading);const body=element('div',undefined,'definition-version-body');inspector.append(body);
 const paint=version=>{
  body.replaceChildren();if(!version){body.append(element('p',t('No versions yet.'),'empty-state'));return;}
  select.value=String(version.version);body.append(element('h2',version.displayName));
  const writable=canEditVersion(ontologies.find(o=>o.id===ontologyId)?.role,'DRAFT');
  if(version.status==='DRAFT'&&writable){const edit=element('button',t('Edit draft'),'outline-button');edit.type='button';edit.addEventListener('click',()=>openVersionEditor(ontologyId,type.id,version.version,true));body.append(edit);}

  if(version.status==='PUBLISHED'&&writable&&!versions.some(item=>item.status==='DRAFT')){
   const create=element('button',t('Create next draft'),'outline-button');create.type='button';
   create.addEventListener('click',async()=>{if(create.disabled)return;create.disabled=true;const id=ontologyId;try{const draft=await request(`${root}/${id}/object-types/${type.id}/drafts`,{method:'POST',body:JSON.stringify({expectedPublishedVersion:version.version})});inspectorVersions.set(`${id}/${type.id}`,draft.version);await selectType(type.id);await openVersionEditor(id,type.id,draft.version,true);}catch(error){message(error.message,true);create.disabled=false;}});body.append(create);
  }
  if(version.description)body.append(element('p',version.description));
  const api=element('div',undefined,'detail-meta');api.append(element('span',t('API name')),element('code',type.apiName));body.append(api);
  body.append(element('h3',`${t('Properties')} · ${version.properties.length}`));
  version.properties.forEach(property=>{const row=element('div',undefined,'property-row');row.append(element('span',property.displayName+(property.required?' *':'')),element('code',(property.type==='STRING'?`STRING (${property.maxLength??4000})`:property.type)+(property.enumValues?.length?' · '+t('Enum constraint'):'')));if(property.enumValues?.length)row.title=property.enumValues.map(option=>`${option.label} (${option.value})`).join(', ');body.append(row);});
  appendVersionComparison(body,versions,version,'OBJECT_TYPE');
 };
 paint(chosen);select.addEventListener('change',()=>{const version=chooseObjectVersion(versions,select.value);if(version){inspectorVersions.set(key,version.version);paint(version);}});
}
async function selectType(id,{reuse=false}={}) {
  if(reuse&&selectedType===id&&!selectedLinkId&&$('#live-inspector').querySelector('.definition-version-heading,.loading-state'))return;
  selectedLinkId='';delete pageRoute.link;delete pageRoute.linkVersion;
  const detailRequest=++detailRevision;
  if(pageRoute.kind==='ontology'){pageRoute.type=id;history.replaceState(null,'',pageHref(pageRoute));}
  selectedType = id; const currentOntology = ontologyId; const generation = loadId;
  $('#live-object-list').querySelectorAll('.object-item').forEach((node,index)=>{const active=node.dataset.typeId===id;node.classList.toggle('selected',active);node.setAttribute('aria-pressed',String(active));});
  $('#type-cards').querySelectorAll('.type-card').forEach(node=>{const active=node.dataset.typeId===id;node.classList.toggle('selected',active);node.setAttribute('aria-pressed',String(active));});renderModelConnections();
  const inspector = $('#live-inspector'); const type = types.find(t => t.id === id); if (!type) return;
  if(!inspector.querySelector('.definition-version-heading'))inspector.replaceChildren(element('p',t('Loading versions…'),'loading-state'));
  inspector.setAttribute('aria-busy','true');inspector.inert=true;
  $('#version-type-name').textContent=`${type.displayName} / ${type.apiName}`;I18n.clearText($('#version-message'));$('#type-version-list').replaceChildren(element('p',t('Loading versions…'),'loading-state'));
  try {
    const versions = await all(`${root}/${currentOntology}/object-types/${id}/versions`);
    if (id !== selectedType || generation !== loadId || currentOntology !== ontologyId || detailRequest !== detailRevision) return;
    renderObjectInspector(type,versions);
    $('#type-version-list').replaceChildren();
    if(!versions.length) $('#type-version-list').append(element('p',t('No versions yet.'),'empty-state'));
    const writable=canEditVersion(ontologies.find(o=>o.id===currentOntology)?.role,'DRAFT');
    const latestPublished=versions.filter(v=>v.status==='PUBLISHED').sort((a,b)=>b.version-a.version)[0];
    if(writable&&latestPublished&&!versions.some(v=>v.status==='DRAFT')){
      const create=element('button',t('Create next draft'),'outline-button');create.type='button';
      create.addEventListener('click',async()=>{
        if(create.disabled)return;create.disabled=true;
        try{const draft=await request(`${root}/${currentOntology}/object-types/${id}/drafts`,{method:'POST',body:JSON.stringify({expectedPublishedVersion:latestPublished.version})});await selectType(id);await openVersionEditor(currentOntology,id,draft.version,true);}
        catch(error){I18n.setText($('#version-message'),error.message);create.disabled=false;}
      });
      $('#type-version-list').append(create);
    }
    for (const version of versions) {
      const row = element('div', undefined, 'version-entry'); const label = element('strong', t('Version {version}',{version:version.version}));
      label.append(element('span', version.status === 'PUBLISHED' ? t('Published') : t('Draft'), `pill${version.status === 'PUBLISHED' ? ' published-pill' : ''}`));
      row.append(label, element('p', t('Revision {revision} · {count} properties',{revision:version.revision,count:version.properties.length})));
      const actions=element('div',undefined,'version-actions');
      const edit=element('button',t(version.status==='DRAFT'&&writable?'Edit draft':'View definition'),'outline-button');edit.type='button';
      edit.addEventListener('click',()=>openVersionEditor(currentOntology,id,version.version,version.status==='DRAFT'&&writable));actions.append(edit);
      if (version.status === 'DRAFT' && writable) {
        const button = element('button', t('Publish version'), 'button button-small');
        button.addEventListener('click', async () => {
          button.disabled = true;
          try { await request(`${root}/${currentOntology}/object-types/${id}/versions/${version.version}/publish`, {method:'POST', body:JSON.stringify({expectedRevision:version.revision})}); await loadModel(); }
          catch (error) { I18n.setText($('#version-message'),error.message); button.disabled = false; }
        });
        actions.append(button);
      }
      row.append(actions);
      $('#type-version-list').append(row);
    }
  } catch (error) { if (id === selectedType && generation === loadId && detailRequest === detailRevision) {$('#type-version-list').replaceChildren();inspector.replaceChildren(element('p',t(error.message),'form-error'));I18n.setText($('#version-message'),error.message);} }
  finally{if(detailRequest===detailRevision){inspector.removeAttribute('aria-busy');inspector.inert=false;}}
}
let versionEditorContext=null, versionEditorRequest=0;
function canEditVersion(role,status){return status==='DRAFT'&&['OWNER','EDITOR'].includes(role);}
function draftPayload(form, properties, revision) {
  return {expectedRevision:revision,displayName:form.elements.displayName.value,description:form.elements.description.value,properties};
}
function propertyPayload(row){
 const type=row.querySelector('.property-type').value,state=row.propertyConstraints||{},enums=type==='STRING'?(state.enumValues||[]):[];
 return {apiName:row.querySelector('.property-api').value,displayName:row.querySelector('.property-name').value,type,required:Boolean(state.required),...(state.defaultValue?{defaultValue:{...state.defaultValue}}:{}),...(['INTEGER','LONG','DECIMAL'].includes(type)&&state.numericRange?{numericRange:{...state.numericRange}}:{}),...(type==='STRING'?{maxLength:state.maxLength??4000,...(enums.length?{enumValues:enums.map(option=>({...option}))}:{})}:{})};
}
function editorProperties(container){return [...$(container).children].map(propertyPayload);}
const openingCanvasDrafts=new Set();
async function openCanvasObjectDraft(id){
 const ontology=ontologyId,key=`${ontology}/${id}`;if(openingCanvasDrafts.has(key)||$('#draft-dialog').open)return;
 openingCanvasDrafts.add(key);
 try{
  await selectType(id,{reuse:true});
  const versions=await all(`${root}/${ontology}/object-types/${id}/versions`);
  if(ontology!==ontologyId||selectedType!==id)return;
  const writable=canEditVersion(ontologies.find(o=>o.id===ontology)?.role,'DRAFT');
  let draft=versions.find(version=>version.status==='DRAFT');
  if(!draft&&writable){
   const published=chooseObjectVersion(versions);if(!published)throw new Error('No versions yet.');
   draft=await request(`${root}/${ontology}/object-types/${id}/drafts`,{method:'POST',body:JSON.stringify({expectedPublishedVersion:published.version})});
  }
  const version=draft||chooseObjectVersion(versions);if(!version)throw new Error('No versions yet.');
  if(ontology!==ontologyId||selectedType!==id)return;
  inspectorVersions.set(key,version.version);await selectType(id);await openVersionEditor(ontology,id,version.version,writable);
 }catch(error){message(error.message,true);}finally{openingCanvasDrafts.delete(key);}
}
async function openVersionEditor(ontology,type,version,editable){
  const generation=++versionEditorRequest;
  try{
    const definition=await request(`${root}/${ontology}/object-types/${type}/versions/${version}`);
    if(generation!==versionEditorRequest||ontology!==ontologyId||type!==selectedType)return;
    const form=$('#draft-form');form.reset();I18n.clearText(form.querySelector('.form-error'));
    const writable=editable&&canEditVersion(ontologies.find(o=>o.id===ontology)?.role,definition.status);
    versionEditorContext={ontology,type,version,revision:definition.revision,writable};
    I18n.setText($('#draft-dialog-title'),writable?'Edit draft':'View definition');
    $('#draft-version-meta').textContent=`${types.find(item=>item.id===type)?.apiName} · ${t('Version {version}',{version})} · ${t('Revision {revision} · {count} properties',{revision:definition.revision,count:definition.properties.length})}`;
    form.elements.displayName.value=definition.displayName;form.elements.description.value=definition.description||'';
    $('#draft-property-editor').replaceChildren();definition.properties.forEach(property=>propertyRow('#draft-property-editor',property));
    form.querySelectorAll('input,textarea,select').forEach(node=>node.disabled=!writable||Boolean(node.closest('[hidden]')));
    form.querySelectorAll('.remove-property').forEach(node=>node.hidden=!writable);form.querySelectorAll('.enum-config button').forEach(node=>{node.disabled=!writable;node.hidden=!writable;});
    $('#add-draft-property').hidden=!writable;form.querySelector('[type=submit]').hidden=!writable;form.querySelector('[type=submit]').disabled=!writable;
    $('#draft-dialog').showModal();
  }catch(error){I18n.setText($('#version-message'),error.message);}
}
const ontologyTabIds={objects:'objects-tab',relationships:'links-tab',versions:'versions-tab',permissions:'permissions-tab'};
const tabs=Object.values(ontologyTabIds).map(id=>document.getElementById(id));
function activate(tab,persist=true){
 const view=Object.keys(ontologyTabIds).find(key=>ontologyTabIds[key]===tab.id);if(!view)return;if(view!=='objects')clearCanvasPan();
 ++ontologyAccessRequest;pageRoute.view=view;
 tabs.forEach(item=>{const active=item===tab;item.setAttribute('aria-selected',String(active));item.tabIndex=active?0:-1;document.getElementById(item.getAttribute('aria-controls')).hidden=!active;item.href=pageHref({...pageRoute,view:Object.keys(ontologyTabIds).find(key=>ontologyTabIds[key]===item.id)});});
 $('#canvas-navigation-hint').hidden=view!=='objects';$('#model-editor').classList.toggle('permissions-view',view==='permissions');$('#model-editor').classList.toggle('releases-view',view==='versions');
 if(persist&&pageRoute.kind==='ontology'){const href=pageHref(pageRoute);if(href!==location.pathname+location.search)history.pushState(null,'',href);}
 if(view==='permissions')loadOntologyAccess();
 if(view==='versions')loadOntologyReleases();
}
tabs.forEach((tab,index)=>{
 tab.addEventListener('click',event=>{if(event.button!==0||event.metaKey||event.ctrlKey||event.shiftKey||event.altKey)return;event.preventDefault();activate(tab);});
 tab.addEventListener('keydown',event=>{const next=event.key==='ArrowRight'?(index+1)%tabs.length:event.key==='ArrowLeft'?(index+tabs.length-1)%tabs.length:event.key==='Home'?0:event.key==='End'?tabs.length-1:-1;if(next>=0){event.preventDefault();activate(tabs[next]);tabs[next].focus();}});
});
function propertyConstraintSummary(type,state){
 const parts=[];if(state.required)parts.push(t('Required'));if(state.defaultValue)parts.push(t('Default: {value}',{value:state.defaultValue.value===''?t('Empty string'):state.defaultValue.value}));if(type==='STRING'){parts.push(`≤${state.maxLength??4000}`);if(state.enumValues?.length)parts.push(t('Enum: {count}',{count:state.enumValues.length}));}if(['INTEGER','LONG','DECIMAL'].includes(type)&&state.numericRange)parts.push(NumericConstraints.summary(state.numericRange));if(type==='ATTACHMENT')parts.push('HTTP(S) URL');return parts.join(' · ')||t('No constraints');
}
function refreshPropertyConstraints(row){const type=row.querySelector('.property-type').value,button=row.querySelector('.property-constraints');button.textContent=propertyConstraintSummary(type,row.propertyConstraints);button.title=t('Edit constraints');}
function propertyRow(container='#property-editor',property){
 if($(container).children.length>=256)return;const row=element('div',undefined,'property-edit-row');
 row.innerHTML='<label><span data-i18n="API name">API 名称</span><input class="property-api" required maxlength="128" pattern="[a-z][a-z0-9_]*" placeholder="risk_level"></label><label><span data-i18n="Display name">显示名称</span><input class="property-name" required maxlength="256" placeholder="风险等级"></label><label><span data-i18n="Type">类型</span><select class="property-type"><option>STRING</option><option>TEXT</option><option value="ATTACHMENT" data-i18n="Attachment">附件</option><option>BOOLEAN</option><option>INTEGER</option><option>LONG</option><option>DECIMAL</option><option>DATE</option><option>TIMESTAMP</option></select></label><button type="button" class="property-constraints outline-button"></button><button type="button" class="remove-property" aria-label="移除属性" data-i18n-aria-label="Remove property">×</button>';
 row.propertyConstraints={defaultValue:property?.defaultValue?{...property.defaultValue}:null,numericRange:property?.numericRange?{...property.numericRange}:null,required:Boolean(property?.required),maxLength:property?.maxLength??4000,enumValues:(property?.enumValues||[]).map(option=>({...option}))};
 if(property){row.querySelector('.property-api').value=property.apiName;row.querySelector('.property-name').value=property.displayName;row.querySelector('.property-type').value=property.type;}
 row.querySelector('.remove-property').addEventListener('click',()=>{if($(container).children.length>1)row.remove();});
 row.querySelector('.property-type').addEventListener('change',()=>{row.propertyConstraints.defaultValue=null;refreshPropertyConstraints(row);});row.querySelector('.property-constraints').addEventListener('click',()=>openPropertyConstraints(row));
 $(container).append(row);I18n.apply(row);refreshPropertyConstraints(row);return row;
}
let propertyConstraintContext=null;
function addConstraintOption(option){
 const list=$('#constraint-enum-options');if(list.children.length>=200)return;const row=element('div',undefined,'enum-option-row'),code=element('input',undefined,'enum-value'),label=element('input',undefined,'enum-label'),remove=element('button','×','small-action');
 code.value=option?.value||'';label.value=option?.label||'';code.maxLength=128;label.maxLength=256;code.required=label.required=true;code.placeholder=t('Option code');label.placeholder=t('Option label');code.setAttribute('aria-label',t('Option code'));label.setAttribute('aria-label',t('Option label'));remove.type='button';remove.setAttribute('aria-label',t('Remove option'));remove.addEventListener('click',()=>row.remove());row.append(code,label,remove);list.append(row);
}
function updateDefaultField(){const form=$('#property-constraints-form');$('#constraint-default-field').hidden=!form.elements.defaultEnabled.checked;form.elements.defaultLiteral.disabled=!form.elements.defaultEnabled.checked||propertyConstraintContext.readOnly;}
function updateConstraintFields(){
 const form=$('#property-constraints-form'),type=propertyConstraintContext.type,isString=type==='STRING',enabled=isString&&form.elements.enumEnabled.checked;
 const numeric=['INTEGER','LONG','DECIMAL'].includes(type);$('#constraint-numeric-fields').hidden=!numeric;for(const name of ['minimum','maximum','minimumInclusive','maximumInclusive'])form.elements[name].disabled=!numeric;
 $('#constraint-string-fields').hidden=!isString;form.elements.maxLength.disabled=!isString;form.elements.enumEnabled.disabled=!isString;$('#constraint-enum-fields').hidden=!enabled;
 $('#constraint-enum-options').querySelectorAll('input').forEach(input=>input.disabled=!enabled);if(enabled&&!$('#constraint-enum-options').children.length)addConstraintOption();
}
function openPropertyConstraints(row){
 const type=row.querySelector('.property-type').value,state=row.propertyConstraints,form=$('#property-constraints-form'),readOnly=row.querySelector('.property-type').disabled;
 propertyConstraintContext={row,type,readOnly};form.reset();const defaultInput=runtimeInput({type,displayName:t('Default value'),required:false},state.defaultValue?.value);if(type==='STRING')defaultInput.removeAttribute('maxlength');defaultInput.name='defaultLiteral';defaultInput.autocomplete='off';form.elements.defaultLiteral.replaceWith(defaultInput);form.elements.defaultEnabled.disabled=readOnly;form.elements.defaultEnabled.checked=Boolean(state.defaultValue);form.elements.defaultLiteral.value=state.defaultValue?.value??'';updateDefaultField();form.elements.required.disabled=readOnly;I18n.clearText(form.querySelector('.form-error'));$('#constraint-property-meta').textContent=`${row.querySelector('.property-name').value||row.querySelector('.property-api').value} · ${type}`;
 form.elements.minimum.value=state.numericRange?.minimum??'';form.elements.maximum.value=state.numericRange?.maximum??'';form.elements.minimumInclusive.checked=state.numericRange?.minimumInclusive!==false;form.elements.maximumInclusive.checked=state.numericRange?.maximumInclusive!==false;
 form.elements.required.checked=state.required;form.elements.maxLength.value=state.maxLength??4000;form.elements.enumEnabled.checked=Boolean(state.enumValues?.length);$('#constraint-enum-options').replaceChildren();(state.enumValues||[]).forEach(addConstraintOption);
 $('#constraint-attachment-note').hidden=type!=='ATTACHMENT';updateConstraintFields();form.querySelectorAll('input').forEach(input=>{if(readOnly)input.disabled=true;});form.querySelectorAll('button:not(#constraint-cancel)').forEach(button=>button.disabled=readOnly);form.querySelector('[type=submit]').hidden=readOnly;$('#property-constraints-dialog').showModal();
}
$('#property-constraints-form [name=defaultEnabled]').addEventListener('change',updateDefaultField);
$('#constraint-add-option').addEventListener('click',()=>addConstraintOption());$('#property-constraints-form [name=enumEnabled]').addEventListener('change',updateConstraintFields);$('#constraint-cancel').addEventListener('click',()=>$('#property-constraints-dialog').close());
submit('#property-constraints-form',async form=>{
 const {row,type,readOnly}=propertyConstraintContext;if(readOnly)return false;const enabled=type==='STRING'&&form.elements.enumEnabled.checked,options=enabled?[...$('#constraint-enum-options').children].map(line=>({value:line.querySelector('.enum-value').value,label:line.querySelector('.enum-label').value})):[];
 if(enabled&&!options.length)throw new Error(t('At least one enum option is required.'));const maxLength=Number(form.elements.maxLength.value),codes=new Set();
 for(const option of options){if(!option.value.trim()||option.value!==option.value.trim()||codes.has(option.value))throw new Error(t('Enum codes must be nonblank and unique.'));if(option.value.length>maxLength)throw new Error(t('Enum code exceeds maxLength: ')+row.querySelector('.property-api').value);codes.add(option.value);}
 const numericRange=NumericConstraints.parse(type,form.elements.minimum.value,form.elements.maximum.value,form.elements.minimumInclusive.checked,form.elements.maximumInclusive.checked);
 const proposed={type,numericRange,required:form.elements.required.checked,maxLength:type==='STRING'?maxLength:4000,enumValues:options};const defaultValue=form.elements.defaultEnabled.checked?PropertyDefaults.validate(proposed,form.elements.defaultLiteral.value):null;
 row.propertyConstraints={...proposed,defaultValue};refreshPropertyConstraints(row);
},{reset:false});
document.querySelectorAll('[data-dialog]').forEach(button => button.addEventListener('click', () => {
  const dialog = document.getElementById(button.dataset.dialog); I18n.clearText(dialog.querySelector('.form-error'));
  if(dialog.id==='link-dialog')prepareLinkDialog();
  if(dialog.id==='project-dialog')prepareProjectOwner();
  if(dialog.id==='ontology-dialog')prepareOntologyOwner();
  if(dialog.id==='team-manage-dialog')loadTeamMembers();
  dialog.showModal();
}));
document.querySelectorAll('dialog').forEach(dialog=>dialog.addEventListener('close',()=>{const feedback=$('#operation-feedback');if(dialog.contains(feedback))document.body.append(feedback);}));
document.querySelectorAll('dialog .dialog-close').forEach(button => button.addEventListener('click', () => button.closest('dialog').close()));
const submittingForms=new WeakSet();
function submit(formId, action, {reset=true}={}) {
  $(formId).addEventListener('submit', async event => {
    event.preventDefault(); const form = event.target;if(submittingForms.has(form))return;submittingForms.add(form);form.setAttribute('aria-busy','true'); const button = form.querySelector('[type="submit"]'); const dialog = form.closest('dialog');
    const close = dialog?.querySelector('.dialog-close'); const preventClose = event => event.preventDefault();
    button.classList.add('operation-busy');button.setAttribute('aria-busy','true');button.disabled = true; if(close)close.disabled = true; dialog?.addEventListener('cancel', preventClose); I18n.clearText(form.querySelector('.form-error'));
    try { const keepOpen = await action(form) === false; if (!keepOpen) dialog?.close(); if(reset)form.reset(); }
    catch (error) { I18n.setText(form.querySelector('.form-error'),error.message); }
    finally { button.classList.remove('operation-busy');button.removeAttribute('aria-busy');submittingForms.delete(form);form.removeAttribute('aria-busy');button.disabled = formId==='#reference-form'&&!form.querySelector('select').value; if(formId==='#project-settings-form')button.disabled=settingsProject?.role!=='OWNER';if(formId==='#project-transfer-form')button.disabled=settingsProject?.role!=='OWNER'||form.querySelector('[name=destination]').options.length<2;if(close)close.disabled = false; dialog?.removeEventListener('cancel', preventClose); }
  });
}
submit('#ontology-form', async form => {
  const body=Object.fromEntries(new FormData(form));if(!body.ownerTeamId){delete body.ownerTeamId;delete body.teamAccess;}if(body.referenceProject)body.projectId=projectId;delete body.referenceProject;
  const created = await request('/api/v1/ontologies', {method:'POST', body:JSON.stringify(body)});
  go({kind:'ontology',id:created.id,space:body.ownerTeamId||'personal'});
});
submit('#object-form', async form => {
  const payload = Object.fromEntries(new FormData(form));
  payload.properties = editorProperties('#property-editor');
  const created = await request(`${root}/${ontologyId}/object-types`, {method:'POST', body:JSON.stringify(payload)});
  selectedType = created.id; await loadModel();
});
$('#add-draft-property').addEventListener('click',()=>{if(versionEditorContext?.writable)propertyRow('#draft-property-editor');});
submit('#draft-form',async form=>{
  const context=versionEditorContext;
  if(!context?.writable||context.ontology!==ontologyId)throw new Error('Only editors can edit drafts.');
  await request(`${root}/${context.ontology}/object-types/${context.type}/versions/${context.version}`,{method:'PUT',body:JSON.stringify(draftPayload(form,editorProperties('#draft-property-editor'),context.revision))});
  await loadModel();
}, {reset:false});
submit('#link-form',async form=>{
  const context=linkEditorContext;
  if(context&&(!context.writable||context.ontology!==ontologyId))throw new Error('Only editors can edit drafts.');
  const payload=linkDefinitionPayload(Object.fromEntries(new FormData(form)),context);
  if(context){await request(`${root}/${context.ontology}/link-types/${context.id}/versions/${context.version}`,{method:'PUT',body:JSON.stringify(payload)});}
  else {const created=await request(`${root}/${ontologyId}/link-types/drafts`,{method:'POST',body:JSON.stringify(payload)});selectedLinkId=created.id;selectedType='';pageRoute.type=null;pageRoute.link=created.id;pageRoute.linkVersion=created.version;}
  await loadModel();
},{reset:false});
$('#add-property').addEventListener('click',()=>propertyRow()); propertyRow();
$('#type-filter').addEventListener('input', renderModel);

$('#sign-out').addEventListener('click',async()=>{try{await ontologyAuth.logout();}catch(error){message(error.message,true);}});
submit('#project-form',async form=>{
  const body=Object.fromEntries(new FormData(form));if(!body.ownerTeamId){delete body.ownerTeamId;delete body.teamAccess;}
  const created=await request('/api/v1/projects',{method:'POST',body:JSON.stringify(body)});go({kind:'project',id:created.id,space:created.ownerTeamId||'personal'});
});
async function loadMembers(){
  const memberRequest=++memberDetailRequest;const selectedProject=projectId;
  const list=$('#member-list');list.replaceChildren(element('p',t('Loading members…'),'loading-state'));
  try{
    const [project,members]=await Promise.all([request(`/api/v1/projects/${selectedProject}`),request(`/api/v1/projects/${selectedProject}/members`)]);if(memberRequest!==memberDetailRequest||selectedProject!==projectId||pageRoute.tab!=='members')return;allProjects=allProjects.map(p=>p.id===project.id?project:p);list.replaceChildren();const canManage=project.role==='OWNER';$('#member-form').hidden=!canManage;
    if(!members.length) list.append(element('p',t('No members yet.'),'empty-state'));
    for(const member of members){
      const row=element('div',undefined,'member-row');const identity=element('div',`${member.displayName} · ${member.email}`,'member-identity');
      identity.append(element('small',`${I18n.role(member.role)} · ${t(({PERSONAL_OWNER:'Personal owner',TEAM_OWNER:'Team ownership',TEAM_BASE:'Inherited from team',DIRECT:'Direct grant'})[member.source])}`));row.append(identity);
      if(canManage&&member.directRole){
        const controls=element('div',undefined,'member-controls');const select=roleSelect(['VIEWER','EDITOR'],member.directRole,I18n.role);select.setAttribute('aria-label',`${t('Direct permission')}: ${member.displayName}`);
        select.addEventListener('change',()=>projectMemberAction('PATCH',member.accountId,{role:select.value}));
        const remove=element('button',t('Remove grant'),'small-action');remove.type='button';remove.addEventListener('click',()=>projectMemberAction('DELETE',member.accountId,undefined,`${member.displayName} · ${member.email}`));controls.append(select,remove);row.append(controls);
      }
      list.append(row);
    }
    list.append(element('p',t('Removing a direct grant does not remove inherited team access.'),'team-removal-note'));
  }catch(error){if(memberRequest===memberDetailRequest&&selectedProject===projectId&&pageRoute.tab==='members')list.replaceChildren(element('p',t(error.message),'form-error'));}
}
async function projectMemberAction(method,account,body,target){
  if(method==='DELETE'&&!await confirmAction('Remove grant',target||account,'Only this direct project grant is removed. Ownership and inherited team access remain. Ontology permissions are unchanged.'))return;
  try{await request(`/api/v1/projects/${projectId}/members/${account}`,{method,...(body?{body:JSON.stringify(body)}:{})});await refreshProjectDetail();}
  catch(error){I18n.setText($('#member-form .form-error'),error.message);await loadMembers();}
}
submit('#member-form',async form=>{await request(`/api/v1/projects/${projectId}/members`,{method:'POST',body:JSON.stringify(Object.fromEntries(new FormData(form)))});await loadMembers();return false;});
window.addEventListener('languagechange',()=>{
  updateModelHeading();renderSpaces();renderProjects();$('#project-select').value=projectId;
  renderResourceLists();renderModel();if(selectedLinkId)selectLink(selectedLinkId,pageRoute.linkVersion);else if(selectedType)selectType(selectedType);renderOwnership();updatePageNavigation();if(pageRoute.kind==='project'&&allProjects.some(p=>p.id===projectId))renderProjectDetail(allProjects.find(p=>p.id===projectId),ontologies);if(pageRoute.kind==='project'&&pageRoute.tab==='members')loadMembers();if(pageRoute.kind==='project'&&pageRoute.tab==='references')loadReferences();if(pageRoute.kind==='project'&&pageRoute.tab==='data-space')loadActiveProjectTab();if(pageRoute.kind==='project'&&pageRoute.tab==='settings'&&settingsProject)translateSettingsMeta();if(pageRoute.kind==='ontology'){activate(document.getElementById(ontologyTabIds[pageRoute.view]),false);}if($('#team-manage-dialog').open)loadTeamMembers();
});
function roleSelect(roles,current,label){const select=element('select');for(const role of roles){const option=element('option',label(role));option.value=role;select.append(option);}select.value=current;return select;}
function prepareProjectOwner(){
  const select=$('#new-project-owner');select.replaceChildren();const personal=element('option',`${t('Personal project')} / ${currentAccount.displayName}`);personal.value='';select.append(personal);
  for(const team of teams.filter(team=>team.role==='OWNER')){const option=element('option',`${t('Team project')} / ${team.name}`);option.value=team.id;select.append(option);}
  select.value=teams.some(team=>team.id===spaceId&&team.role==='OWNER')?spaceId:'';$('#new-team-access').hidden=!select.value;
}
$('#new-project-owner').addEventListener('change',event=>$('#new-team-access').hidden=!event.target.value);
$('#space-select').addEventListener('change',event=>go({kind:pageRoute.kind==='project'||pageRoute.kind==='project-list'?'project-list':'ontology-list',space:event.target.value}));
submit('#team-form',async form=>{const team=await request('/api/v1/teams',{method:'POST',body:JSON.stringify(Object.fromEntries(new FormData(form)))});go({kind:pageRoute.kind==='project'||pageRoute.kind==='project-list'?'project-list':'ontology-list',space:team.id});});
const teamRole=role=>t(role==='OWNER'?'Team owner':'Team member');
async function loadTeamMembers(){
  const detail=++teamDetailRequest;
  const list=$('#team-member-list');const team=teams.find(team=>team.id===spaceId);if(!team)return;
  $('#team-member-form').hidden=team.role!=='OWNER';list.replaceChildren(element('p',t('Loading members…'),'loading-state'));
  try{
    const members=await request(`/api/v1/teams/${team.id}/members`);if(detail!==teamDetailRequest||team.id!==spaceId)return;list.replaceChildren();const owners=members.filter(member=>member.role==='OWNER').length;
    $('#leave-team').disabled=team.role==='OWNER'&&owners===1;
    if(!members.length) list.append(element('p',t('No members yet.'),'empty-state'));
    for(const member of members){
      const row=element('div',undefined,'member-row');const identity=element('div',`${member.displayName} · ${member.email}`,'member-identity');identity.append(element('small',teamRole(member.role)));row.append(identity);
      if(team.role==='OWNER'){
        const controls=element('div',undefined,'member-controls');const select=roleSelect(['MEMBER','OWNER'],member.role,teamRole);select.setAttribute('aria-label',`${t('Access')}: ${member.displayName}`);select.disabled=member.role==='OWNER'&&owners===1;
        select.addEventListener('change',()=>teamMemberAction('PATCH',member.accountId,{role:select.value}));
        const remove=element('button',t('Remove member'),'small-action');remove.disabled=member.role==='OWNER'&&owners===1;remove.addEventListener('click',()=>teamMemberAction('DELETE',member.accountId,undefined,`${member.displayName} · ${member.email}`));controls.append(select,remove);row.append(controls);
      }
      list.append(row);
    }
  }catch(error){list.replaceChildren(element('p',t(error.message),'form-error'));}
}
async function teamMemberAction(method,account,body,target){
  if(method==='DELETE'&&!await confirmAction(account===currentAccount.id?'Leave team':'Remove member',target||currentAccount.displayName,'Team membership and direct grants on team projects are removed. Access inherited through this team ends. Team resources are retained; other independent grants may still provide access.'))return;
  const team=spaceId;const dialog=$('#team-manage-dialog');const controls=[...dialog.querySelectorAll('button,select')].map(control=>[control,control.disabled]);
  I18n.clearText($('.team-operation-error'));controls.forEach(([control])=>control.disabled=true);
  try{
    await request(`/api/v1/teams/${team}/members/${account}`,{method,...(body?{body:JSON.stringify(body)}:{})});
    if(method==='DELETE'&&account===currentAccount.id){go({kind:'ontology-list',space:'personal'});return;}
    await loadProjects();if(!teams.some(item=>item.id===team))dialog.close();
  }catch(error){I18n.setText($('.team-operation-error'),error.message);}
  finally{for(const [control,disabled] of controls)if(control.isConnected)control.disabled=disabled;if(dialog.open)await loadTeamMembers();}
}
$('#leave-team').addEventListener('click',()=>teamMemberAction('DELETE',currentAccount.id));
submit('#team-member-form',async form=>{await request(`/api/v1/teams/${spaceId}/members`,{method:'POST',body:JSON.stringify(Object.fromEntries(new FormData(form)))});await loadTeamMembers();return false;});
function translateSettingsMeta(){
 if(!settingsProject)return;
 $('#settings-project-id').textContent=`${t('Project ID')}: ${projectId}`;$('#settings-owner').textContent=`${t(settingsProject.ownerType==='TEAM'?'Team project':'Personal project')} / ${settingsProject.ownerName}`;
 for(const option of $('#project-transfer-form [name="destination"]').options){option.textContent=!option.value?t('Select a new owner you manage.'):option.value==='personal'?`${t('Personal project')} / ${currentAccount.displayName}`:`${t('Team project')} / ${teams.find(team=>team.id===option.value)?.name||''}`;}
}
async function loadProjectSettings(){
  const selectedProject=projectId;const detail=++settingsRequest;settingsProject=undefined;$('#project-transfer-form').reset();
  const panel=$('#project-settings-panel');I18n.clearText($('#settings-save-status'));$('#project-settings-fields').disabled=true;$('#project-transfer-fields').disabled=true;
  panel.querySelectorAll('[type="submit"]').forEach(button=>button.disabled=true);panel.querySelectorAll('.form-error').forEach(node=>I18n.clearText(node));
  try{
    const fresh=await request(`/api/v1/projects/${selectedProject}`);if(detail!==settingsRequest||selectedProject!==projectId||pageRoute.tab!=='settings')return;settingsProject=fresh;
    allProjects=allProjects.map(p=>p.id===fresh.id?fresh:p);const canManage=fresh.role==='OWNER';
    const form=$('#project-settings-form');form.elements.name.value=fresh.name;form.elements.description.value=fresh.description||'';form.elements.teamAccess.value=fresh.teamAccess;
    $('#settings-team-access').hidden=fresh.ownerType!=='TEAM';$('#settings-project-id').textContent=`${t('Project ID')}: ${projectId}`;
    $('#settings-owner').textContent=`${t(fresh.ownerType==='TEAM'?'Team project':'Personal project')} / ${fresh.ownerName}`;
    $('#settings-readonly-note').hidden=canManage;$('#project-transfer-section').hidden=!canManage;$('#project-settings-fields').disabled=!canManage;$('#project-transfer-fields').disabled=!canManage;
    const select=$('#project-transfer-form [name="destination"]');select.replaceChildren();const placeholder=element('option',t('Select a new owner you manage.'));placeholder.value='';select.append(placeholder);
    if(canManage){
      if(fresh.ownerAccountId!==currentAccount.id){const option=element('option',`${t('Personal project')} / ${currentAccount.displayName}`);option.value='personal';select.append(option);}
      for(const team of teams.filter(team=>team.role==='OWNER'&&team.id!==fresh.ownerTeamId)){const option=element('option',`${t('Team project')} / ${team.name}`);option.value=team.id;select.append(option);}
    }
    form.querySelector('[type="submit"]').disabled=!canManage;$('#project-transfer-form [type="submit"]').disabled=!canManage||select.options.length<2;
  }catch(error){if(detail===settingsRequest&&selectedProject===projectId&&pageRoute.tab==='settings')I18n.setText(panel.querySelector('.form-error'),error.message);}
}
submit('#project-settings-form',async form=>{
  if(settingsProject?.role!=='OWNER')throw new Error('Only project owners can change settings.');
  const body=Object.fromEntries(new FormData(form));if(settingsProject.ownerType!=='TEAM')delete body.teamAccess;body.expectedRevision=settingsProject.revision;
  await request(`/api/v1/projects/${projectId}`,{method:'PATCH',body:JSON.stringify(body)});await refreshProjectDetail();I18n.clearText($('#settings-save-status'));
}, {reset:false});
submit('#project-transfer-form',async form=>{
  if(settingsProject?.role!=='OWNER')throw new Error('Only project owners can change settings.');
  const destination=form.elements.destination.value;const body={expectedRevision:settingsProject.revision};
  if(destination==='personal')body.ownerAccountId=currentAccount.id;else body.ownerTeamId=destination;
  const changed=await request(`/api/v1/projects/${projectId}/transfer`,{method:'POST',body:JSON.stringify(body)});go({kind:'project',id:changed.id,space:changed.ownerTeamId||'personal',tab:'settings'});
}, {reset:false});

// Native disclosure menus retain keyboard navigation and close after choosing an action.
const contextMenus = [...document.querySelectorAll('.context-menu')];
contextMenus.forEach(menu => {
  menu.addEventListener('toggle', () => { if(menu.open) contextMenus.forEach(other => { if(other !== menu) other.open = false; }); });
  menu.querySelectorAll('button').forEach(button => button.addEventListener('click', () => menu.open = false));
});
document.addEventListener('click', event => { contextMenus.forEach(menu => { if(!menu.contains(event.target)) menu.open = false; }); });
document.addEventListener('keydown', event => { if(event.key === 'Escape') contextMenus.forEach(menu => { if(menu.open) { menu.open = false; menu.querySelector('summary').focus(); } }); });

function applyCanvasView() {
  const {view} = canvasLayout();
  $('#type-cards').style.transform = `translate(${view.x}px,${view.y}px) scale(${view.scale})`;
  $('#canvas-zoom').value = `${Math.round(view.scale*100)}%`;
  $('#canvas-zoom-out').disabled = view.scale <= .4;
  $('#canvas-zoom-in').disabled = view.scale >= 2;
}
const canvasViewport = $('.model-canvas-scroll');
let canvasGesture;
function clearCanvasPan(){
 if(canvasGesture)endCanvasGesture({pointerId:canvasGesture.pointer,type:'pointercancel'});
 canvasViewport.classList.remove('is-panning');
}
window.addEventListener('blur',clearCanvasPan);
document.addEventListener('keydown',event=>{if(event.key==='Escape'&&canvasGesture?.linkSource){event.preventDefault();clearCanvasPan();}});
document.addEventListener('visibilitychange',()=>{if(document.hidden)clearCanvasPan();});
function connectionTargetAt(x,y){return document.elementFromPoint(x,y)?.closest('.model-canvas>.type-card')?.dataset.typeId||null;}
function drawConnectionPreview(x,y){
 const gesture=canvasGesture;if(!gesture?.linkSource)return;
 const source=canvasViewport.querySelector(`[data-type-id="${gesture.linkSource}"] .link-handle`);if(!source)return;
 const origin=source.getBoundingClientRect(),rect=canvasViewport.getBoundingClientRect();
 let svg=canvasViewport.querySelector('.link-drag-preview');
 if(!svg){svg=document.createElementNS('http://www.w3.org/2000/svg','svg');svg.setAttribute('class','link-drag-preview');svg.setAttribute('aria-hidden','true');svg.append(document.createElementNS('http://www.w3.org/2000/svg','path'));canvasViewport.append(svg);}
 const sx=origin.left+origin.width/2-rect.left,sy=origin.top+origin.height/2-rect.top,tx=x-rect.left,ty=y-rect.top;
 svg.querySelector('path').setAttribute('d',`M ${sx} ${sy} C ${sx+50} ${sy}, ${tx-50} ${ty}, ${tx} ${ty}`);
 const target=connectionTargetAt(x,y);
 canvasViewport.querySelectorAll('.type-card').forEach(card=>card.classList.toggle('link-drop-target',card.dataset.typeId===target&&CanvasGeometry.canConnect(gesture.linkSource,target)));
}
function openCanvasRelationship(sourceId,targetId){
 if(!['OWNER','EDITOR'].includes(ontologies.find(o=>o.id===ontologyId)?.role))return;
 prepareLinkDialog();const form=$('#link-form');
 const endpoint=id=>allEndpointVersions.find(entry=>entry.type.id===id&&entry.version.status==='PUBLISHED')||allEndpointVersions.find(entry=>entry.type.id===id);
 const source=endpoint(sourceId),target=endpoint(targetId);if(!source)return;
 form.elements.sourceEndpoint.value=`${source.type.id}/${source.version.version}`;
 if(target)form.elements.targetEndpoint.value=`${target.type.id}/${target.version.version}`;
 $('#link-dialog').showModal();form.elements.apiName.focus();
}
canvasViewport.addEventListener('contextmenu',event=>event.preventDefault());
canvasViewport.addEventListener('pointerdown', event => {
  if(!ontologyId||canvasGesture||event.target.closest('.model-link,.object-type-icon')) return;
  const card = event.target.closest('.type-card');
  if(event.button===0&&event.target.closest('.link-handle')){
    event.preventDefault();canvasGesture={pointer:event.pointerId,linkSource:card.dataset.typeId,ontology:ontologyId,start:{x:event.clientX,y:event.clientY},moved:false};
    canvasViewport.setPointerCapture(event.pointerId);canvasViewport.classList.add('is-connecting');drawConnectionPreview(event.clientX,event.clientY);return;
  }
  const mode=CanvasGeometry.dragMode(!!card,event.button);if(!mode)return;
  if(mode==='pan'){event.preventDefault();canvasViewport.focus({preventScroll:true});canvasViewport.classList.add('is-panning');}
  canvasGesture = {pointer:event.pointerId,pan:mode==='pan',id:mode==='node'?card.dataset.typeId:undefined,start:{x:event.clientX,y:event.clientY},last:{x:event.clientX,y:event.clientY},moved:false};
  if(mode==='pan')canvasViewport.setPointerCapture(event.pointerId);
});
canvasViewport.addEventListener('pointerleave',()=>{if(canvasGesture&&!canvasGesture.moved&&!canvasGesture.pan&&!canvasGesture.linkSource)canvasGesture=undefined;});
canvasViewport.addEventListener('pointermove', event => {
  const gesture=canvasGesture; if(!gesture || gesture.pointer!==event.pointerId) return;
  if(gesture.linkSource){gesture.moved=gesture.moved||Math.hypot(event.clientX-gesture.start.x,event.clientY-gesture.start.y)>=4;drawConnectionPreview(event.clientX,event.clientY);return;}
  if(!gesture.moved && Math.hypot(event.clientX-gesture.start.x,event.clientY-gesture.start.y)<4) return;
  if(!gesture.moved)canvasViewport.setPointerCapture(event.pointerId);
  const previous=gesture.moved?gesture.last:gesture.start; gesture.moved=true;
  const delta={x:event.clientX-previous.x,y:event.clientY-previous.y}; gesture.last={x:event.clientX,y:event.clientY};
  const layout=canvasLayout();
  if(gesture.id) { layout.positions.set(gesture.id,CanvasGeometry.moveNode(layout.positions.get(gesture.id),delta,layout.view.scale)); renderModelConnections(); }
  else {layout.view.x+=delta.x;layout.view.y+=delta.y;applyCanvasView();}
  canvasViewport.classList.add('is-dragging');
});
function endCanvasGesture(event) {
  if(!canvasGesture || canvasGesture.pointer!==event.pointerId) return;
  const gesture=canvasGesture; canvasGesture=undefined;
  canvasViewport.classList.remove('is-dragging','is-panning');
  if(canvasViewport.hasPointerCapture(event.pointerId))canvasViewport.releasePointerCapture(event.pointerId);
  if(gesture.linkSource){
    const target=event.type==='pointerup'?connectionTargetAt(event.clientX,event.clientY):null;
    canvasViewport.querySelector('.link-drag-preview')?.remove();canvasViewport.querySelectorAll('.link-drop-target').forEach(node=>node.classList.remove('link-drop-target'));canvasViewport.classList.remove('is-connecting');
    suppressNodeClick=true;setTimeout(()=>suppressNodeClick=false,0);
    if(gesture.moved&&gesture.ontology===ontologyId&&CanvasGeometry.canConnect(gesture.linkSource,target))openCanvasRelationship(gesture.linkSource,target);
    return;
  }
  if(gesture.moved||gesture.pan){suppressNodeClick=true;setTimeout(()=>suppressNodeClick=false,0);}
  else if(gesture.id && event.type==='pointerup'){suppressNodeClick=true;selectType(gesture.id,{reuse:true});setTimeout(()=>suppressNodeClick=false,0);}
}
['pointerup','pointercancel','lostpointercapture'].forEach(name=>canvasViewport.addEventListener(name,endCanvasGesture));
function zoomCanvas(factor,point) {
  const layout=canvasLayout(); const rect=canvasViewport.getBoundingClientRect();
  layout.view=CanvasGeometry.zoomAt(layout.view,layout.view.scale*factor,point||{x:rect.width/2,y:rect.height/2});applyCanvasView();
}
canvasViewport.addEventListener('wheel',event=>{
  const delta=CanvasGeometry.wheelZoomDelta(event);if(!ontologyId||delta===null)return; event.preventDefault(); const rect=canvasViewport.getBoundingClientRect();
  zoomCanvas(Math.exp(-Math.max(-100,Math.min(100,delta))*.002),{x:event.clientX-rect.left,y:event.clientY-rect.top});
},{passive:false});
$('#canvas-zoom-in').addEventListener('click',()=>zoomCanvas(1.2));
$('#canvas-zoom-out').addEventListener('click',()=>zoomCanvas(1/1.2));
$('#canvas-reset').addEventListener('click',()=>{const revision=canvasLayout().revision;canvasLayouts.set(ontologyId,{positions:new Map(),view:{x:0,y:0,scale:1},revision});renderModel();applyCanvasView();});
$('#canvas-save').addEventListener('click',async()=>{
 const button=$('#canvas-save');if(button.disabled||!ontologyId)return;
 const id=ontologyId,layout=canvasLayout();button.disabled=true;
 try{const saved=await request(`${root}/${id}/canvas-layout`,{method:'PUT',body:JSON.stringify({layout:{positions:Object.fromEntries(layout.positions),view:{...layout.view}},expectedRevision:layout.revision||0})});layout.revision=saved.revision;message('Canvas layout saved.');}
 catch(error){message(error.message,true);}finally{button.disabled=false;}
});
canvasViewport.addEventListener('keydown',event=>{
  if(event.target!==canvasViewport)return;
  const delta={ArrowLeft:[40,0],ArrowRight:[-40,0],ArrowUp:[0,40],ArrowDown:[0,-40]}[event.key];
  if(delta){event.preventDefault();const {view}=canvasLayout();view.x+=delta[0];view.y+=delta[1];applyCanvasView();}
  else if(event.key==='+'||event.key==='='){event.preventDefault();zoomCanvas(1.2);}
  else if(event.key==='-'){event.preventDefault();zoomCanvas(1/1.2);}
});

function prepareOntologyOwner(){
 const select=$('#new-ontology-owner');select.replaceChildren();const personal=element('option',currentAccount.displayName);personal.value='';select.append(personal);
 teams.filter(team=>team.role==='OWNER').forEach(team=>{const option=element('option',team.name);option.value=team.id;select.append(option);});
 select.value=teams.some(team=>team.id===spaceId&&team.role==='OWNER')?spaceId:'';$('#ontology-team-access').hidden=!select.value;
 $('#create-ontology-reference').hidden=!editorVisible||allProjects.find(p=>p.id===projectId)?.role!=='OWNER';$('#create-ontology-reference input').checked=false;
}
$('#new-ontology-owner').addEventListener('change',event=>$('#ontology-team-access').hidden=!event.target.value);
let referenceRequest=0,ontologyAccessRequest=0;
function renderProjectReferences(references,canManage){
  const list=$('#project-ontology-list');list.replaceChildren();$('#project-reference-add').hidden=!canManage;
  references.forEach(ontology=>{const card=resourceCard(ontology,'ontology',projectId);
    if(canManage){const remove=element('button',t('Remove reference'),'small-action');const id=projectId;remove.addEventListener('click',async()=>{if(!await confirmAction('Remove reference',`${ontology.displayName} · ${ontology.id}`,'Only this project reference is removed. Project members lose read access through this reference. The ontology, its object types, relationships and versions are retained; other references and grants are unchanged.'))return;remove.disabled=true;try{await request(`/api/v1/projects/${id}/ontologies/${ontology.id}`,{method:'DELETE'});await refreshProjectDetail();}catch(error){I18n.setText($('#project-detail-message'),error.message);remove.disabled=false;}});card.querySelector('.resource-card-footer').append(remove);}
    list.append(card);
  });
  if(!references.length)list.append(element('div',t('This project has no ontology references yet.'),'empty-state'));
}
async function loadReferences(){
  const generation=++referenceRequest,id=projectId;const select=$('#reference-form select');select.replaceChildren();$('#reference-form button').disabled=true;
  const project=allProjects.find(p=>p.id===id);$('#project-reference-add').hidden=project?.role!=='OWNER';await loadProjectRuntime(id,generation,project?.role==='OWNER');if(project?.role!=='OWNER')return;
  try{const [current,options]=await Promise.all([all(`/api/v1/projects/${id}/ontologies`),request(`/api/v1/projects/${id}/ontology-options`)]);if(generation!==referenceRequest||id!==projectId||pageRoute.tab!=='references')return;
    ontologies=current;renderProjectReferences(current,true);options.filter(o=>!current.some(c=>c.id===o.id)).forEach(o=>{const option=element('option',`${o.displayName} / ${o.ownerName}`);option.value=o.id;select.append(option);});
    $('#reference-form button').disabled=!select.options.length;
    if(!select.options.length){const option=element('option',t('No additional authorized ontologies.'));option.value='';select.append(option);}
  }catch(error){if(generation===referenceRequest&&id===projectId&&pageRoute.tab==='references')I18n.setText($('#reference-form .form-error'),error.message);}
}
submit('#reference-form',async form=>{await request(`/api/v1/projects/${projectId}/ontologies/${form.ontologyId.value}`,{method:'PUT'});await refreshProjectDetail();return false;});
async function loadOntologyAccess(){
 const generation=++ontologyAccessRequest,id=ontologyId;$('#ontology-access-controls').hidden=true;$('#ontology-access-readonly').hidden=true;$('#live-permissions').querySelectorAll('.form-error').forEach(node=>I18n.clearText(node));$('#ontology-grant-list').replaceChildren();$('#ontology-share-list').replaceChildren();
 try{
  const ontology=await request(`${root}/${id}`);if(generation!==ontologyAccessRequest||id!==ontologyId||pageRoute.view!=='permissions')return;
  ontologies=ontologies.map(o=>o.id===id?ontology:o);$('#ontology-owner-label').textContent=`${t('Ontology owner')}: ${ontology.ownerName} / ${I18n.role(ontology.role)}`;setControls(true);
  if(ontology.role!=='OWNER'){$('#ontology-access-readonly').hidden=false;return;}
  const [grants,shares]=await Promise.all([request(`${root}/${id}/members`),request(`${root}/${id}/project-shares`)]);if(generation!==ontologyAccessRequest||id!==ontologyId||pageRoute.view!=='permissions')return;
  $('#ontology-access-controls').hidden=false;
  grants.forEach(grant=>{const row=element('div',undefined,'member-row');row.append(element('span',`${grant.displayName} / ${grant.email} / ${I18n.role(grant.role)}`));const remove=element('button',t('Remove grant'),'small-action');remove.addEventListener('click',async()=>{if(!await confirmAction('Remove grant',`${grant.displayName} · ${grant.email}`,'Only this direct ontology grant is removed. Access from ownership, team permissions or project references may remain. Ontology data is retained.'))return;try{await request(`${root}/${id}/members/${grant.accountId}`,{method:'DELETE'});await loadOntologyAccess();}catch(error){I18n.setText($('#ontology-grant-form .form-error'),error.message);}});row.append(remove);$('#ontology-grant-list').append(row);});
  shares.forEach(share=>{const row=element('div',undefined,'member-row');row.append(element('span',`${share.name} / ${share.projectId}`));const remove=element('button',t('Revoke project authorization'),'small-action');remove.addEventListener('click',async()=>{if(!await confirmAction('Revoke project authorization',`${share.name} · ${share.projectId}`,'This project authorization and its existing reference are removed. Members lose ontology read access through this project. Ontology data and authorizations for other projects are retained.'))return;try{await request(`${root}/${id}/project-shares/${share.projectId}`,{method:'DELETE'});await loadOntologyAccess();if(pageRoute.project===share.projectId)go({kind:'ontology',id,space:ownerScope(ontology),view:'permissions'});}catch(error){I18n.setText($('#ontology-share-form .form-error'),error.message);}});row.append(remove);$('#ontology-share-list').append(row);});
 }catch(error){if(generation===ontologyAccessRequest&&id===ontologyId&&pageRoute.view==='permissions')I18n.setText($('#ontology-access-message'),error.message);}
}
submit('#ontology-grant-form',async form=>{await request(`${root}/${ontologyId}/members`,{method:'POST',body:JSON.stringify(Object.fromEntries(new FormData(form)))});await loadOntologyAccess();return false;});
submit('#ontology-share-form',async form=>{await request(`${root}/${ontologyId}/project-shares`,{method:'POST',body:JSON.stringify(Object.fromEntries(new FormData(form)))});await loadOntologyAccess();return false;});

function ownedOntologies(){return allOwnedOntologies.filter(o=>spaceId==='personal'?o.ownerAccountId===currentAccount?.id:spaceId==='shared'?o.ownerAccountId!==currentAccount?.id&&!teams.some(team=>team.id===o.ownerTeamId):o.ownerTeamId===spaceId);}
function renderManagement(view){managementView=view;hidePages();editorVisible=false;$('#resource-manager').hidden=false;$('.skip-link').href='#resource-manager';for(const name of ['ontologies','projects'])$(`#owned-${name}-panel`).hidden=name!==view;I18n.setText(document.querySelector('title'),view==='projects'?'Projects — Cangling Ontology':'Ontologies — Cangling Ontology');}
function showEditor(){hidePages();editorVisible=true;$('#editor-navigation').hidden=false;$('#model-editor').hidden=false;$('.skip-link').href='#model-main';I18n.setText(document.querySelector('title'),'Model workspace — Cangling Ontology');}
function resourceCard(item,kind,contextProject){
 const card=element('article',undefined,'resource-card');const identity=element('div',undefined,'resource-identity');identity.append(element('span',kind==='ontology'?'◇':'▧',`node-icon ${kind==='ontology'?'blue':'mint'}`));
 const text=element('div');text.append(element('h2',kind==='ontology'?item.displayName:item.name));text.append(element('p',kind==='ontology'?item.apiName:item.description||t('Projects reference existing ontologies.')));identity.append(text);card.append(identity);
 const meta=element('div',undefined,'resource-card-footer');meta.append(element('span',`${item.ownerName} / ${I18n.role(item.role)}`));const link=element('a',t(kind==='ontology'?'Open ontology':'Open project'),'outline-button');link.href=pageHref({kind:kind==='ontology'?'ontology':'project',id:item.id,...(contextProject?{project:contextProject}:{})});meta.append(link);card.append(meta);return card;
}
function renderResourceLists(){
 const resources=ownedOntologies();I18n.setText($('#resource-scope-label'),spaceId==='shared'?'Shared resources':'Owned resources');$('#resource-owner-name').textContent=spaceId==='personal'?`${currentAccount?.displayName||''} / ${t('Personal space')}`:spaceId==='shared'?t('Shared with me'):teams.find(team=>team.id===spaceId)?.name||'';
 $('#owned-ontology-count').textContent=resources.length;$('#owned-project-count').textContent=projects.length;$('#resource-message').textContent='';$('#resource-message').classList.remove('loading-state');
 for(const [selector,items,kind] of [['#owned-ontology-list',resources,'ontology'],['#owned-project-list',projects,'project']]){
  const list=$(selector);list.replaceChildren();
  items.forEach(item=>list.append(resourceCard(item,kind)));
  if(!items.length)list.append(element('div',t(spaceId==='shared'?(kind==='ontology'?'No shared ontologies.':'No shared projects.'):(kind==='ontology'?'No ontologies owned by this space.':'No projects owned by this space.')),'empty-state'));
 }
}
$('#refresh-resources').addEventListener('click',()=>loadProjects());
window.addEventListener('pageshow',event=>{if(event.persisted)location.reload();});

const projectTabNames=['references','data-space','members','settings'];
function paintProjectTab(){
 const active=pageRoute.tab||'references';for(const name of projectTabNames){const link=$(`#project-tab-${name}`);link.href=pageHref({kind:'project',id:projectId,tab:name});link.setAttribute('aria-selected',String(name===active));link.tabIndex=name===active?0:-1;$(`#project-${name}-panel`).hidden=name!==active;}
}
async function loadActiveProjectTab(){
 if(runtimeGrid){runtimeGrid.destroy();runtimeGrid=null;}
 ++memberDetailRequest;++settingsRequest;++referenceRequest;settingsProject=undefined;
 if(pageRoute.tab==='members'){$('#member-form').hidden=allProjects.find(p=>p.id===projectId)?.role!=='OWNER';await loadMembers();}
 else if(pageRoute.tab==='settings')await loadProjectSettings();else if(pageRoute.tab==='data-space')await loadProjectRuntime(projectId,referenceRequest,allProjects.find(p=>p.id===projectId)?.role==='OWNER','data-space');else await loadReferences();
}
async function activateProjectTab(name,{push=true,focus=false}={}){
 if(!projectTabNames.includes(name)||pageRoute.kind!=='project')return;
 pageRoute.tab=name;const href=pageHref(pageRoute);if(push&&href!==location.pathname+location.search)history.pushState(null,'',href);
 paintProjectTab();if(focus)$(`#project-tab-${name}`).focus();await loadActiveProjectTab();
}
for(const [index,name] of projectTabNames.entries()){
 const tab=$(`#project-tab-${name}`);tab.addEventListener('click',event=>{if(event.button!==0||event.metaKey||event.ctrlKey||event.shiftKey||event.altKey)return;event.preventDefault();activateProjectTab(name);});
 tab.addEventListener('keydown',event=>{const target=event.key==='Home'?0:event.key==='End'?projectTabNames.length-1:event.key==='ArrowRight'?(index+1)%projectTabNames.length:event.key==='ArrowLeft'?(index+projectTabNames.length-1)%projectTabNames.length:-1;if(target>=0){event.preventDefault();activateProjectTab(projectTabNames[target],{focus:true});}});
}
window.addEventListener('popstate',()=>{if(pageRoute.kind==='ontology'){const next=WorkspaceRoutes.parse(location.href);if(next.kind==='ontology'&&next.id===pageRoute.id&&next.space===spaceId&&next.project===pageRoute.project){pageRoute.type=next.type;pageRoute.link=next.link;pageRoute.linkVersion=next.linkVersion;activate(document.getElementById(ontologyTabIds[next.view]),false);if(next.link&&links.some(link=>link.id===next.link))selectLink(next.link,next.linkVersion);else if(next.view!=='versions'&&next.type&&next.type!==selectedType&&types.some(type=>type.id===next.type))selectType(next.type);}else location.reload();return;}if(pageRoute.kind!=='project')return;const next=WorkspaceRoutes.parse(location.href);if(next.kind==='project'&&next.id===pageRoute.id&&next.space===spaceId)activateProjectTab(next.tab,{push:false});else location.reload();});

loadProjects();


// Ontology-level manifests and change sets are independent of object selection.
let releasePanelRequest=0, releaseBaseline=0, selectedChangeSet='', currentChangeSet=null;
async function loadOntologyReleases(){
 const generation=++releasePanelRequest,ontology=ontologyId;
 const writable=['OWNER','EDITOR'].includes(ontologies.find(o=>o.id===ontology)?.role);
 $('#change-set-form').hidden=!writable;I18n.clearText($('#release-error'));
 $('#ontology-release-list').replaceChildren(element('p',t('Loading resources…'),'loading-state'));
 try{
  const [releases,changes]=await Promise.all([all(`${root}/${ontology}/releases`),all(`${root}/${ontology}/change-sets`)]);
  if(generation!==releasePanelRequest||ontology!==ontologyId||pageRoute.view!=='versions')return;
  releaseBaseline=releases[0]?.number||0;
  const list=$('#ontology-release-list');list.replaceChildren();
  appendReleaseComparison(list,releases);
  if(!releases.length)list.append(element('p',t('No ontology releases yet.'),'empty-state'));
  for(const release of releases){
   const details=element('details',undefined,'release-manifest');const summary=element('summary',`R${release.number} · ${t(release.title)}`);details.append(summary);
   details.append(element('p',new Date(release.created_at).toLocaleString(I18n.language)));
   for(const [key,label] of [['resources','Manifest resources'],['dependencies','Pinned dependencies']]){
    details.append(element('h4',t(label)));
    for(const entry of release.manifest[key]||[]){const row=element('div',undefined,'member-row');row.append(element('span',`${t(entry.kind)} / ${entry.definition.displayName||entry.definition.display_name||entry.resourceId}`),element('code',`v${entry.version}`));details.append(row);}
   }list.append(details);
  }
  const select=$('#change-set-select');select.replaceChildren();
  changes.forEach(change=>{const option=element('option',`${t(change.title)} · ${t(change.status)}`);option.value=change.id;select.append(option);});
  if(changes.some(change=>change.id===selectedChangeSet))select.value=selectedChangeSet;
  selectedChangeSet=select.value;
  if(!changes.length){const option=element('option',t('No change sets yet.'));option.value='';select.append(option);}
  await loadChangeSet(ontology,generation);
 }catch(error){if(generation===releasePanelRequest&&ontology===ontologyId){$('#ontology-release-list').replaceChildren();I18n.setText($('#release-error'),error.message);}}
}
async function loadChangeSet(ontology=ontologyId,generation=releasePanelRequest){
 const id=selectedChangeSet;currentChangeSet=null;$('#change-entry-form').hidden=true;$('#publish-change-set').hidden=true;$('#change-set-entries').replaceChildren();$('#change-set-meta').textContent='';
 if(!id)return;
 const change=await request(`${root}/${ontology}/change-sets/${id}`);
 if(generation!==releasePanelRequest||id!==selectedChangeSet||ontology!==ontologyId)return;
 currentChangeSet=change;const writable=change.status==='OPEN'&&['OWNER','EDITOR'].includes(ontologies.find(o=>o.id===ontology)?.role);
 $('#change-set-meta').textContent=`${t(change.status)} · ${t('Base release')} R${change.base_release} · ${t('Revision')} ${change.revision}`;
 if(change.base_release!==releaseBaseline&&change.status==='OPEN')I18n.setText($('#release-error'),'The baseline has changed. Create a new change set.');
 const entries=$('#change-set-entries');
 if(!change.resources.length)entries.append(element('p',t('No resources selected.'),'empty-state'));
 change.resources.forEach(entry=>{const row=element('div',undefined,'member-row');const name=entry.kind==='OBJECT_TYPE'?types.find(type=>type.id===entry.resource_id)?.displayName:links.find(link=>link.id===entry.resource_id)?.displayName;row.append(element('span',`${t(entry.kind)} / ${name||entry.resource_id} · v${entry.version}`));
  if(writable){const remove=element('button',t('Remove selection'),'small-action');remove.addEventListener('click',async()=>{if(!await confirmAction('Remove selection',name||entry.resource_id,'Only the selection is removed from this change set. Resource definitions and existing releases are retained.'))return;try{await request(`${root}/${ontology}/change-sets/${id}/resources/${entry.kind}/${entry.resource_id}?expectedRevision=${change.revision}`,{method:'DELETE'});await loadOntologyReleases();}catch(error){I18n.setText($('#release-error'),error.message);}});row.append(remove);}entries.append(row);
 });
 $('#publish-change-set').hidden=!writable;$('#publish-change-set').disabled=!change.resources.length||change.base_release!==releaseBaseline;
 $('#change-entry-form').hidden=!writable;if(!writable)return;
 const candidates=await Promise.all(types.map(async type=>({type,versions:await all(`${root}/${ontology}/object-types/${type.id}/versions`)})));
 if(generation!==releasePanelRequest||id!==selectedChangeSet||ontology!==ontologyId)return;
 const select=$('#change-resource-select');select.replaceChildren();
 for(const {type,versions} of candidates)for(const version of versions){const option=element('option',`${t('OBJECT_TYPE')} / ${type.displayName} · v${version.version} · ${t(version.status)}`);option.value=`OBJECT_TYPE/${type.id}/${version.version}/${version.revision}`;select.append(option);}
 const linkCandidates=await Promise.all(links.map(async link=>({link,versions:await all(`${root}/${ontology}/link-types/${link.id}/versions`)})));
 if(generation!==releasePanelRequest||id!==selectedChangeSet||ontology!==ontologyId)return;
 for(const {link,versions} of linkCandidates)for(const version of versions){const option=element('option',`${t('LINK_TYPE')} / ${link.displayName} · v${version.version} · ${t(version.status)}`);option.value=`LINK_TYPE/${link.id}/${version.version}/${version.revision}`;select.append(option);}
 $('#change-entry-form [type=submit]').disabled=!select.options.length;
}
$('#change-set-select').addEventListener('change',async event=>{selectedChangeSet=event.target.value;++releasePanelRequest;I18n.clearText($('#release-error'));try{await loadChangeSet();}catch(error){I18n.setText($('#release-error'),error.message);}});
submit('#change-set-form',async form=>{const created=await request(`${root}/${ontologyId}/change-sets`,{method:'POST',body:JSON.stringify({title:form.elements.title.value,expectedBaseRelease:releaseBaseline})});selectedChangeSet=created.id;await loadOntologyReleases();return false;});
submit('#change-entry-form',async form=>{if(!currentChangeSet)throw new Error('Change set not found');const [kind,resourceId,version,revision]=form.elements.resource.value.split('/');await request(`${root}/${ontologyId}/change-sets/${currentChangeSet.id}/resources`,{method:'PUT',body:JSON.stringify({kind,resourceId,version:Number(version),expectedResourceRevision:Number(revision),expectedRevision:currentChangeSet.revision})});await loadOntologyReleases();return false;},{reset:false});
$('#publish-change-set').addEventListener('click',async()=>{const change=currentChangeSet,ontology=ontologyId,button=$('#publish-change-set');if(!change||button.disabled)return;button.disabled=true;try{await request(`${root}/${ontology}/change-sets/${change.id}/publish`,{method:'POST',body:JSON.stringify({expectedRevision:change.revision})});await loadModel();}catch(error){I18n.setText($('#release-error'),error.message);button.disabled=false;}});


// Link definition history mirrors object drafts but keeps exact endpoint versions.
function linkDefinitionPayload(values,context){
 const [sourceObjectTypeId,sourceVersion]=values.sourceEndpoint.split('/'),[targetObjectTypeId,targetVersion]=values.targetEndpoint.split('/');
 return {...(context?{expectedRevision:context.revision}:{apiName:values.apiName}),displayName:values.displayName,description:values.description||'',sourceObjectTypeId,sourceVersion:Number(sourceVersion),targetObjectTypeId,targetVersion:Number(targetVersion),cardinality:values.cardinality};
}
function prepareLinkDialog(definition=null,context=null){
 const form=$('#link-form');form.reset();linkEditorContext=context;I18n.clearText(form.querySelector('.form-error'));
 const writable=!context||context.writable;
 I18n.setText($('#link-dialog-title'),context?(writable?'Edit relationship draft':'View relationship definition'):'Create relationship draft');
 I18n.setText($('#link-dialog-description'),'Drafts may reference object drafts. Publishing requires published endpoints and compatible cardinality.');
 for(const field of ['sourceEndpoint','targetEndpoint']){
  const select=form.elements[field];select.replaceChildren();
  for(const {type,version} of allEndpointVersions){const option=element('option',`${version.displayName} · v${version.version} · ${t(version.status)}`);option.value=`${type.id}/${version.version}`;select.append(option);}
  const preferred=allEndpointVersions.find(entry=>entry.version.status==='PUBLISHED')||allEndpointVersions[0];if(preferred)select.value=`${preferred.type.id}/${preferred.version.version}`;
 }
 if(definition){
  form.elements.apiName.value=context.apiName;form.elements.displayName.value=definition.displayName;form.elements.description.value=definition.description||'';
  form.elements.sourceEndpoint.value=`${definition.sourceObjectTypeId}/${definition.sourceVersion}`;
  form.elements.targetEndpoint.value=`${definition.targetObjectTypeId}/${definition.targetVersion}`;form.elements.cardinality.value=definition.cardinality;
 }
 form.querySelectorAll('input,textarea,select').forEach(node=>node.disabled=!writable||Boolean(node.closest('[hidden]')));
 form.elements.apiName.readOnly=!!context;
 const submit=form.querySelector('[type=submit]');submit.hidden=!writable;submit.disabled=!writable;
 I18n.setText(submit,context?'Save draft':'Create draft');
 $('#link-version-context').textContent=context?`${context.apiName} · v${context.version} · ${t('Revision')} ${context.revision}`:'';
}
async function openLinkEditor(ontology,id,version,editable){
 const generation=++linkEditorRequest;
 try{const definition=await request(`${root}/${ontology}/link-types/${id}/versions/${version}`);
  if(generation!==linkEditorRequest||ontology!==ontologyId||!['objects','relationships'].includes(pageRoute.view))return;
  const link=links.find(item=>item.id===id);if(!link)return;
  prepareLinkDialog(definition,{ontology,id,version,revision:definition.revision,apiName:link.apiName,writable:editable&&canEditVersion(ontologies.find(o=>o.id===ontology)?.role,definition.status)});
  $('#link-dialog').showModal();
 }catch(error){message(error.message,true);}
}
async function loadLinkHistory(link,container){
 const ontology=ontologyId;container.replaceChildren(element('p',t('Loading versions…'),'loading-state'));
 try{
  const versions=await all(`${root}/${ontology}/link-types/${link.id}/versions`);if(ontology!==ontologyId||!container.isConnected)return;
  container.replaceChildren();const writable=canEditVersion(ontologies.find(o=>o.id===ontology)?.role,'DRAFT');
  const published=versions.find(version=>version.status==='PUBLISHED');
  if(writable&&published&&!versions.some(version=>version.status==='DRAFT')){
   const create=element('button',t('Create next draft'),'outline-button');create.addEventListener('click',async()=>{if(create.disabled)return;create.disabled=true;try{const draft=await request(`${root}/${ontology}/link-types/${link.id}/drafts`,{method:'POST',body:JSON.stringify({expectedPublishedVersion:published.version})});await loadLinkHistory(link,container);await openLinkEditor(ontology,link.id,draft.version,true);}catch(error){message(error.message,true);create.disabled=false;}});container.append(create);
  }
  for(const version of versions){
   const row=element('div',undefined,'version-entry');row.append(element('strong',`${t('Version {version}',{version:version.version})} · ${t(version.status)}`),element('p',`${t('Revision')} ${version.revision} · ${I18n.cardinality(version.cardinality)}`));
   const actions=element('div',undefined,'version-actions');const editable=version.status==='DRAFT'&&writable;
   const view=element('button',t(editable?'Edit draft':'View definition'),'outline-button');view.addEventListener('click',()=>openLinkEditor(ontology,link.id,version.version,editable));actions.append(view);
   if(editable){const publish=element('button',t('Publish version'),'button button-small');publish.addEventListener('click',async()=>{if(publish.disabled)return;publish.disabled=true;try{await request(`${root}/${ontology}/link-types/${link.id}/versions/${version.version}/publish`,{method:'POST',body:JSON.stringify({expectedRevision:version.revision})});await loadModel();}catch(error){message(error.message,true);publish.disabled=false;}});actions.append(publish);}
   row.append(actions);container.append(row);
  }
 }catch(error){if(container.isConnected)container.replaceChildren(element('p',t(error.message),'form-error'));}
}


// A relation inspector reads exact version definitions; selecting a draft never changes the graph.
const linkInspectorVersions=new Map();
async function selectLink(id,preferred,{reuse=false}={}){
 if(reuse&&selectedLinkId===id&&!selectedType&&$('#live-inspector').querySelector('.definition-version-heading,.loading-state'))return;
 const ontology=ontologyId,generation=loadId,detail=++detailRevision;
 selectedLinkId=id;selectedType='';pageRoute.type=null;pageRoute.link=id;
 if(preferred)pageRoute.linkVersion=Number(preferred);else delete pageRoute.linkVersion;
 history.replaceState(null,'',pageHref(pageRoute));renderModelConnections();
 $('#live-object-list').querySelectorAll('.object-item').forEach(node=>{node.classList.remove('selected');node.setAttribute('aria-pressed','false');});
 $('#type-cards').querySelectorAll('.type-card').forEach(node=>{node.classList.remove('selected');node.setAttribute('aria-pressed','false');});
 const inspector=$('#live-inspector');if(!inspector.querySelector('.definition-version-heading'))inspector.replaceChildren(element('p',t('Loading versions…'),'loading-state'));
  inspector.setAttribute('aria-busy','true');inspector.inert=true;
 try{
  const versions=await all(`${root}/${ontology}/link-types/${id}/versions`);
  if(ontology!==ontologyId||generation!==loadId||detail!==detailRevision||selectedLinkId!==id)return;
  const link=links.find(item=>item.id===id);if(!link)throw new Error('Link type not found');
  if(preferred&&!versions.some(version=>version.version===Number(preferred)))throw new Error('Link version not found');
  renderLinkInspector(link,versions,preferred);
 }catch(error){if(detail===detailRevision&&selectedLinkId===id)inspector.replaceChildren(element('p',t(error.message),'form-error'));}
 finally{if(detail===detailRevision){inspector.removeAttribute('aria-busy');inspector.inert=false;}}
}
function renderLinkInspector(link,versions,preferred){
 const ontology=ontologyId,key=`${ontology}/${link.id}`,inspector=$('#live-inspector');
 inspector.replaceChildren(element('p',t('Relationship definition'),'inspector-label'));
 const heading=element('div',undefined,'definition-version-heading');heading.append(element('span','↗','node-icon blue'));
 const select=element('select');select.id='relationship-definition-version';select.setAttribute('aria-label',t('Relationship version'));
 versions.forEach(version=>{const option=element('option',`v${version.version} · ${t(version.status)}`);option.value=version.version;select.append(option);});heading.append(select);inspector.append(heading);
 const body=element('div',undefined,'definition-version-body');inspector.append(body);
 const paint=version=>{
  body.replaceChildren();if(!version){body.append(element('p',t('No versions yet.'),'empty-state'));return;}
  select.value=String(version.version);body.append(element('h2',version.displayName));
if(version.description)body.append(element('p',version.description));
  const api=element('div',undefined,'detail-meta');api.append(element('span',t('API name')),element('code',link.apiName));body.append(api);
  for(const [side,label] of [['source','Source object'],['target','Target object']]){
   const typeId=version[side+'ObjectTypeId'],number=version[side+'Version'];
   const endpoint=allEndpointVersions.find(entry=>entry.type.id===typeId&&entry.version.version===number);
   const row=element('div',undefined,'relationship-endpoint-detail');row.append(element('h3',t(label)));
   const open=element('a',`${endpoint?.version.displayName||typeId} · v${number}`);open.href=pageHref({kind:'ontology',id:ontology,space:pageRoute.space,project:pageRoute.project,type:typeId,view:'objects'});
   open.addEventListener('click',event=>{if(event.button!==0||event.metaKey||event.ctrlKey||event.shiftKey||event.altKey)return;event.preventDefault();inspectorVersions.set(`${ontology}/${typeId}`,number);activate($('#objects-tab'));selectType(typeId);});row.append(open);
   row.append(element('code',endpoint?.type.apiName||typeId));body.append(row);
  }
  body.append(element('h3',t('Cardinality')),element('p',I18n.cardinality(version.cardinality)));
  appendVersionComparison(body,versions,version,'LINK_TYPE');
  if(canEditVersion(ontologies.find(o=>o.id===ontology)?.role,version.status)){
   const edit=element('button',t('Edit relationship draft'),'outline-button');edit.addEventListener('click',()=>openLinkEditor(ontology,link.id,version.version,true));body.append(edit);
  }else if(version.status==='PUBLISHED')body.append(element('p',t('Published relationship definitions are read-only.'),'definition-note'));
  if(canEditVersion(ontologies.find(o=>o.id===ontology)?.role,'DRAFT')&&!versions.some(item=>item.status==='DRAFT')){
   const baseline=chooseObjectVersion(versions);const create=element('button',t('Create next draft'),'outline-button');
   create.addEventListener('click',async()=>{if(create.disabled)return;create.disabled=true;try{const draft=await request(`${root}/${ontology}/link-types/${link.id}/drafts`,{method:'POST',body:JSON.stringify({expectedPublishedVersion:baseline.version})});await selectLink(link.id,draft.version);await openLinkEditor(ontology,link.id,draft.version,true);}catch(error){message(error.message,true);create.disabled=false;}});body.append(create);
  }
 };
 const chosen=chooseObjectVersion(versions,preferred||linkInspectorVersions.get(key));
 select.disabled=!chosen;if(chosen){if(preferred)linkInspectorVersions.set(key,chosen.version);pageRoute.linkVersion=chosen.version;history.replaceState(null,'',pageHref(pageRoute));}paint(chosen);
 select.addEventListener('change',()=>{const version=chooseObjectVersion(versions,select.value);if(!version)return;linkInspectorVersions.set(key,version.version);pageRoute.linkVersion=version.version;history.replaceState(null,'',pageHref(pageRoute));paint(version);});
}


// A curated vector catalog keeps icon metadata safe and consistent across the workbench.
const objectIconPaths={
 diamond:'<path d="m12 3 9 9-9 9-9-9Z"/>',
 pin:'<path d="M19 10c0 5-7 11-7 11S5 15 5 10a7 7 0 1 1 14 0Z"/><circle cx="12" cy="10" r="2"/>',
 sensor:'<circle cx="12" cy="12" r="2"/><path d="M7 7a7 7 0 0 0 0 10M17 7a7 7 0 0 1 0 10M4 4a11 11 0 0 0 0 16M20 4a11 11 0 0 1 0 16"/>',
 user:'<circle cx="12" cy="8" r="4"/><path d="M4 21v-2a8 8 0 0 1 16 0v2"/>',
 building:'<path d="M5 21V3h14v18M3 21h18M9 7h1M14 7h1M9 11h1M14 11h1M10 21v-5h4v5"/>',
 document:'<path d="M5 3h9l5 5v13H5ZM14 3v6h5M8 13h8M8 17h6"/>',
 alert:'<path d="m12 3 10 18H2ZM12 9v5M12 17v.5"/>',
 task:'<rect x="5" y="4" width="14" height="17" rx="2"/><path d="M9 4V2h6v2M8 13l3 3 5-6"/>',
 layers:'<path d="m12 3 10 5-10 5L2 8ZM2 12l10 5 10-5M2 16l10 5 10-5"/>',
 leaf:'<path d="M20 3C10 2 3 6 4 13c1 7 11 8 14 1 2-4 2-7 2-11ZM3 21 15 9"/>',
 tree:'<path d="m12 2 7 8h-4l6 7H3l6-7H5ZM12 17v5M8 22h8"/>',
 water:'<path d="M12 2S4 11 4 15a8 8 0 0 0 16 0c0-4-8-13-8-13ZM8 15a4 4 0 0 0 4 4"/>',
 wind:'<path d="M3 8h12a3 3 0 1 0-3-3M2 12h17a3 3 0 1 1-3 3M4 16h6a3 3 0 1 1-3 3"/>',
 recycle:'<path d="m9 7 3-5 5 8m-5-1 5 1 2-5M18 13l4 7H11m3-4-3 4 3 3M8 20H2l5-9m1 5-1-5-5 1"/>',
 solar:'<circle cx="18" cy="5" r="2"/><path d="M18 1v1M22 5h1M14 5h-1M21 2l1-1M15 2l-1-1M4 11h15l2 9H2ZM5 15h14M9 11l-1 9M14 11l1 9M8 23h7M12 20v3"/>',
 factory:'<path d="M3 21V10l6 4V9l6 4V3h4l2 18ZM7 18h1M12 18h1M17 18h1"/>',
 fish:'<path d="M18 12S13 4 7 8l-5-3v14l5-3c6 4 11-4 11-4ZM10 7l2-4 4 4M10 17l2 4 4-4"/><circle cx="14" cy="11" r=".7"/>',
 globe:'<circle cx="12" cy="12" r="9"/><ellipse cx="12" cy="12" rx="4" ry="9"/><path d="M3 12h18"/>'
};
function iconMarkup(key){return `<svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">${objectIconPaths[key]||objectIconPaths.diamond}</svg>`;}
function objectTypeIcon(id){
 const writable=canEditVersion(ontologies.find(o=>o.id===ontologyId)?.role,'DRAFT');
 const icon=element(writable?'button':'span',undefined,'node-icon blue object-type-icon');icon.innerHTML=iconMarkup(objectPresentations.get(id)?.icon||'diamond');
 if(writable){icon.type='button';icon.title=t('Choose object icon');icon.setAttribute('aria-label',t('Choose object icon'));icon.addEventListener('pointerdown',event=>event.stopPropagation());icon.addEventListener('click',event=>{event.stopPropagation();openObjectIcon(id);});}
 return icon;
}
async function openObjectIcon(id){
 const ontology=ontologyId,type=types.find(item=>item.id===id);if(!type)return;
 try{const presentation=await request(`${root}/${ontology}/object-types/${id}/presentation`);if(ontology!==ontologyId)return;
  iconEditorContext={ontology,id,revision:presentation.revision};const form=$('#object-icon-form');form.elements.icon.value=presentation.icon;
  $('#object-icon-name').textContent=type.displayName;I18n.clearText(form.querySelector('.form-error'));const options=$('#object-icon-options');options.replaceChildren();
  Object.keys(objectIconPaths).forEach(key=>{const option=element('button',undefined,'icon-option');option.type='button';option.innerHTML=iconMarkup(key);option.setAttribute('aria-label',t(`Icon ${key}`));option.title=t(`Icon ${key}`);option.setAttribute('aria-pressed',String(key===presentation.icon));
   option.addEventListener('click',()=>{form.elements.icon.value=key;options.querySelectorAll('button').forEach(button=>button.setAttribute('aria-pressed',String(button===option)));});options.append(option);
  });$('#object-icon-dialog').showModal();
 }catch(error){message(error.message,true);}
}
submit('#object-icon-form',async form=>{const context=iconEditorContext;if(!context||context.ontology!==ontologyId)throw new Error('Object type not found');await request(`${root}/${context.ontology}/object-types/${context.id}/presentation`,{method:'PUT',body:JSON.stringify({icon:form.elements.icon.value,expectedRevision:context.revision})});await loadModel();});


// Comparison reads already loaded definitions and never mutates schema versions.
function appendVersionComparison(container,versions,current,kind){
 const earlier=versions.filter(v=>v.version<current.version).sort((a,b)=>b.version-a.version);
 const section=element('details',undefined,'version-comparison');
 const summary=element('summary',t('Compare versions'));section.append(summary);container.append(section);
 if(!earlier.length){section.append(element('p',t('This is the first version. No earlier version to compare.'),'definition-note'));return;}
 const label=element('label',t('Baseline version')),select=element('select');select.setAttribute('aria-label',t('Baseline version'));
 earlier.forEach(v=>{const option=element('option',`v${v.version} · ${t(v.status)}`);option.value=v.version;select.append(option);});label.append(select);section.append(label);
 const results=element('div',undefined,'version-diff-results');section.append(results);
 const fields={defaultValue:'Default value',numericRange:'Numeric range',maxLength:'Maximum length',enumValues:'Enum options',displayName:'Display name',description:'Description',type:'Type',required:'Required',sourceObjectTypeId:'Source object',sourceVersion:'Source version',targetObjectTypeId:'Target object',targetVersion:'Target version',cardinality:'Cardinality',added:'Added property',removed:'Removed property'};
 const value=(field,input)=>{
  if(input===null||input===undefined||input==='')return '—';
  if(field==='defaultValue')return input.value===''?t('Empty string'):input.value;
  if(field==='numericRange')return NumericConstraints.summary(input)||t('Unbounded');
  if(field==='enumValues')return input.length?input.map(option=>`${option.label} (${option.value})`).join(', '):t('Unrestricted');
  if(field==='cardinality')return I18n.cardinality(input);
  if(field==='required')return t(input?'Required':'Optional');
  if(field==='added'||field==='removed')return `${input.displayName} · ${input.apiName} · ${input.type} · ${t(input.required?'Required':'Optional')}`;
  if(field.endsWith('ObjectTypeId'))return types.find(type=>type.id===input)?.displayName||input;
  if(field==='sourceVersion'||field==='targetVersion')return `v${input}`;
  return String(input);
 };
 const paint=()=>{
  const baseline=earlier.find(v=>v.version===Number(select.value));const changes=VersionDiff.compare(baseline,current,kind);results.replaceChildren();
  results.append(element('p',`v${baseline.version} → v${current.version} · ${t('{count} changes',{count:changes.length})}`,'definition-note'));
  if(!changes.length){results.append(element('p',t('No definition changes.'),'definition-note'));return;}
  changes.forEach(change=>{const row=element('div',undefined,'version-diff-row');
   row.append(element('strong',`${change.property?change.property+' · ':''}${t(fields[change.field])}`));
   const values=element('div',undefined,'version-diff-values');values.append(element('span',value(change.field,change.before),'diff-before'),element('span','→','diff-arrow'),element('span',value(change.field,change.after),'diff-after'));row.append(values);results.append(row);
  });
 };
 select.addEventListener('change',paint);paint();
}


function appendReleaseComparison(container,releases){
 const section=element('section',undefined,'release-comparison');section.append(element('h3',t('Compare ontology releases')));container.append(section);
 if(releases.length<2){section.append(element('p',t('Publish at least two releases to compare.'),'definition-note'));return;}
 const sorted=[...releases].sort((a,b)=>b.number-a.number),controls=element('div',undefined,'release-compare-controls');
 const make=(key,number)=>{const label=element('label',t(key)),select=element('select');select.setAttribute('aria-label',t(key));sorted.forEach(release=>{const option=element('option',`R${release.number} · ${t(release.title)}`);option.value=release.number;select.append(option);});select.value=number;label.append(select);controls.append(label);return select;};
 const baseline=make('Baseline release',sorted[1].number),target=make('Target release',sorted[0].number);section.append(controls);const results=element('div',undefined,'release-comparison-results');results.setAttribute('aria-live','polite');section.append(results);
 const describe=(entry)=>entry?`${entry.definition?.displayName||entry.definition?.display_name||entry.resourceId} · v${entry.version}`:'—';
 const paint=()=>{
  const before=sorted.find(r=>r.number===Number(baseline.value)),after=sorted.find(r=>r.number===Number(target.value));
  results.replaceChildren();if(before.number>=after.number){results.append(element('p',t('Choose a baseline release earlier than the target.'),'definition-note'));return;}
  const changes=VersionDiff.compareManifests(before.manifest,after.manifest);
  results.append(element('p',`R${before.number} → R${after.number} · ${t('{count} changed resources',{count:changes.length})}`,'definition-note'));
  if(!changes.length){results.append(element('p',t('No resource changes.'),'empty-state'));return;}
  changes.forEach(change=>{
   const row=element('details',undefined,'release-resource-diff');const name=change.after||change.before;
   row.append(element('summary',`${t({added:'Added resource',removed:'Removed resource',changed:'Changed resource'}[change.status])} · ${t(change.kind)} · ${name.definition?.displayName||name.resourceId}`));
   row.append(element('p',`${describe(change.before)} → ${describe(change.after)}`,'definition-note'));
   if(change.before&&change.after){
    const versions=[{...change.before.definition,version:change.before.version,status:'PUBLISHED'},{...change.after.definition,version:change.after.version,status:'PUBLISHED'}];
    if(change.after.version>change.before.version)appendVersionComparison(row,versions,versions[1],change.kind);

    if(!change.changes.length)row.append(element('p',t('No definition changes.'),'definition-note'));
   }
   results.append(row);
  });
 };
 baseline.addEventListener('change',paint);target.addEventListener('change',paint);paint();
}


async function loadProjectRuntime(id,generation,canManage,mode='references'){
 const panel=$(mode==='data-space'?'#project-data-space-content':'#project-runtime');panel.replaceChildren(element('p',t('Loading resources…'),'loading-state'));
 try{
  const runtime=await request(`/api/v1/projects/${id}/runtime`);
  if(mode==='data-space'){await renderDataSpaceLayout(panel,id,generation,runtime);return;}
  const choices=await Promise.all(runtime.bindings.filter(b=>b.active&&mode==='references').map(async b=>[b.ontology_id,await request(`/api/v1/projects/${id}/runtime/bindings/${b.ontology_id}/releases`)]));
  if(id!==projectId||generation!==referenceRequest||pageRoute.tab!==mode)return;
  panel.replaceChildren(element('h3',t(mode==='data-space'?'Data space':'Project runtime')));
  panel.append(element('p',`${t('Default data space')} · ${runtime.dataSpace.id}`,'definition-note'));
  panel.append(element('p',t('Bindings pin published models. New ontology releases do not automatically upgrade this project.'),'definition-note'));
  panel.append(element('p',t('Objects use this project data space and its pinned release. Data is isolated between projects.'),'definition-note'));
  if(!runtime.bindings.length)panel.append(element('p',t('Reference an ontology to configure its runtime version.'),'empty-state'));
  for(const binding of runtime.bindings){
   const row=element('div',undefined,'runtime-binding');row.append(element('strong',binding.display_name));
   row.append(element('span',!binding.active?t('Suspended binding'):binding.release_number?`${t('Bound release')} R${binding.release_number}`:t('Awaiting first published release'),'pill'));
   if(!binding.active){row.append(element('p',t('Reference removed. Binding and data space are retained.'),'definition-note'));panel.append(row);continue;}
   const available=choices.find(([ontology])=>ontology===binding.ontology_id)?.[1]||[];
   if(mode==='references'&&canManage&&available.length){
    const select=element('select');select.setAttribute('aria-label',`${t('Bound release')} · ${binding.display_name}`);
    available.filter(r=>!binding.release_number||r.number>=binding.release_number).forEach(release=>{const option=element('option',`R${release.number} · ${t(release.title)}`);option.value=release.number;select.append(option);});
    if(binding.release_number)select.value=binding.release_number;
    const save=element('button',t(binding.release_number?'Upgrade binding':'Bind release'),'outline-button');save.type='button';
    const sync=()=>save.disabled=Number(select.value)===binding.release_number;select.addEventListener('change',sync);sync();
    save.addEventListener('click',async()=>{
     if(save.disabled)return;const release=Number(select.value);save.disabled=true;select.disabled=true;
     try{
      const preview=await request(`/api/v1/projects/${id}/runtime/bindings/${binding.ontology_id}/upgrade-preview?releaseNumber=${release}`);
      if(!preview.compatible){openEnumMigration({project:id,ontology:binding.ontology_id,target:release,revision:binding.revision,preview,onSaved:loadReferences});return;}
      if(!await confirmAction('Update runtime binding',`${binding.display_name} · ${binding.release_number?'R'+binding.release_number:'—'} → R${release}`,t('Compatible upgrade: {count} objects will keep their IDs and property values; their schema versions and revisions will advance.',{count:preview.objectCount})))return;
      await request(`/api/v1/projects/${id}/runtime/bindings/${binding.ontology_id}`,{method:'PUT',body:JSON.stringify({releaseNumber:release,expectedRevision:binding.revision})});await loadReferences();
     }catch(error){messageRuntime(error.message);}finally{select.disabled=false;sync();}
    });row.append(select,save);
   }
   panel.append(row);
  }
 }catch(error){if(id===projectId&&generation===referenceRequest)panel.replaceChildren(element('p',t(error.message),'form-error'));}
 function messageRuntime(text){I18n.setText($('#project-detail-message'),text);}
}



let enumMigrationContext=null;
function openEnumMigration(context){
 enumMigrationContext=context;const dialog=$('#enum-migration-dialog'),form=$('#enum-migration-form'),list=$('#enum-migration-issues');
 form.reset();I18n.clearText(form.querySelector('.form-error'));list.replaceChildren();
 $('#enum-migration-meta').textContent=`R${context.preview.fromRelease} → R${context.target} · ${context.preview.objectCount} ${t('Objects')}`;
 for(const issue of context.preview.enumIssues){
  const row=element('label',undefined,'enum-migration-row'),title=element('span',`${issue.propertyLabel} (${issue.property})`),old=element('code',issue.fromValue),count=element('small',t('{count} affected objects',{count:issue.count})),select=element('select');
  select.required=true;select.setAttribute('aria-label',`${issue.propertyLabel} · ${issue.fromValue}`);const blank=element('option',t('Select a replacement'));blank.value='';select.append(blank);
  issue.options.forEach(option=>{const node=element('option',`${option.label} (${option.value})`);node.value=option.value;select.append(node);});
  row.append(title,old,count,select);list.append(row);
 }
 dialog.showModal();
}
$('#enum-migration-cancel').addEventListener('click',()=>{if($('#enum-migration-form').getAttribute('aria-busy')!=='true')$('#enum-migration-dialog').close();});
submit('#enum-migration-form',async form=>{
 const context=enumMigrationContext,cancel=$('#enum-migration-cancel');cancel.disabled=true;
 try{
  const mappings=context.preview.enumIssues.map((issue,index)=>({objectTypeId:issue.objectTypeId,property:issue.property,fromValue:issue.fromValue,toValue:form.querySelectorAll('select')[index].value}));
  const path=`/api/v1/projects/${context.project}/runtime/bindings/${context.ontology}`,body=JSON.stringify({releaseNumber:context.target,expectedRevision:context.revision,enumMappings:mappings});
  const preview=await request(path+'/upgrade-preview',{method:'POST',body});if(!preview.compatible)throw new Error(t('Data changed. Reopen the upgrade preview.'));
  await request(path,{method:'PUT',body});await context.onSaved();
 }finally{cancel.disabled=false;}
},{reset:false});

const dataSpaceSelections=new Map();
let runtimeGrid=null;
async function renderDataSpaceLayout(panel,project,generation,runtime){
 const manifests=await Promise.all(runtime.bindings.filter(b=>b.active&&b.release_number).map(async binding=>{const [release,presentations]=await Promise.all([request(`/api/v1/projects/${project}/runtime/bindings/${binding.ontology_id}/manifest`),all(`${root}/${binding.ontology_id}/object-type-presentations`)]);return {binding,release,presentations};}));
 if(project!==projectId||generation!==referenceRequest||pageRoute.tab!=='data-space')return;
 panel.replaceChildren();const layout=element('div',undefined,'data-space-layout'),sidebar=element('aside',undefined,'data-space-sidebar'),main=element('section',undefined,'data-space-table-panel');main.setAttribute('aria-label',t('Object data'));layout.append(sidebar,main);panel.append(layout);
 sidebar.append(element('h3',t('Object types')));const options=[];
 for(const {binding,release,presentations} of manifests){
  sidebar.append(element('p',`${binding.display_name} · R${binding.release_number}`,'data-space-group'));
  for(const resource of release.manifest.resources.filter(r=>r.kind==='OBJECT_TYPE')){
   const button=element('button',undefined,'data-space-type');button.type='button';button.innerHTML=iconMarkup(presentations.find(item=>item.objectTypeId===resource.resourceId)?.icon||'diamond');button.append(element('span',resource.definition.displayName));button.title=`${resource.definition.apiName} · v${resource.version}`;
   const key=`${binding.ontology_id}/${resource.resourceId}`;options.push({key,button,binding,resource});sidebar.append(button);
  }
 }
 for(const binding of runtime.bindings.filter(b=>!b.active||!b.release_number))sidebar.append(element('p',`${binding.display_name} · ${t(binding.active?'Awaiting first published release':'Suspended binding')}`,'definition-note'));
 const choose=option=>{
  if(main.dataset.selection===option.key)return;
  dataSpaceSelections.set(project,option.key);main.dataset.selection=option.key;
  options.forEach(item=>{item.button.classList.toggle('selected',item===option);item.button.setAttribute('aria-pressed',String(item===option));});
  renderRuntimeObjectType(main,project,option.binding,option.resource);
 };
 options.forEach(option=>option.button.addEventListener('click',()=>choose(option)));
 if(options.length)choose(options.find(option=>option.key===dataSpaceSelections.get(project))||options[0]);
 else main.append(element('p',t('Reference a published ontology to browse object data.'),'empty-state'));
}
function runtimeInput(field,value){
 let input;
 if(field.enumValues?.length){input=element('select');const blank=element('option',t('Not set'));blank.value='';input.append(blank);field.enumValues.forEach(option=>{const node=element('option',option.label);node.value=option.value;input.append(node);});}
 else if(field.type==='ATTACHMENT'){input=element('input');input.type='url';input.maxLength=4000;input.placeholder='https://…';}
 else if(field.type==='TEXT'){input=element('textarea');input.rows=5;}
 else if(field.type==='BOOLEAN'){input=element('select');for(const [v,label] of [['',t('Not set')],['true',t('True')],['false',t('False')]]){const option=element('option',label);option.value=v;input.append(option);}}
 else{input=element('input');input.type=field.type==='DATE'?'date':'text';if(['INTEGER','LONG','DECIMAL'].includes(field.type))input.inputMode='decimal';if(field.type==='STRING')input.maxLength=field.maxLength??4000;if(field.type==='TIMESTAMP')input.placeholder='2026-12-01T09:00:00+08:00';}
 input.required=field.required;input.value=value===null||value===undefined?'':String(value);input.setAttribute('aria-label',field.displayName);if(field.numericRange)input.title=NumericConstraints.summary(field.numericRange);return input;
}
function runtimeValues(inputs){
 const values={};for(const {field,input,defaultLiteral} of inputs){if(defaultLiteral!==undefined&&input.value===defaultLiteral)continue;if(input.value===''){if(defaultLiteral!==undefined)values[field.apiName]=['STRING','TEXT'].includes(field.type)?'':null;continue;}let value=input.value;if(['INTEGER','LONG','DECIMAL'].includes(field.type)&&!NumericConstraints.validate(value,field.numericRange))throw new Error(t('Value outside numeric range: ')+field.displayName+' · '+NumericConstraints.summary(field.numericRange));if(field.type==='BOOLEAN')value=value==='true';if(['INTEGER','LONG','DECIMAL'].includes(field.type)){value=Number(value);if(!Number.isFinite(value)||(['INTEGER','LONG'].includes(field.type)&&!Number.isSafeInteger(value)))throw new Error('Invalid numeric value');}values[field.apiName]=value;}return values;
}
function renderRuntimeObjectType(container,project,binding,resource){
 if(runtimeGrid){runtimeGrid.destroy();runtimeGrid=null;}
 container.replaceChildren();const type=resource.definition,fields=type.properties||[],base=`/api/v1/projects/${project}/runtime/bindings/${binding.ontology_id}/object-types/${resource.resourceId}/objects`,writable=['OWNER','EDITOR'].includes(allProjects.find(p=>p.id===project)?.role);
 const heading=element('div',undefined,'data-space-table-heading');heading.append(element('h3',type.displayName),element('span',`${binding.display_name} · R${binding.release_number} · v${resource.version}`,'definition-note'));container.append(heading);
 const filter=element('form',undefined,'runtime-object-filter'),property=element('select');property.setAttribute('aria-label',t('Filter property'));const keyOption=element('option',t('Object key'));keyOption.value='';property.append(keyOption);fields.forEach(field=>{const option=element('option',field.displayName);option.value=field.apiName;property.append(option);});
 let value=element('input');value.placeholder=t('Exact match');value.setAttribute('aria-label',t('Filter value'));property.addEventListener('change',()=>{const field=fields.find(field=>field.apiName===property.value);const input=field?.enumValues?.length?runtimeInput({...field,required:false}):element('input');input.setAttribute('aria-label',t('Filter value'));input.placeholder=t('Exact match');value.replaceWith(input);value=input;});const search=element('button',t('Search'),'outline-button');search.type='submit';filter.append(property,value,search);container.append(filter);
 const loadStatus=element('span',undefined,'data-grid-load-status');loadStatus.setAttribute('role','status');heading.append(loadStatus);
 const error=element('p',undefined,'form-error');container.append(error);const host=element('div',undefined,'ontology-data-grid');host.setAttribute('aria-label',t('Object data'));container.append(host);let grid,appliedFilter={},gridRequest=0;
 const refresh=async(first=false)=>{if(!container.isConnected)return;await grid.setPage(first?1:(grid.getPage()||1));};
 const openEditor=object=>{
  const form=$('#instance-create-form');form.reset();I18n.clearText(form.querySelector('.form-error'));const editor=$('#instance-create-fields');editor.replaceChildren();const inputs=[];
  fields.forEach(field=>{const label=element('label',field.displayName+(field.required?' *':'')),input=runtimeInput(field,PropertyDefaults.initialValue(field,object));label.append(input);editor.append(label);inputs.push({field,input,defaultLiteral:object?undefined:field.defaultValue?.value});});
  I18n.setText($('#instance-create-title'),object?'Edit object':'Create object');I18n.setText(form.querySelector('[type=submit]'),object?'Save':'Create object');
  form.elements.objectKey.readOnly=Boolean(object);form.elements.objectKey.value=object?.object_key||'';
  $('#instance-create-meta').textContent=`${type.displayName} · ${binding.display_name} · R${binding.release_number} · v${resource.version}${object?' · '+t('Revision')+' '+object.revision:''}`;
  instanceCreateContext={project,base,bindingRevision:binding.revision,object,inputs,onSaved:async()=>{await refresh(!object);}};
  $('#instance-create-dialog').showModal();(object&&inputs.length?inputs[0].input:form.elements.objectKey).focus();
 };
 const column=(title,field,extra={})=>({title,field,titleFormatter:()=>element('span',title),formatter:cell=>{const value=cell.getValue();return element('span',value===null||value===undefined?'—':String(value));},minWidth:120,...extra});
 const selectionStatus=element('span',undefined,'data-grid-selection-status');heading.append(selectionStatus);let selectPage;
 const columns=[{title:'',field:'_selection',width:44,minWidth:44,maxWidth:44,frozen:true,headerSort:false,resizable:false,hozAlign:'center',headerHozAlign:'center',
  titleFormatter:()=>{selectPage=element('input');selectPage.type='checkbox';selectPage.setAttribute('aria-label',t('Select current page'));selectPage.addEventListener('click',event=>event.stopPropagation());selectPage.addEventListener('change',()=>{if(selectPage.checked)grid.selectRow('active');else grid.deselectRow();});return selectPage;},
  formatter:cell=>{const check=element('input'),row=cell.getRow();check.type='checkbox';check.checked=row.isSelected();check.setAttribute('aria-label',t('Select object {key}',{key:row.getData().object_key}));check.addEventListener('click',event=>event.stopPropagation());check.addEventListener('change',()=>row.toggleSelect());return check;}
 },column(t('Object key'),'object_key',{frozen:true,width:180})];
 fields.forEach(field=>columns.push(column(field.displayName+(field.required?' *':''),`properties.${field.apiName}`,{width:field.type==='TIMESTAMP'?210:170,formatter:cell=>{
  const value=cell.getValue();let display=value===null||value===undefined?'—':String(value);
  if(value!==null&&value!==undefined){if(field.enumValues?.length)display=field.enumValues.find(option=>option.value===value)?.label||String(value);if(field.type==='BOOLEAN')display=t(value?'True':'False');if(field.type==='TIMESTAMP'&&!Number.isNaN(Date.parse(value)))display=new Date(value).toLocaleString(I18n.language);}
  if(field.type==='ATTACHMENT'&&typeof value==='string'){try{const url=new URL(value);if(['http:','https:'].includes(url.protocol)){const link=element('a',t('Open attachment'));link.href=url.href;link.target='_blank';link.rel='noopener noreferrer';link.title=value;return link;}}catch{}}
  return element('span',display);
 }})));
 columns.push(column(t('Revision'),'revision',{width:90,minWidth:80,hozAlign:'right'}));
 if(writable)columns.push(column(t('Actions'),'_actions',{frozen:true,width:90,minWidth:90,headerSort:false,formatter:cell=>{
  const button=element('button',t('Edit'),'small-action');button.type='button';button.addEventListener('click',async event=>{event.stopPropagation();if(button.disabled)return;button.disabled=true;error.textContent='';
   try{const latest=await request(`${base}/${cell.getRow().getData().id}`);if(container.isConnected&&project===projectId&&pageRoute.tab==='data-space')openEditor(latest);}
   catch(problem){error.textContent=t(problem.message);}finally{button.disabled=false;}
  });return button;
 }}));
 grid=new Tabulator(host,{
  index:'id',columns,layout:'fitDataStretch',height:'calc(100dvh - 230px)',rowHeight:40,movableColumns:true,sortMode:'remote',columnHeaderSortMulti:false,
  selectableRows:true,selectableRowsPersistence:false,pagination:true,paginationMode:'remote',paginationSize:20,paginationSizeSelector:[5,10,20,50,100],paginationCounter:(size,start,page,total)=>t('{count} objects',{count:total||0}),
  locale:I18n.language==='zh-CN'?'zh-CN':false,langs:{'zh-CN':{pagination:{page_size:'每页',first:'首页',first_title:'首页',last:'末页',last_title:'末页',prev:'上一页',prev_title:'上一页',next:'下一页',next_title:'下一页',all:'全部'},ajax:{loading:'正在加载…',error:'加载失败'}}},
  dataLoader:false,placeholder:t('No objects found.'),dataLoaderLoading:t('Loading resources…'),dataLoaderError:t('Unable to load objects. Retry the query.'),
  persistence:{columns:['width','visible']},persistenceMode:'local',persistenceID:`objects-${currentAccount.id}-${project}-${binding.ontology_id}-${resource.resourceId}-v${resource.version}-selection`,
  ajaxURL:`${base}/page`,ajaxRequestFunc:async(url,config,params)=>{
   const query=new URLSearchParams({page:params.page||1,size:params.size||20,...appliedFilter});const sorter=(params.sort||params.sorters)?.[0];if(sorter){query.set('sortField',sorter.field);query.set('sortDir',sorter.dir);}
   const sequence=++gridRequest;host.setAttribute('aria-busy','true');
   const indicator=setTimeout(()=>{if(sequence===gridRequest&&host.isConnected)loadStatus.textContent=t('Updating objects…');},180);
   try{const response=await request(`${base}/page?${query}`);if(sequence===gridRequest)error.textContent='';return response;}
   catch(problem){if(sequence===gridRequest)error.textContent=t(problem.message);throw problem;}
   finally{clearTimeout(indicator);if(sequence===gridRequest){loadStatus.textContent='';host.removeAttribute('aria-busy');}}
  }
 });runtimeGrid=grid;
 grid.on('rowSelectionChanged',data=>{
  const rows=grid.getRows('active');selectionStatus.textContent=data.length?t('{count} selected',{count:data.length}):'';
  if(selectPage){selectPage.checked=rows.length>0&&rows.every(row=>row.isSelected());selectPage.indeterminate=data.length>0&&!selectPage.checked;selectPage.disabled=rows.length===0;}
  rows.forEach(row=>{const check=row.getElement().querySelector('[tabulator-field="_selection"] input');if(check)check.checked=row.isSelected();});
 });
 grid.on('dataProcessed',()=>{grid.deselectRow();if(selectPage)selectPage.disabled=grid.getRows('active').length===0;});
 filter.addEventListener('submit',async event=>{event.preventDefault();appliedFilter=value.value===''?{}:property.value?{property:property.value,value:value.value}:{objectKey:value.value};try{await refresh(true);}catch{}});
 const chooser=element('details',undefined,'data-grid-columns');chooser.append(element('summary',t('Columns')));const options=element('div',undefined,'data-grid-column-menu');chooser.append(options);filter.append(chooser);
 const paintColumns=()=>{options.replaceChildren();for(const field of fields){const col=grid.getColumn(`properties.${field.apiName}`);if(!col)continue;const label=element('label'),check=element('input');check.type='checkbox';check.setAttribute('aria-label',field.displayName);check.checked=col.isVisible();check.addEventListener('change',()=>col.toggle());label.append(check,element('span',field.displayName));options.append(label);}};
 chooser.addEventListener('toggle',()=>{if(chooser.open)paintColumns();});
 if(!writable)return;
 const create=element('button',t('New'),'button');create.type='button';search.after(create);
 create.addEventListener('click',()=>openEditor(null));
}
let instanceCreateContext=null;
$('#instance-create-cancel').addEventListener('click',()=>{if($('#instance-create-form').getAttribute('aria-busy')!=='true')$('#instance-create-dialog').close();});
submit('#instance-create-form',async form=>{
 const context=instanceCreateContext;if(!context||context.project!==projectId||pageRoute.tab!=='data-space')throw new Error('Binding changed; reload before creating objects');
 const cancel=$('#instance-create-cancel');cancel.disabled=true;
 try{const properties=runtimeValues(context.inputs);await request(context.object?`${context.base}/${context.object.id}`:context.base,{method:context.object?'PUT':'POST',body:JSON.stringify({...(context.object?{expectedRevision:context.object.revision}:{objectKey:form.elements.objectKey.value}),properties,expectedBindingRevision:context.bindingRevision})});await context.onSaved();}
 finally{cancel.disabled=false;}
});
