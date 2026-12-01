const {test}=require('node:test');
const assert=require('node:assert/strict');
const fs=require('node:fs');
const vm=require('node:vm');
const source=fs.readFileSync('ontology-server/src/main/resources/static/workspace.js','utf8');
function fixture(){
  const nodes=new Map();let closed;
  const dialog={returnValue:'',showModal(){this.open=true;},addEventListener(event,handler){if(event==='close')closed=handler;}};
  nodes.set('#action-confirmation',dialog);
  const context=vm.createContext({$:key=>{if(!nodes.has(key))nodes.set(key,{});return nodes.get(key);},I18n:{setText(node,text){node.textContent=text;}}});
  vm.runInContext(source.slice(source.indexOf('let confirmationPending'),source.indexOf('function message(')),context);
  return {ask:()=>context.confirmAction('Remove reference','Example ontology','Impact description'),close(value){dialog.returnValue=value;dialog.open=false;closed();},dialog,nodes};
}
test('confirmation defaults to cancellation and shows the exact target and impact',async()=>{
 const f=fixture(),pending=f.ask();assert.equal(f.dialog.returnValue,'cancel');assert.equal(f.nodes.get('#action-confirmation-target').textContent,'Example ontology');assert.equal(f.nodes.get('#action-confirmation-impact').textContent,'Impact description');f.close('cancel');assert.equal(await pending,false);
});
test('only the explicit confirm result permits the operation; duplicate requests are rejected',async()=>{
 const f=fixture(),pending=f.ask();assert.equal(await f.ask(),false);f.close('confirm');assert.equal(await pending,true);const next=f.ask();f.close('');assert.equal(await next,false);
});
