((root)=>{
 const numeric=typeof module!=='undefined'?require('./numeric-constraints.js'):root.NumericConstraints;
 function compare(before,after,kind='OBJECT_TYPE'){
  const changes=[];
  const add=(field,oldValue,newValue,property)=>{if((oldValue??'')!==(newValue??''))changes.push({field,before:oldValue??null,after:newValue??null,...(property?{property}:{})});};
  for(const field of ['displayName','description'])add(field,before[field],after[field]);
  if(kind==='LINK_TYPE'){
   for(const field of ['sourceObjectTypeId','sourceVersion','targetObjectTypeId','targetVersion','cardinality'])add(field,before[field],after[field]);
  }else{
   const old=new Map((before.properties||[]).map(p=>[p.apiName,p]));const next=new Map((after.properties||[]).map(p=>[p.apiName,p]));
   for(const [name,value] of old){
    const updated=next.get(name);
    if(!updated){changes.push({field:'removed',property:name,before:value,after:null});continue;}
    for(const field of ['displayName','type','required'])add(field,value[field],updated[field],name);
    const oldLength=value.type==='STRING'?(value.maxLength??4000):null,newLength=updated.type==='STRING'?(updated.maxLength??4000):null;add('maxLength',oldLength,newLength,name);
    if(JSON.stringify(value.defaultValue??null)!==JSON.stringify(updated.defaultValue??null))changes.push({field:'defaultValue',property:name,before:value.defaultValue??null,after:updated.defaultValue??null});
    const oldRange=numeric.normalize(value.numericRange),newRange=numeric.normalize(updated.numericRange);if(JSON.stringify(oldRange)!==JSON.stringify(newRange))changes.push({field:'numericRange',property:name,before:oldRange,after:newRange});
    if(JSON.stringify(value.enumValues||[])!==JSON.stringify(updated.enumValues||[]))changes.push({field:'enumValues',property:name,before:value.enumValues||[],after:updated.enumValues||[]});
   }
   for(const [name,value] of next)if(!old.has(name))changes.push({field:'added',property:name,before:null,after:value});
  }
  return changes;
 }
 function compareManifests(before,after){
  const key=entry=>`${entry.kind}/${entry.resourceId}`;
  const old=new Map((before.resources||[]).map(entry=>[key(entry),entry]));const next=new Map((after.resources||[]).map(entry=>[key(entry),entry]));const changes=[];
  for(const [id,entry] of old){
   const updated=next.get(id);
   if(!updated){changes.push({kind:entry.kind,resourceId:entry.resourceId,status:'removed',before:entry,after:null,changes:[]});continue;}
   const definitions=compare(entry.definition||{},updated.definition||{},entry.kind);
   if(entry.version!==updated.version||definitions.length)changes.push({kind:entry.kind,resourceId:entry.resourceId,status:'changed',before:entry,after:updated,changes:definitions});
  }
  for(const [id,entry] of next)if(!old.has(id))changes.push({kind:entry.kind,resourceId:entry.resourceId,status:'added',before:null,after:entry,changes:[]});
  return changes.sort((a,b)=>`${a.kind}/${a.resourceId}`.localeCompare(`${b.kind}/${b.resourceId}`));
 }
 const api={compare,compareManifests};if(typeof module==='object'&&module.exports)module.exports=api;else root.VersionDiff=api;
})(typeof globalThis==='undefined'?this:globalThis);
