((root)=>{
 const numeric=typeof module!=='undefined'?require('./numeric-constraints.js'):root.NumericConstraints;
 function validate(field,literal){
  if(typeof literal!=='string')throw new Error('Invalid default value');
  if(field.required&&literal==='')throw new Error('Required default value cannot be empty');
  switch(field.type){
   case 'STRING':if(literal.length>(field.maxLength??4000))throw new Error('Default value exceeds maximum length');if(field.enumValues?.length&&!field.enumValues.some(option=>option.value===literal))throw new Error('Default value is outside enum');break;
   case 'TEXT':break;
   case 'BOOLEAN':if(!['true','false'].includes(literal))throw new Error('Invalid default value');break;
   case 'INTEGER':case 'LONG':case 'DECIMAL':
    if(!literal||literal!==literal.trim())throw new Error('Invalid default value');numeric.parse(field.type,literal,literal);if(!numeric.validate(literal,field.numericRange))throw new Error('Default value is outside numeric range');break;
   case 'ATTACHMENT':{let url;try{url=new URL(literal);}catch{throw new Error('Invalid default value');}if(!['http:','https:'].includes(url.protocol)||!url.hostname||url.username||url.password||/\s/.test(literal)||literal.length>4000)throw new Error('Invalid default value');break;}
   case 'DATE':if(!validDate(literal))throw new Error('Invalid default value');break;
   case 'TIMESTAMP':{const offset=literal.match(/([+-])(\d{2}):(\d{2})$/);if(offset&&(Number(offset[2])>18||Number(offset[3])>59||Number(offset[2])===18&&Number(offset[3])!==0))throw new Error('Invalid default value');if(!/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}(?::\d{2}(?:\.\d{1,9})?)?(?:Z|[+-]\d{2}:\d{2})$/.test(literal)||!validDate(literal.slice(0,10))||!Number.isFinite(Date.parse(literal)))throw new Error('Invalid default value');break;}
   default:throw new Error('Invalid default value');
  }
  return {value:literal};
 }
 function validDate(value){if(!/^\d{4}-\d{2}-\d{2}$/.test(value))return false;const date=new Date(value+'T00:00:00Z');return Number.isFinite(date.getTime())&&date.toISOString().slice(0,10)===value;}
 function initialValue(field,object){return object?object.properties[field.apiName]:field.defaultValue?.value;}
 const api={validate,initialValue};if(typeof module!=='undefined')module.exports=api;else root.PropertyDefaults=api;
})(typeof window==='undefined'?globalThis:window);
