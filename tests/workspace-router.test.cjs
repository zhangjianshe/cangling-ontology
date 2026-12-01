const {test}=require('node:test');
const assert=require('node:assert/strict');
const {parse,href,safeNext}=require('../ontology-server/src/main/resources/static/workspace-router.js');
const id='c26b1f26-9173-4f91-a13c-18af305a335e',team='208be4fe-c26c-41d8-b7de-4ad0f1147b8b';
test('list and detail pages are distinct routes, with a legacy workspace alias',()=>{
 assert.equal(parse('/ontologies').kind,'ontology-list');assert.equal(parse('/projects/').kind,'project-list');
 assert.equal(parse(`/ontologies/${id}`).kind,'ontology');assert.equal(parse(`/projects/${id}`).kind,'project');
 assert.equal(parse('/workspace.html').kind,'ontology-list');
});
test('detail links round-trip scope, project context, object selection and view',()=>{
 const route={kind:'ontology',id,space:team,project:team,type:id,view:'relationships'};
 assert.deepEqual(parse(href(route)),route);
 assert.deepEqual(parse(href({kind:'project',id,space:'shared'})),{kind:'project',id,space:'shared',tab:'references'});
});
test('malformed resource, space, object and context IDs cannot silently open another resource',()=>{
 for(const path of ['/wrong','/ontologies/not-an-id',`/projects/${id}/extra`,`/ontologies/${id}?space=unknown`,`/ontologies/${id}?project=invalid`,`/ontologies/${id}?type=invalid`,`/ontologies/${id}?view=unknown`,'/ontologies/%E0%A4%A'])assert.equal(parse(path).kind,'not-found',path);
});
test('sign-in return URLs accept only canonical local application pages',()=>{
 const path=`/projects/${id}?space=${team}`;assert.equal(safeNext(path),path);
 for(const value of ['https://evil.test/projects','//evil.test/ontologies','/\\evil.test/ontologies','javascript:alert(1)','/api/v1/auth/logout','/account.html',null,'/ontologies/invalid'])assert.equal(safeNext(value),'/ontologies');
 assert.equal(safeNext('/workspace.html'),'/ontologies');
});
test('list URLs retain the selected owner space but discard detail-only state',()=>{
 assert.equal(href({kind:'project-list',space:team,project:id,type:id,view:'relationships'}),`/projects?space=${team}`);
 assert.equal(parse(`/ontologies/${id.toUpperCase()}`).id,id);
});

test('project tabs have stable deep links, including safe sign-in returns',()=>{
 for(const tab of ['references','data-space','members','settings']){
  const route={kind:'project',id,space:team,tab};assert.deepEqual(parse(href(route)),route);
  assert.equal(parse(safeNext(href(route))).tab,tab);
 }
 assert.equal(parse(`/projects/${id}`).tab,'references');
 assert.equal(href({kind:'project',id,tab:'references'}),`/projects/${id}`);
});
test('invalid project tabs never silently select another panel',()=>{
 for(const tab of ['billing','MEMBERS','settings/extra'])assert.equal(parse(`/projects/${id}?tab=${tab}`).kind,'not-found');
 assert.equal(safeNext(`/projects/${id}?tab=invalid`),'/ontologies');
});
test('project tab state stays out of resource lists and ontology details',()=>{
 assert.equal(href({kind:'project-list',space:'personal',tab:'members'}),'/projects?space=personal');
 assert.equal(parse(`/ontologies/${id}?tab=settings`).view,'objects');
});

test('all ontology tabs round-trip object and project context',()=>{
 for(const view of ['objects','relationships','versions','permissions']){
  const route={kind:'ontology',id,space:team,project:team,type:id,view};assert.deepEqual(parse(href(route)),route);assert.equal(parse(safeNext(href(route))).view,view);
 }
 assert.equal(parse(`/ontologies/${id}?view=relationships`).view,'relationships');
});
test('unknown ontology views cannot be used as permission or navigation shortcuts',()=>{
 for(const view of ['admin','VERSION','members','permissions/extra'])assert.equal(parse(`/ontologies/${id}?view=${view}`).kind,'not-found');
 assert.equal(safeNext(`/ontologies/${id}?view=admin`),'/ontologies');
});

test('relation selection and exact version round-trip without object selection',()=>{
 const route={kind:'ontology',id,space:'personal',project:null,type:null,view:'objects',link:team,linkVersion:2};
 assert.deepEqual(parse(href(route)),route);assert.equal(safeNext(href(route)),href(route));
});
test('malformed, mixed or orphan relation version routes are rejected',()=>{
 for(const query of ['link=invalid',`link=${team}&type=${id}`,`link=${team}&linkVersion=0`,`link=${team}&linkVersion=-1`,`link=${team}&linkVersion=1.5`,`link=${team}&linkVersion=abc`,'linkVersion=2'])assert.equal(parse(`/ontologies/${id}?${query}`).kind,'not-found',query);
});
