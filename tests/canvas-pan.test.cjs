const {test}=require('node:test');const assert=require('node:assert/strict');const vm=require('node:vm');const fs=require('node:fs');
const source=fs.readFileSync('ontology-server/src/main/resources/static/workspace.js','utf8');
function fixture(){
 const handlers={},classes=new Set(),captures=new Set(),layout={positions:new Map([['node',{x:0,y:0}]]),view:{x:0,y:0,scale:1}};
 const canvas={classList:{add:x=>classes.add(x),remove:(...xs)=>xs.forEach(x=>classes.delete(x))},addEventListener:(name,fn)=>handlers[name]=fn,setPointerCapture:x=>captures.add(x),hasPointerCapture:x=>captures.has(x),releasePointerCapture:x=>captures.delete(x),focus(){}};
 const ctx=vm.createContext({$:()=>canvas,ontologyId:'ontology',CanvasGeometry:require('../ontology-server/src/main/resources/static/canvas-geometry.js'),window:{addEventListener(){}},document:{addEventListener(){}},canvasLayout:()=>layout,applyCanvasView(){},renderModelConnections(){},selectType(){},suppressNodeClick:false,setTimeout(){}});
 vm.runInContext(source.slice(source.indexOf('const canvasViewport ='),source.indexOf('function zoomCanvas(')),ctx);
 const event=(button,overNode=false,x=0,y=0)=>({button,pointerId:1,clientX:x,clientY:y,target:{closest:selector=>overNode&&selector==='.type-card'?{dataset:{typeId:'node'}}:null},preventDefault(){}});
 return {handlers,classes,captures,layout,event};
}
test('right blank drag pans and pointer release clears cursor and capture',()=>{
 const f=fixture();f.handlers.pointerdown(f.event(2));f.handlers.pointermove(f.event(2,false,12,8));assert.deepEqual(f.layout.view,{x:12,y:8,scale:1});assert.equal(f.classes.has('is-panning'),true);
 f.handlers.pointerup({...f.event(2),type:'pointerup'});assert.equal(f.classes.has('is-panning'),false);assert.equal(f.captures.size,0);
});
test('blank left drag and node right drag do not pan; node left drag still moves the node',()=>{
 const f=fixture();f.handlers.pointerdown(f.event(0));f.handlers.pointermove(f.event(0,false,12,8));assert.equal(f.layout.view.x,0);
 f.handlers.pointerdown(f.event(2,true));f.handlers.pointermove(f.event(2,true,12,8));assert.equal(f.layout.view.x,0);assert.equal(f.layout.positions.get('node').x,0);
 f.handlers.pointerdown(f.event(0,true));f.handlers.pointermove(f.event(0,true,12,8));assert.equal(f.layout.positions.get('node').x,12);assert.equal(f.layout.view.x,0);
});
