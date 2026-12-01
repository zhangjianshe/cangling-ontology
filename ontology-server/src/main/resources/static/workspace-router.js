((root) => {
  const uuid = value => /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(value || '');
  function parse(input) {
    let url; try { url = new URL(input, 'https://workspace.invalid'); } catch { return {kind:'not-found'}; }
    let path;try { path=decodeURIComponent(url.pathname); }catch{return {kind:'not-found'};}
    if(path==='/workspace.html')path='/ontologies';
    const match=path.match(/^\/(ontologies|projects)(?:\/([^/]+))?\/?$/);
    if(!match || match[2]&&!uuid(match[2]))return {kind:'not-found'};
    const space=url.searchParams.get('space');
    if(space && !['personal','shared'].includes(space) && !uuid(space))return {kind:'not-found'};
    const result={kind:match[2]?(match[1]==='ontologies'?'ontology':'project'):(match[1]==='ontologies'?'ontology-list':'project-list'),space:space?.toLowerCase()||null};
    if(match[2])result.id=match[2].toLowerCase();
    if(result.kind==='project'){const tab=url.searchParams.get('tab')||'references';if(!['references','data-space','members','settings'].includes(tab))return {kind:'not-found'};result.tab=tab;}
    if(result.kind==='ontology'){
      const project=url.searchParams.get('project'),type=url.searchParams.get('type'),view=url.searchParams.get('view')||'objects';
      if(project&&!uuid(project)||type&&!uuid(type)||!['objects','relationships','versions','permissions'].includes(view))return {kind:'not-found'};
      const link=url.searchParams.get('link'),linkVersion=url.searchParams.get('linkVersion');
      if(link&&!uuid(link)||link&&type||linkVersion&&(!link||!/^\d+$/.test(linkVersion)||!Number.isSafeInteger(Number(linkVersion))||Number(linkVersion)<1))return {kind:'not-found'};
      result.project=project?.toLowerCase()||null;result.type=type?.toLowerCase()||null;result.view=view;
      if(link)result.link=link.toLowerCase();if(linkVersion)result.linkVersion=Number(linkVersion);
    }
    return result;
  }
  function href(route){
    const base=route.kind==='project'||route.kind==='project-list'?'/projects':'/ontologies';
    const params=new URLSearchParams();if(route.space)params.set('space',route.space);
    if(route.kind==='project'&&route.tab&&route.tab!=='references')params.set('tab',route.tab);
    if(route.kind==='ontology'){if(route.project)params.set('project',route.project);if(route.link){params.set('link',route.link);if(route.linkVersion)params.set('linkVersion',route.linkVersion);}else if(route.type)params.set('type',route.type);if(route.view&&route.view!=='objects')params.set('view',route.view);}
    return base+(route.id?'/'+encodeURIComponent(route.id):'')+(params.size?'?'+params:'');
  }
  function safeNext(value){
    if(typeof value!=='string'||value.length>2048||!value.startsWith('/')||value.startsWith('//')||value.includes('\\'))return '/ontologies';
    const route=parse(value);return route.kind==='not-found'?'/ontologies':href(route);
  }
  const api={parse,href,safeNext};if(typeof module==='object')module.exports=api;else root.WorkspaceRoutes=api;
})(typeof window==='object'?window:globalThis);
