const {test}=require('node:test');const assert=require('node:assert/strict');const vm=require('node:vm');const fs=require('node:fs');
const source=fs.readFileSync('ontology-server/src/main/resources/static/workspace.js','utf8');const ctx=vm.createContext({});
vm.runInContext(source.slice(source.indexOf('function chooseObjectVersion('),source.indexOf('function renderObjectInspector(')),ctx);
test('inspector defaults to the latest published definition instead of a newer draft',()=>{
 const versions=[{version:3,status:'DRAFT'},{version:1,status:'PUBLISHED'},{version:2,status:'PUBLISHED'}];
 assert.equal(ctx.chooseObjectVersion(versions).version,2);assert.equal(ctx.chooseObjectVersion(versions,'1').version,1);assert.equal(ctx.chooseObjectVersion(versions,3).status,'DRAFT');assert.equal(versions[0].version,3);
});
test('inspector recovers from missing selections and supports initial drafts and empty lists',()=>{
 assert.equal(ctx.chooseObjectVersion([{version:1,status:'DRAFT'}],9).version,1);
 assert.equal(ctx.chooseObjectVersion([],1),undefined);
});
