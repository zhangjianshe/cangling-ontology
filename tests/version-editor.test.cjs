const {test}=require('node:test');const assert=require('node:assert/strict');const vm=require('node:vm');const fs=require('node:fs');
const source=fs.readFileSync('ontology-server/src/main/resources/static/workspace.js','utf8');const ctx=vm.createContext({});
vm.runInContext(source.slice(source.indexOf('function canEditVersion('),source.indexOf('function editorProperties(')),ctx);
test('only explicit writers can edit drafts; published and unknown states stay read-only',()=>{
 for(const role of ['OWNER','EDITOR'])assert.equal(ctx.canEditVersion(role,'DRAFT'),true);
 for(const role of ['VIEWER',undefined,'ADMIN',''])assert.equal(ctx.canEditVersion(role,'DRAFT'),false);
 for(const role of ['OWNER','EDITOR','VIEWER'])for(const state of ['PUBLISHED',undefined,''])assert.equal(ctx.canEditVersion(role,state),false);
});
test('draft request carries the fetched revision and exact optional flags without changing identity',()=>{
 const properties=[{apiName:'notes',displayName:'备注',type:'STRING',required:false}];
 const payload=ctx.draftPayload({elements:{displayName:{value:'巡查任务'},description:{value:''}}},properties,7);
 assert.deepEqual(JSON.parse(JSON.stringify(payload)),{expectedRevision:7,displayName:'巡查任务',description:'',properties});assert.equal('apiName' in payload,false);assert.equal('version' in payload,false);
});
