const {test}=require('node:test');const assert=require('node:assert/strict');
const {compare}=require('../ontology-server/src/main/resources/static/version-diff.js');
const property={apiName:'name',displayName:'名称',type:'STRING',required:true};
test('object comparison identifies property additions, removals and changed constraints',()=>{
 const before={properties:[property,{...property,apiName:'old'}]};const after={properties:[{...property,type:'LONG',required:false},{...property,apiName:'new'}]};
 const changes=compare(before,after);assert.deepEqual(changes.map(c=>[c.property,c.field]),[['name','type'],['name','required'],['name','maxLength'],['old','removed'],['new','added']]);
 assert.equal(changes[0].before,'STRING');assert.equal(changes[0].after,'LONG');
});
test('property reordering and resource bookkeeping do not count as definition changes',()=>{
 const props=[property,{...property,apiName:'other'}];assert.deepEqual(compare({version:1,revision:1,status:'PUBLISHED',properties:props},{version:2,revision:4,status:'DRAFT',properties:[...props].reverse()}),[]);
});
test('relationship comparison retains exact endpoint IDs and versions and cardinality',()=>{
 const before={sourceObjectTypeId:'one',targetObjectTypeId:'two',sourceVersion:1,targetVersion:1,cardinality:'ONE_TO_ONE'};
 const after={...before,sourceObjectTypeId:'three',targetVersion:2,cardinality:'ONE_TO_MANY'};
 assert.deepEqual(compare(before,after,'LINK_TYPE').map(c=>c.field),['sourceObjectTypeId','targetVersion','cardinality']);
});
test('description removal and renames are visible and comparisons do not mutate inputs',()=>{
 const before={displayName:'旧名',description:'旧说明',properties:[property]},after={displayName:'新名',description:null,properties:[property]};const snapshot=JSON.stringify([before,after]);
 assert.deepEqual(compare(before,after).map(c=>c.field),['displayName','description']);assert.equal(JSON.stringify([before,after]),snapshot);
});
test('empty optional descriptions and missing property arrays compare consistently',()=>{
 assert.deepEqual(compare({description:null},{description:''}),[]);
 assert.equal(compare({}, {properties:[property]})[0].field,'added');
});
const {compareManifests}=require('../ontology-server/src/main/resources/static/version-diff.js');
const resource=(id,version,kind='OBJECT_TYPE',definition={})=>({resourceId:id,version,kind,definition});
test('release comparison includes additions, removals and changed versions with definitions',()=>{
 const before={resources:[resource('a',1),resource('gone',1)]};const after={resources:[resource('a',2,'OBJECT_TYPE',{displayName:'Updated'}),resource('new',1)]};
 const result=compareManifests(before,after);assert.deepEqual(result.map(c=>[c.resourceId,c.status]),[['a','changed'],['gone','removed'],['new','added']]);assert.equal(result[0].changes[0].field,'displayName');
});
test('release identity includes resource kind and ignores array order and pinned dependencies',()=>{
 const a=resource('same',1),b=resource('same',1,'LINK_TYPE');
 assert.deepEqual(compareManifests({resources:[a,b],dependencies:[resource('old',1)]},{resources:[b,a],dependencies:[]}),[]);
 assert.equal(compareManifests({resources:[a]},{resources:[b]}).length,2);
});
test('release comparison detects version advances even with unchanged definitions',()=>{
 const result=compareManifests({resources:[resource('a',1)]},{resources:[resource('a',2)]});assert.equal(result[0].status,'changed');assert.deepEqual(result[0].changes,[]);
});
test('release comparison is immutable and includes relationship fixed version changes',()=>{
 const before={resources:[resource('r',1,'LINK_TYPE',{sourceVersion:1,cardinality:'ONE_TO_ONE'})]},after={resources:[resource('r',2,'LINK_TYPE',{sourceVersion:2,cardinality:'ONE_TO_MANY'})]};
 const snapshot=JSON.stringify([before,after]);assert.deepEqual(compareManifests(before,after)[0].changes.map(c=>c.field),['sourceVersion','cardinality']);assert.equal(JSON.stringify([before,after]),snapshot);
});

test('enum comparison normalizes legacy definitions and detects code and label changes',()=>{
 assert.deepEqual(compare({properties:[property]},{properties:[{...property,enumValues:[]}]}),[]);
 const constrained={...property,enumValues:[{value:'pending',label:'待执行'}]};
 assert.equal(compare({properties:[property]},{properties:[constrained]})[0].field,'enumValues');
 assert.equal(compare({properties:[constrained]},{properties:[{...constrained,enumValues:[{value:'pending',label:'待处理'}]}]})[0].field,'enumValues');
});

test('string length comparison normalizes the legacy default and detects changes',()=>{
 assert.deepEqual(compare({properties:[property]},{properties:[{...property,maxLength:4000}]}),[]);
 assert.equal(compare({properties:[property]},{properties:[{...property,maxLength:64}]})[0].field,'maxLength');
});
test('range comparison distinguishes bounds and inclusivity while normalizing legacy constraints',()=>{
 const number={...property,type:'DECIMAL'},r={minimum:'0',maximum:'100',minimumInclusive:true,maximumInclusive:true};
 assert.deepEqual(compare({properties:[number]},{properties:[{...number,numericRange:{minimum:null,maximum:null}}]}),[]);
 assert.equal(compare({properties:[number]},{properties:[{...number,numericRange:r}]})[0].field,'numericRange');
 assert.deepEqual(compare({properties:[{...number,numericRange:r}]},{properties:[{...number,numericRange:{...r,maximum:'100.00'}}]}),[]);
 assert.equal(compare({properties:[{...number,numericRange:r}]},{properties:[{...number,numericRange:{...r,maximumInclusive:false}}]})[0].field,'numericRange');
});
test('default diff distinguishes absent, empty, zero and false and supports removal',()=>{
 assert.deepEqual(compare({properties:[property]},{properties:[{...property,defaultValue:null}]}),[]);
 for(const literal of ['','0','false']){const next={...property,defaultValue:{value:literal}};assert.equal(compare({properties:[property]},{properties:[next]})[0].field,'defaultValue');assert.equal(compare({properties:[next]},{properties:[property]})[0].field,'defaultValue');}
});
