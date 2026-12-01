const {test}=require('node:test');const assert=require('node:assert/strict');const vm=require('node:vm');const fs=require('node:fs');
const source=fs.readFileSync('ontology-server/src/main/resources/static/workspace.js','utf8');const ctx=vm.createContext({});
vm.runInContext(source.slice(source.indexOf('function propertyPayload('),source.indexOf('function editorProperties(')),ctx);
function row(type,state){return {propertyConstraints:state,querySelector:selector=>({value:selector==='.property-type'?type:selector==='.property-api'?'status':'状态'})};}
test('constraints preserve scalar STRING and copy enum options independently',()=>{
 const state={required:true,maxLength:64,enumValues:[{value:'pending',label:'待执行'}]},actual=ctx.propertyPayload(row('STRING',state));
 assert.deepEqual(JSON.parse(JSON.stringify(actual)),{apiName:'status',displayName:'状态',type:'STRING',required:true,maxLength:64,enumValues:[{value:'pending',label:'待执行'}]});actual.enumValues[0].label='changed';assert.equal(state.enumValues[0].label,'待执行');
});
test('switching to TEXT or ATTACHMENT strips incompatible string constraints',()=>{
 for(const type of ['TEXT','ATTACHMENT','INTEGER']){const actual=ctx.propertyPayload(row(type,{required:true,maxLength:64,enumValues:[{value:'x',label:'X'}]}));assert.equal(actual.type,type);assert.equal(actual.required,true);assert.equal('maxLength' in actual,false);assert.equal('enumValues' in actual,false);}
});
test('legacy STRING state defaults to length 4000 with no enum constraint',()=>{
 const actual=ctx.propertyPayload(row('STRING',undefined));assert.equal(actual.maxLength,4000);assert.equal(actual.required,false);assert.equal('enumValues' in actual,false);
});

test('numeric range payload preserves exact bounds and drops them for other types',()=>{const numericRange={minimum:'9223372036854775806',maximum:'9223372036854775807',minimumInclusive:true,maximumInclusive:false};const actual=ctx.propertyPayload(row('LONG',{numericRange}));assert.deepEqual(JSON.parse(JSON.stringify(actual.numericRange)),numericRange);actual.numericRange.minimum='0';assert.equal(numericRange.minimum,'9223372036854775806');assert.equal('numericRange' in ctx.propertyPayload(row('TEXT',{numericRange})),false);});
