const {test}=require('node:test');const assert=require('node:assert/strict');const vm=require('node:vm');const fs=require('node:fs');
const source=fs.readFileSync('ontology-server/src/main/resources/static/workspace.js','utf8');
function fixture(){
 const control=(disabled=false)=>({disabled,isConnected:true,dataset:{},hidden:true,classList:{add(){},remove(){},toggle(){}},setAttribute(k,v){this[k]=v;},removeAttribute(k){delete this[k];}});
 const button=control(),restricted=control(true),feedback=control();let resolve,reject,calls=0;
 const context=vm.createContext({$:()=>feedback,t:x=>x,I18n:{setText(n,x){n.text=x;}},clearTimeout(){},setTimeout(){},sessionStorage:{getItem(){return null;},removeItem(){}},document:{body:{append(){}},activeElement:button,querySelectorAll:selector=>selector==='dialog[open]'?[]:[button,restricted]},ontologyAuth:{request(){calls++;return new Promise((a,b)=>{resolve=a;reject=b;});}},location:{assign(){}}});
 vm.runInContext(source.slice(source.indexOf('let mutationPending'),source.indexOf('async function all(')),context);
 return {context,button,restricted,feedback,finish:()=>resolve({id:'new'}),fail:()=>reject(new Error('Network failed')),calls:()=>calls};
}
test('mutation blocks duplicate requests and restores original control permissions',async()=>{
 const f=fixture(),pending=f.context.request('/api/v1/projects',{method:'POST'});
 assert.equal(f.button.disabled,true);assert.equal(f.button['aria-busy'],'true');assert.equal(f.feedback.text,'Processing…');
 await assert.rejects(f.context.request('/api/v1/projects',{method:'POST'}),/already in progress/);assert.equal(f.calls(),1);
 f.finish();await pending;assert.equal(f.button.disabled,false);assert.equal(f.restricted.disabled,true);assert.equal(f.button['aria-busy'],undefined);assert.equal(f.feedback.text,'Created successfully.');
});
test('failed mutation restores controls, hides success feedback and allows retry',async()=>{
 const f=fixture(),pending=f.context.request('/api/v1/projects/1',{method:'DELETE'});f.fail();await assert.rejects(pending,/Network failed/);assert.equal(f.feedback.hidden,true);assert.equal(f.button.disabled,false);
 const retry=f.context.request('/api/v1/projects/1',{method:'DELETE'});f.finish();await retry;assert.equal(f.feedback.text,'Removed successfully.');
});
