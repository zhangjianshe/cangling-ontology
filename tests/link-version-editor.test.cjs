const {test}=require('node:test');const assert=require('node:assert/strict');const vm=require('node:vm');const fs=require('node:fs');
const source=fs.readFileSync('ontology-server/src/main/resources/static/workspace.js','utf8');const ctx=vm.createContext({});
vm.runInContext(source.slice(source.indexOf('function linkDefinitionPayload('),source.indexOf('function prepareLinkDialog(')),ctx);
const values={apiName:'monitors',displayName:'监测',description:'Pinned endpoints',sourceEndpoint:'source-id/3',targetEndpoint:'target-id/7',cardinality:'MANY_TO_ONE'};
test('new relationship draft carries exact endpoint versions and stable API name',()=>{
 const payload=JSON.parse(JSON.stringify(ctx.linkDefinitionPayload(values,null)));
 assert.equal(payload.apiName,'monitors');assert.equal(payload.sourceObjectTypeId,'source-id');assert.equal(payload.sourceVersion,3);assert.equal(payload.targetVersion,7);assert.equal(payload.cardinality,'MANY_TO_ONE');assert.equal('expectedRevision' in payload,false);assert.equal('sourceEndpoint' in payload,false);
});
test('editing a relationship uses the fetched revision and excludes identity changes',()=>{
 const edited={...values,apiName:'must-not-change',expectedRevision:999,description:''};
 const payload=JSON.parse(JSON.stringify(ctx.linkDefinitionPayload(edited,{revision:4})));
 assert.equal(payload.expectedRevision,4);assert.equal('apiName' in payload,false);assert.equal(payload.description,'');assert.equal(edited.sourceEndpoint,'source-id/3');assert.equal(payload.targetObjectTypeId,'target-id');
});
