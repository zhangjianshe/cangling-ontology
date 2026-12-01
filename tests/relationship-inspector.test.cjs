const {test}=require('node:test');const assert=require('node:assert/strict');const vm=require('node:vm');const fs=require('node:fs');
const source=fs.readFileSync('ontology-server/src/main/resources/static/workspace.js','utf8');
function fixture(){
 let resolve;const painted=[],inspector={clears:0,inert:false,querySelector(){return true;},replaceChildren(){this.clears++;},setAttribute(){},removeAttribute(){}};
 const ctx=vm.createContext({ontologyId:'ontology',loadId:1,detailRevision:0,selectedLinkId:'',selectedType:'object',pageRoute:{kind:'ontology'},history:{replaceState(){}},pageHref:()=>'/ontologies/test',renderModelConnections(){},$:selector=>selector==='#live-inspector'?inspector:{querySelectorAll:()=>[]},element:()=>({}),t:value=>value,root:'/api/v1/ontologies',links:[{id:'relation'}],all:()=>new Promise(done=>resolve=done),renderLinkInspector:(link,versions,preferred)=>painted.push({link,versions,preferred})});
 vm.runInContext(source.slice(source.indexOf('async function selectLink('),source.indexOf('function renderLinkInspector(')),ctx);
 return {ctx,painted,inspector,finish:versions=>resolve(versions)};
}
test('relation selection loads its exact requested version and clears object selection',async()=>{
 const f=fixture(),pending=f.ctx.selectLink('relation',2);assert.equal(f.inspector.clears,0);assert.equal(f.inspector.inert,true);f.finish([{version:2,status:'DRAFT'}]);await pending;
 assert.equal(f.inspector.inert,false);assert.equal(f.ctx.selectedType,'');assert.equal(f.ctx.pageRoute.type,null);assert.equal(f.ctx.pageRoute.link,'relation');assert.equal(f.painted[0].preferred,2);
});
test('late relationship responses cannot overwrite a newer object or relationship selection',async()=>{
 const f=fixture(),pending=f.ctx.selectLink('relation',1);f.ctx.detailRevision++;f.ctx.selectedLinkId='';f.finish([{version:1,status:'PUBLISHED'}]);await pending;assert.equal(f.painted.length,0);
});
