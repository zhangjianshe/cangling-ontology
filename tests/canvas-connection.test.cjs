const {test}=require('node:test');const assert=require('node:assert/strict');const vm=require('node:vm');const fs=require('node:fs');
const source=fs.readFileSync('ontology-server/src/main/resources/static/workspace.js','utf8');
function fixture(target='target'){
 const handlers={},docHandlers={},windowHandlers={},classes=new Set(),captures=new Set(),opened=[];
 const canvas={classList:{add:x=>classes.add(x),remove:(...xs)=>xs.forEach(x=>classes.delete(x))},addEventListener:(name,fn)=>handlers[name]=fn,setPointerCapture:x=>captures.add(x),hasPointerCapture:x=>captures.has(x),releasePointerCapture:x=>captures.delete(x),querySelector:()=>null,querySelectorAll:()=>[],focus(){}};
 const layout={view:{x:0,y:0,scale:1},positions:new Map()};
 const ctx=vm.createContext({$:()=>canvas,ontologyId:'ontology',CanvasGeometry:require('../ontology-server/src/main/resources/static/canvas-geometry.js'),window:{addEventListener:(name,fn)=>windowHandlers[name]=fn},document:{addEventListener:(name,fn)=>docHandlers[name]=fn},canvasLayout:()=>layout,applyCanvasView(){},renderModelConnections(){},selectType(){},suppressNodeClick:false,setTimeout(){}});
 vm.runInContext(source.slice(source.indexOf('const canvasViewport ='),source.indexOf('function zoomCanvas(')),ctx);
 ctx.drawConnectionPreview=()=>{};ctx.connectionTargetAt=()=>target;ctx.openCanvasRelationship=(...ids)=>opened.push(ids);
 const event=(type='pointerdown',x=0,y=0)=>({type,button:0,pointerId:1,clientX:x,clientY:y,target:{closest:selector=>selector==='.type-card'?{dataset:{typeId:'source'}}:selector==='.link-handle'?{}:null},preventDefault(){}});
 return {handlers,docHandlers,windowHandlers,classes,captures,opened,event,layout};
}
test('dragging a connection handle to a different object opens one prefilled relationship flow without moving nodes or canvas',()=>{
 const f=fixture();f.handlers.pointerdown(f.event());f.handlers.pointermove(f.event('pointermove',30,20));f.handlers.pointerup(f.event('pointerup',30,20));
 assert.deepEqual(f.opened,[['source','target']]);assert.equal(f.layout.view.x,0);assert.equal(f.layout.positions.size,0);assert.equal(f.captures.size,0);assert.equal(f.classes.has('is-connecting'),false);
});
test('empty, same-node, stationary and canceled drops never open the relationship form',()=>{
 for(const target of [null,'source']){const f=fixture(target);f.handlers.pointerdown(f.event());f.handlers.pointermove(f.event('pointermove',30,20));f.handlers.pointerup(f.event('pointerup',30,20));assert.equal(f.opened.length,0);}
 const f=fixture();f.handlers.pointerdown(f.event());f.handlers.pointerup(f.event('pointerup'));assert.equal(f.opened.length,0);
 const canceled=fixture();canceled.handlers.pointerdown(canceled.event());canceled.handlers.pointermove(canceled.event('pointermove',30,20));canceled.handlers.pointercancel(canceled.event('pointercancel',30,20));assert.equal(canceled.opened.length,0);
});
test('Escape and window blur cancel connection gestures and release capture',()=>{
 for(const mode of ['escape','blur']){const f=fixture();f.handlers.pointerdown(f.event());f.handlers.pointermove(f.event('pointermove',30,20));if(mode==='escape')f.docHandlers.keydown({key:'Escape',preventDefault(){}});else f.windowHandlers.blur();assert.equal(f.opened.length,0);assert.equal(f.captures.size,0);assert.equal(f.classes.has('is-connecting'),false);}
});
