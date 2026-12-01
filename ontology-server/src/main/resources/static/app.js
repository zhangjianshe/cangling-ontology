const objects = {
  hazard: { name: 'Hazard site', api: 'hazard_site', icon: '◇', color: 'blue', description: 'A place that needs attention. Bring its risk, location, and context together.', properties: [['Name', 'STRING'], ['Risk level', 'STRING'], ['Latitude', 'DECIMAL']] },
  sensor: { name: 'Sensor', api: 'sensor', icon: '◉', color: 'mint', description: 'A view from the field. Define the equipment that monitors changes at a hazard site.', properties: [['Device ID', 'STRING'], ['Installed on', 'DATE'], ['Active', 'BOOLEAN']] },
  team: { name: 'Response team', api: 'response_team', icon: '♧', color: 'violet', description: 'The people behind the response. Give teams a consistent place in your business model.', properties: [['Team name', 'STRING'], ['Region', 'STRING'], ['Capacity', 'INTEGER']] },
  survey: { name: 'Survey task', api: 'survey_task', icon: '▤', color: 'amber', description: 'Work with a purpose. Describe field investigations and the information they collect.', properties: [['Title', 'STRING'], ['Due date', 'DATE'], ['Completed', 'BOOLEAN']] }
};
let selected = 'hazard';
const list = document.querySelector('#object-list');
for (const [id, object] of Object.entries(objects)) {
  const button = document.createElement('button');
  button.className = 'object-item'; button.dataset.object = id;
  button.innerHTML = `<span class="object-glyph ${object.color}">${object.icon}</span><span data-i18n="${object.name}">${I18n.t(object.name)}</span>`;
  list.append(button);
}
function selectObject(id) {
  selected = id; const object = objects[id];
  document.querySelectorAll('[data-object]').forEach(button => {
    const active = button.dataset.object === id;
    button.classList.toggle('selected', active); button.setAttribute('aria-pressed', String(active));
  });
  I18n.setText(document.querySelector('#detail-name'),object.name);
  document.querySelector('#detail-api').textContent = object.api;
  I18n.setText(document.querySelector('#detail-description'),object.description);
  const icon = document.querySelector('#detail-icon'); icon.textContent = object.icon; icon.className = `node-icon ${object.color}`;
  document.querySelector('#property-count').textContent = object.properties.length;
  const properties = document.querySelector('#property-list'); properties.replaceChildren();
  for (const [name, type] of object.properties) {
    const row = document.createElement('div'); row.className = 'property-row';
    const label = document.createElement('span'); I18n.setText(label,name);
    const value = document.createElement('code'); value.textContent = type;
    row.append(label, value); properties.append(row);
  }
}
document.querySelectorAll('[data-object]').forEach(button => button.addEventListener('click', () => selectObject(button.dataset.object)));
selectObject(selected);
function filterObjects() {
  const term = document.querySelector('#object-search').value.trim().toLowerCase(); let count = 0;
  list.querySelectorAll('button').forEach(button => {
    const object = objects[button.dataset.object];
    button.hidden = !`${object.name} ${I18n.t(object.name)} ${object.api}`.toLowerCase().includes(term); if (!button.hidden) count++;
  });
  document.querySelector('#search-empty').hidden = count > 0;
}
document.querySelector('#object-search').addEventListener('input',filterObjects);
window.addEventListener('languagechange',()=>{selectObject(selected);filterObjects();});
const tabs = [...document.querySelectorAll('[role="tab"]')];
function activateTab(tab) {
  for (const button of tabs) { const active = button === tab; button.setAttribute('aria-selected', String(active)); button.tabIndex = active ? 0 : -1; document.getElementById(button.getAttribute('aria-controls')).hidden = !active; }
}
tabs.forEach((tab, index) => {
  tab.addEventListener('click', () => activateTab(tab));
  tab.addEventListener('keydown', event => {
    let next;
    if (event.key === 'ArrowRight') next = (index + 1) % tabs.length;
    if (event.key === 'ArrowLeft') next = (index + tabs.length - 1) % tabs.length;
    if (event.key === 'Home') next = 0;
    if (event.key === 'End') next = tabs.length - 1;
    if (next !== undefined) { event.preventDefault(); activateTab(tabs[next]); tabs[next].focus(); }
  });
});
document.querySelector('#demo-publish').addEventListener('click', event => {
  const status = document.querySelector('#demo-version-status'); I18n.setText(status,'Published'); status.classList.add('published-pill');
  event.target.disabled = true; I18n.setText(event.target,'Published');
  I18n.setText(document.querySelector('#version-feedback'),'Example published. Version 1 stays unchanged. No server data was modified.');
});
const quickstart = document.querySelector('#quickstart');
document.querySelectorAll('[data-start]').forEach(button => button.addEventListener('click', () => quickstart.showModal()));
document.querySelector('.dialog-close').addEventListener('click', () => quickstart.close());
quickstart.addEventListener('click', event => { if (event.target === quickstart) { const rect = quickstart.getBoundingClientRect(); if (event.clientX < rect.left || event.clientX > rect.right || event.clientY < rect.top || event.clientY > rect.bottom) quickstart.close(); } });
async function copy(text, feedback) {
  try { await navigator.clipboard.writeText(text); I18n.setText(feedback,'Copied to clipboard.'); }
  catch { I18n.setText(feedback,'Select the commands above to copy them manually.'); }
}
document.querySelector('#copy-quickstart').addEventListener('click', () => copy(document.querySelector('#quickstart-code').textContent, document.querySelector('#quickstart-feedback')));
document.querySelector('#copy-schema').addEventListener('click', () => copy(document.querySelector('#panel-api code').textContent, document.querySelector('#copy-feedback')));
const menu = document.querySelector('.menu-toggle'); const nav = document.querySelector('#main-nav');
menu.addEventListener('click', () => { const open = menu.getAttribute('aria-expanded') !== 'true'; menu.setAttribute('aria-expanded', String(open)); menu.setAttribute('data-i18n-aria-label',open ? 'Close navigation' : 'Open navigation'); I18n.apply(menu); nav.classList.toggle('is-open', open); });
nav.querySelectorAll('a').forEach(link => link.addEventListener('click', () => { menu.setAttribute('aria-expanded', 'false'); menu.setAttribute('data-i18n-aria-label','Open navigation'); I18n.apply(menu); nav.classList.remove('is-open'); }));
nav.addEventListener('keydown', event => { if (event.key === 'Escape') { menu.setAttribute('aria-expanded', 'false'); menu.setAttribute('data-i18n-aria-label','Open navigation'); I18n.apply(menu); nav.classList.remove('is-open'); menu.focus(); } });
