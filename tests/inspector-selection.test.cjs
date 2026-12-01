const {test}=require('node:test');const assert=require('node:assert/strict');const vm=require('node:vm');const fs=require('node:fs');
const source=fs.readFileSync('ontology-server/src/main/resources/static/workspace.js','utf8');
for(const kind of ['Type','Link'])test(`repeated ${kind} selection preserves loaded and pending inspector`,async()=>{
 const start=source.indexOf(`async function select${kind}(`),end=source.indexOf('\n}',start)+2;
 for(const state of ['loaded','pending']){
  const context={selectedType:kind==='Type'?'same':'',selectedLinkId:kind==='Link'?'same':'', $:()=>({querySelector:()=>state})};
  vm.createContext(context);vm.runInContext(source.slice(start,end),context);
  await (kind==='Type'?context.selectType('same',{reuse:true}):context.selectLink('same',undefined,{reuse:true}));
 }
});
