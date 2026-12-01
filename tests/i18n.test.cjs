const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const {translate,normalizeLanguage} = require('../ontology-server/src/main/resources/static/i18n.js');
test('supports exactly Chinese and English, defaulting invalid preferences to Chinese',()=>{
  assert.equal(normalizeLanguage(null),'zh-CN'); assert.equal(normalizeLanguage('fr'),'zh-CN');
  assert.equal(normalizeLanguage('en'),'en'); assert.equal(normalizeLanguage('zh-CN'),'zh-CN');
});
test('translates interface labels and preserves canonical API values and user content',()=>{
  assert.equal(translate('Invalid email or password'),'邮箱或密码错误');
  assert.equal(translate('Sign in'),'登录'); assert.equal(translate('Sign in','en'),'Sign in');
  assert.equal(translate('登录','en'),'Sign in');
  for(const content of ['risk_level','MANY_TO_ONE','STRING','我的地灾项目']) assert.equal(translate(content),content);
});
test('formats live counts and translates errors without losing property identities',()=>{
  assert.equal(translate('{count} object types · {links} relationships. Changes are saved to PostgreSQL.','zh-CN',{count:2,links:1}), '2 个对象类型 · 1 个关系。变更已保存到 PostgreSQL。');
  assert.equal(translate('Cannot remove property: risk_level'),'不能删除属性：risk_level');
  assert.equal(translate('Cannot remove property: risk_level','en'),'Cannot remove property: risk_level');
  assert.equal(translate('Request failed (500).'),'请求失败（500），请稍后重试。');
  assert.equal(translate('Revision {revision} · {count} properties','en',{revision:2,count:1}),'Revision 2 · 1 property');
});
test('all authored HTML translation keys have Chinese translations and scripts load first',()=>{
  const base='ontology-server/src/main/resources/static/';
  for(const page of ['index.html','account.html','workspace.html']) {
    const html=fs.readFileSync(base+page,'utf8'); assert.ok(html.includes('lang="zh-CN"'));
    assert.ok(html.includes('data-language-switch'));
    assert.equal((html.match(/<script src="([^"]+)"/)||[])[1],'/i18n.js');
    for(const match of html.matchAll(/data-i18n(?:-placeholder|-aria-label|-title)?="([^"]+)"/g)) {
      const key=match[1].replaceAll('&amp;','&').replaceAll('&#x27;',"'").replaceAll('&quot;','"');
      assert.notEqual(translate(key),key,`${page}: missing translation for ${key}`);
    }
  }
});
