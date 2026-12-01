const {test}=require('node:test');
const assert=require('node:assert/strict');
const {zoomAt,moveNode}=require('../ontology-server/src/main/resources/static/canvas-geometry.js');
test('zoom preserves the world coordinate beneath the cursor after pan',()=>{
 const view={x:83,y:-34,scale:.8},point={x:250,y:170};
 const next=zoomAt(view,1.6,point);
 assert.equal((point.x-next.x)/next.scale,(point.x-view.x)/view.scale);
 assert.equal((point.y-next.y)/next.scale,(point.y-view.y)/view.scale);
});
test('zoom limits use the clamped scale when computing translation',()=>{
 assert.deepEqual(zoomAt({x:0,y:0,scale:1},8,{x:100,y:50}),{x:-100,y:-50,scale:2});
 assert.equal(zoomAt({x:0,y:0,scale:1},.01,{x:0,y:0}).scale,.4);
});
test('drag uses world coordinates at different zoom levels',()=>{
 assert.deepEqual(moveNode({x:100,y:80},{x:40,y:-20},2),{x:120,y:70});
 assert.deepEqual(moveNode({x:100,y:80},{x:40,y:-20},.5),{x:180,y:40});
});

test('canvas wheel zoom requires Shift and supports vertical or horizontal wheel deltas',()=>{
 const {wheelZoomDelta}=require('../ontology-server/src/main/resources/static/canvas-geometry.js');
 assert.equal(wheelZoomDelta({shiftKey:false,deltaY:100}),null);
 assert.equal(wheelZoomDelta({shiftKey:true,deltaY:100,deltaX:0}),100);
 assert.equal(wheelZoomDelta({shiftKey:true,deltaY:0,deltaX:-80}),-80);
});

test('only right-dragging blank canvas pans; left node dragging still moves nodes',()=>{
 const {dragMode}=require('../ontology-server/src/main/resources/static/canvas-geometry.js');
 assert.equal(dragMode(false,0),null);
 assert.equal(dragMode(true,0),'node');
 assert.equal(dragMode(false,2),'pan');
 assert.equal(dragMode(true,2),null);
 assert.equal(dragMode(false,1),null);
});

test('relationship drag only accepts a different existing object as its target',()=>{
 const {canConnect}=require('../ontology-server/src/main/resources/static/canvas-geometry.js');
 assert.equal(canConnect('source','target'),true);
 assert.equal(canConnect('source','source'),false);
 assert.equal(canConnect('source',null),false);
 assert.equal(canConnect(null,'target'),false);
});

test('new saved draft relationships remain visible alongside published relationships',()=>{
 const {visibleLinks}=require('../ontology-server/src/main/resources/static/canvas-geometry.js');
 const links=[{id:'new',status:'DRAFT'},{id:'active',status:'PUBLISHED'},{id:'unknown',status:'UNKNOWN'}];
 assert.deepEqual(visibleLinks(links).map(link=>link.id),['new','active']);assert.equal(links.length,3);
});

test('parallel and opposite-direction relationships receive distinct centered curves',()=>{
 const {edgeOffset}=require('../ontology-server/src/main/resources/static/canvas-geometry.js');
 const links=[{id:'one',sourceObjectTypeId:'a',targetObjectTypeId:'b'},{id:'two',sourceObjectTypeId:'b',targetObjectTypeId:'a'}];
 assert.equal(edgeOffset(links,links[0]),-24);assert.equal(edgeOffset(links,links[1]),24);assert.equal(edgeOffset([links[0]],links[0]),0);
});

test('cardinality labels describe source and target ends for every relationship type',()=>{
 const {cardinalityEnds}=require('../ontology-server/src/main/resources/static/canvas-geometry.js');
 assert.deepEqual(cardinalityEnds('ONE_TO_ONE'),['1','1']);assert.deepEqual(cardinalityEnds('ONE_TO_MANY'),['1','*']);assert.deepEqual(cardinalityEnds('MANY_TO_ONE'),['*','1']);assert.deepEqual(cardinalityEnds('MANY_TO_MANY'),['*','*']);
});
test('directed curves attach to facing rectangle edges for horizontal and vertical layouts',()=>{
 const {relationCurve,cubicPoint}=require('../ontology-server/src/main/resources/static/canvas-geometry.js');const size={width:200,height:80};
 const right=relationCurve({x:100,y:100},{x:500,y:100},size,size);assert.deepEqual(right.start,{x:200,y:100});assert.deepEqual(right.end,{x:400,y:100});assert.deepEqual(cubicPoint(right,1),right.end);
 const left=relationCurve({x:500,y:100},{x:100,y:100},size,size);assert.equal(left.start.x,400);assert.equal(left.end.x,200);
 const down=relationCurve({x:100,y:100},{x:100,y:400},size,size);assert.equal(down.start.y,140);assert.equal(down.end.y,360);
});
test('self relationships have distinct source and target ports above their object',()=>{
 const {relationCurve,cubicPoint}=require('../ontology-server/src/main/resources/static/canvas-geometry.js');const curve=relationCurve({x:200,y:160},{x:200,y:160},{width:200,height:80},{width:200,height:80},0,true);
 assert.equal(curve.start.y,120);assert.equal(curve.end.y,120);assert.ok(curve.start.x<curve.end.x);assert.ok(cubicPoint(curve,.5).y<curve.start.y);
});
