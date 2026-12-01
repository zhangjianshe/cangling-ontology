((root)=>{
 function decimal(input){
  let text=String(input);if(text.length>100)throw new Error('Invalid numeric range bound');
  const scientific=text.match(/^([+-]?)(\d+)(?:\.(\d+))?[eE]([+-]?\d+)$/);if(scientific){const exponent=Number(scientific[4]);if(!Number.isInteger(exponent)||Math.abs(exponent)>1000)throw new Error('Invalid numeric range bound');const digits=scientific[2]+(scientific[3]||''),point=scientific[2].length+exponent;text=scientific[1]+(point<=0?'0.'+'0'.repeat(-point)+digits:point>=digits.length?digits+'0'.repeat(point-digits.length):digits.slice(0,point)+'.'+digits.slice(point));}
  if(!(/^[+-]?\d+(?:\.\d+)?$/).test(text))throw new Error('Invalid numeric range bound');
  const negative=text.startsWith('-'),parts=text.replace(/^[+-]/,'').split('.'),fraction=(parts[1]||'').replace(/0+$/,'');
  const whole=parts[0].replace(/^0+(?=\d)/,'');const canonical=(negative&&(whole!=='0'||fraction)?'-':'')+whole+(fraction?'.'+fraction:'');
  return {canonical,units:BigInt((negative?'-':'')+whole+fraction),scale:fraction.length};
 }
 function compare(a,b){const x=decimal(a),y=decimal(b),scale=Math.max(x.scale,y.scale),left=x.units*10n**BigInt(scale-x.scale),right=y.units*10n**BigInt(scale-y.scale);return left<right?-1:left>right?1:0;}
 function normalize(range){if(!range||range.minimum==null&&range.maximum==null)return null;return {minimum:range.minimum==null?null:decimal(range.minimum).canonical,maximum:range.maximum==null?null:decimal(range.maximum).canonical,minimumInclusive:range.minimum==null?true:range.minimumInclusive!==false,maximumInclusive:range.maximum==null?true:range.maximumInclusive!==false};}
 function parse(type,minimum,maximum,minimumInclusive=true,maximumInclusive=true){
  if(!['INTEGER','LONG','DECIMAL'].includes(type))return null;
  const min=minimum.trim()||null,max=maximum.trim()||null;
  for(const value of [min,max])if(value!==null){if(value.length>100||!(/^[+-]?\d+(?:\.\d+)?$/).test(value))throw new Error('Invalid numeric range bound');decimal(value);if(type!=='DECIMAL'){
   if(value.includes('.'))throw new Error('Integer range bounds must be integers');
   const lower=type==='INTEGER'?'-2147483648':'-9223372036854775808',upper=type==='INTEGER'?'2147483647':'9223372036854775807';
   if(compare(value,lower)<0||compare(value,upper)>0)throw new Error('Numeric range bound exceeds type limits');
  }}
  if(min!==null&&max!==null&&(compare(min,max)>0||compare(min,max)===0&&(!minimumInclusive||!maximumInclusive)))throw new Error('Numeric range is empty or reversed');
  if(type!=='DECIMAL'){
   const low=min===null?(type==='INTEGER'?-2147483648n:-9223372036854775808n):BigInt(min)+(minimumInclusive?0n:1n),high=max===null?(type==='INTEGER'?2147483647n:9223372036854775807n):BigInt(max)-(maximumInclusive?0n:1n);
   if(low>high)throw new Error('Numeric range contains no integer values');
  }
  return normalize({minimum:min,maximum:max,minimumInclusive,maximumInclusive});
 }
 function validate(value,range){const r=normalize(range);if(!r)return true;return (r.minimum===null||(r.minimumInclusive?compare(value,r.minimum)>=0:compare(value,r.minimum)>0))&&(r.maximum===null||(r.maximumInclusive?compare(value,r.maximum)<=0:compare(value,r.maximum)<0));}
 function summary(range){const r=normalize(range);if(!r)return '';if(r.minimum!==null&&r.maximum!==null)return `${r.minimumInclusive?'[':'('}${r.minimum}, ${r.maximum}${r.maximumInclusive?']':')'}`;return r.minimum!==null?`${r.minimumInclusive?'≥':'>'}${r.minimum}`:`${r.maximumInclusive?'≤':'<'}${r.maximum}`;}
 const api={parse,normalize,compare,validate,summary};if(typeof module!=='undefined')module.exports=api;else root.NumericConstraints=api;
})(typeof window==='undefined'?globalThis:window);
