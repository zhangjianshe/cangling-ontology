const {test}=require('node:test');const assert=require('node:assert/strict');const defaults=require('../ontology-server/src/main/resources/static/property-defaults.js');const numeric=require('../ontology-server/src/main/resources/static/numeric-constraints.js');const vm=require('node:vm');const fs=require('node:fs');
test('zero false and empty string remain configured defaults',()=>{
 for(const [type,value] of [['INTEGER','0'],['BOOLEAN','false'],['STRING',''],['TEXT','']])assert.deepEqual(defaults.validate({type},value),{value});
 assert.equal(defaults.validate({type:'LONG'},'9223372036854775807').value,'9223372036854775807');
});
test('defaults must obey type length enum and numeric boundaries',()=>{
 for(const [field,value] of [[{type:'INTEGER'},''],[{type:'INTEGER'},' 1 '],[{type:'DECIMAL'},''],[{type:'INTEGER'},'1.5'],[{type:'BOOLEAN'},'0'],[{type:'STRING',required:true},''],[{type:'STRING',maxLength:2},'abc'],[{type:'STRING',enumValues:[{value:'pending'}]},'other'],[{type:'DECIMAL',numericRange:{minimum:'0',maximum:'100',maximumInclusive:false}},'100'],[{type:'DATE'},'2026-02-30'],[{type:'TIMESTAMP'},'2026-12-01T10:00:00'],[{type:'ATTACHMENT'},'javascript:alert(1)']])assert.throws(()=>defaults.validate(field,value));
 assert.equal(defaults.validate({type:'DATE'},'2026-12-01').value,'2026-12-01');
});
test('prefill only applies to new objects, keeping existing missing and null values',()=>{
 const field={apiName:'score',defaultValue:{value:'0'}};assert.equal(defaults.initialValue(field,null),'0');assert.equal(defaults.initialValue(field,{properties:{}}),undefined);assert.equal(defaults.initialValue(field,{properties:{score:null}}),null);
});
const source=fs.readFileSync('ontology-server/src/main/resources/static/workspace.js','utf8'),ctx=vm.createContext({NumericConstraints:numeric,t:key=>key});vm.runInContext(source.slice(source.indexOf('function runtimeValues('),source.indexOf('function renderRuntimeObjectType(')),ctx);
test('unchanged prefills are left to server while explicit clearing suppresses defaults',()=>{
 const values=ctx.runtimeValues([{field:{apiName:'long',type:'LONG'},input:{value:'9223372036854775807'},defaultLiteral:'9223372036854775807'},{field:{apiName:'flag',type:'BOOLEAN'},input:{value:''},defaultLiteral:'false'},{field:{apiName:'name',type:'STRING'},input:{value:''},defaultLiteral:'Name'},{field:{apiName:'score',type:'INTEGER'},input:{value:''},defaultLiteral:'0'}]);
 assert.deepEqual(JSON.parse(JSON.stringify(values)),{flag:null,name:'',score:null});
 assert.deepEqual(JSON.parse(JSON.stringify(ctx.runtimeValues([{field:{apiName:'score',type:'INTEGER'},input:{value:''}}]))),{});
});
