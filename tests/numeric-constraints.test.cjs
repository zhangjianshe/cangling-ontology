const {test}=require('node:test');const assert=require('node:assert/strict');const numeric=require('../ontology-server/src/main/resources/static/numeric-constraints.js');
test('range parser supports unbounded, one-sided and all boundary combinations',()=>{
 assert.equal(numeric.parse('DECIMAL','',''),null);
 for(const low of [false,true])for(const high of [false,true]){const r=numeric.parse('DECIMAL','0','100',low,high);assert.equal(numeric.validate('0',r),low);assert.equal(numeric.validate('100',r),high);assert.equal(numeric.validate('50',r),true);assert.equal(numeric.validate('-1',r),false);assert.equal(numeric.validate('101',r),false);}
 assert.equal(numeric.summary(numeric.parse('INTEGER','0','',true)), '≥0');assert.equal(numeric.summary(numeric.parse('DECIMAL','','100',true,false)), '<100');
});
test('LONG and decimal comparisons retain precision beyond JavaScript Number',()=>{
 const r=numeric.parse('LONG','9223372036854775806','9223372036854775807');assert.equal(numeric.validate('9223372036854775805',r),false);assert.equal(numeric.validate('9223372036854775807',r),true);
 assert.equal(numeric.compare('0.10000000000000000001','0.10000000000000000002'),-1);assert.equal(numeric.compare('-1.001','-1.0001'),-1);
});
test('invalid, reversed, empty and out-of-domain integer ranges are rejected',()=>{
 for(const args of [['INTEGER','1.5','2'],['LONG','0','9223372036854775808'],['INTEGER','2147483648',''],['DECIMAL','2','1'],['DECIMAL','1','1',false,true],['INTEGER','1','2',false,false],['INTEGER','','-2147483648',true,false],['DECIMAL','NaN',''],['DECIMAL','1e2','']])assert.throws(()=>numeric.parse(...args));
 assert.equal(numeric.validate('1',numeric.parse('INTEGER','1','1')),true);
});
test('range normalization ignores lexical differences and absent-side flags',()=>{
 assert.deepEqual(numeric.normalize({minimum:'+000.1000',maximum:null,maximumInclusive:false}),{minimum:'0.1',maximum:null,minimumInclusive:true,maximumInclusive:true});
});

test('instance scientific notation compares without losing precision',()=>{assert.equal(numeric.validate('1e2',numeric.parse('DECIMAL','0','100')),true);assert.equal(numeric.compare('1.00000000000000000001e-1','0.100000000000000000001'),0);});
