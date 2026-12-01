((root) => {
  const clamp = value => Math.min(2, Math.max(.4, value));
  const zoomAt = (view, scale, point) => {
    scale = clamp(scale);
    const ratio = scale / view.scale;
    return {scale, x:point.x-(point.x-view.x)*ratio, y:point.y-(point.y-view.y)*ratio};
  };
  const moveNode = (node, delta, scale) => ({x:node.x+delta.x/scale,y:node.y+delta.y/scale});
  const wheelZoomDelta = event => event.shiftKey ? (event.deltaY || event.deltaX || 0) : null;
  const dragMode = (overNode, button) => button === 2 && !overNode ? 'pan' : button === 0 && overNode ? 'node' : null;
  const canConnect = (source,target) => !!source && !!target && source !== target;
  const visibleLinks = links => links.filter(link => link.status === 'PUBLISHED' || link.status === 'DRAFT');
  const edgeOffset = (links,link) => {
    const pair = item => [item.sourceObjectTypeId,item.targetObjectTypeId].sort().join('/');
    const siblings=links.filter(item=>pair(item)===pair(link));
    return (siblings.findIndex(item=>item.id===link.id)-(siblings.length-1)/2)*48;
  };
  const cardinalityEnds = value => ({ONE_TO_ONE:['1','1'],ONE_TO_MANY:['1','*'],MANY_TO_ONE:['*','1'],MANY_TO_MANY:['*','*']})[value] || ['?','?'];
  const relationCurve = (source,target,fromSize,toSize,offset=0,self=false) => {
    if(self){
      const y=source.y-fromSize.height/2,lift=Math.min(72,Math.max(24,(y-10)/.75));
      return {start:{x:source.x-fromSize.width*.22,y},c1:{x:source.x-fromSize.width*.22-50,y:y-lift},c2:{x:source.x+fromSize.width*.22+50,y:y-lift},end:{x:source.x+fromSize.width*.22,y}};
    }
    const dx=target.x-source.x,dy=target.y-source.y;
    if(Math.abs(dx)>=Math.abs(dy)){
      const sign=dx>=0?1:-1,start={x:source.x+sign*fromSize.width/2,y:source.y},end={x:target.x-sign*toSize.width/2,y:target.y};
      const reach=Math.max(32,Math.abs(end.x-start.x)/2);
      return {start,c1:{x:start.x+sign*reach,y:start.y+offset},c2:{x:end.x-sign*reach,y:end.y+offset},end};
    }
    const sign=dy>=0?1:-1,start={x:source.x,y:source.y+sign*fromSize.height/2},end={x:target.x,y:target.y-sign*toSize.height/2};
    const reach=Math.max(32,Math.abs(end.y-start.y)/2);
    return {start,c1:{x:start.x+offset,y:start.y+sign*reach},c2:{x:end.x+offset,y:end.y-sign*reach},end};
  };
  const cubicPoint = (curve,t) => {
    const u=1-t;return {x:u*u*u*curve.start.x+3*u*u*t*curve.c1.x+3*u*t*t*curve.c2.x+t*t*t*curve.end.x,y:u*u*u*curve.start.y+3*u*u*t*curve.c1.y+3*u*t*t*curve.c2.y+t*t*t*curve.end.y};
  };
  const geometry = {zoomAt, moveNode, wheelZoomDelta, dragMode, canConnect, visibleLinks, edgeOffset, cardinalityEnds, relationCurve, cubicPoint};
  if(typeof module === 'object') module.exports = geometry; else root.CanvasGeometry = geometry;
})(typeof window === 'object' ? window : globalThis);
