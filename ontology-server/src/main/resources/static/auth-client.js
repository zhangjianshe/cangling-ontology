(() => {
  let csrf;
  async function token() {
    if (!csrf) { const response = await fetch('/api/v1/auth/csrf', {credentials:'same-origin', cache:'no-store'}); if (!response.ok) throw new Error('Cannot initialize sign-in. Please refresh.'); csrf = await response.json(); }
    return csrf;
  }
  async function request(path, options = {}) {
    const method = options.method || 'GET'; const headers = {Accept:'application/json', ...options.headers};
    if (!['GET','HEAD','OPTIONS'].includes(method)) { const value = await token(); headers[value.headerName] = value.token; }
    if (options.body && !headers['Content-Type']) headers['Content-Type'] = 'application/json';
    const response = await fetch(path, {...options, headers, credentials:'same-origin', cache:'no-store'});
    const body = await response.json().catch(() => null);
    if (!response.ok) { if (response.status === 403) csrf = undefined; const error = new Error(body?.detail || (response.status === 404 ? 'Service unavailable. Use the Java server with the postgres profile.' : `Request failed (${response.status}).`)); error.status = response.status; throw error; }
    return body;
  }
  async function login(email, password) {
    await request('/api/v1/auth/login', {method:'POST', headers:{'Content-Type':'application/x-www-form-urlencoded'}, body:new URLSearchParams({email,password}).toString()});
    csrf = undefined;
  }
  async function logout() { await request('/api/v1/auth/logout', {method:'POST'}); csrf = undefined; location.assign('/account.html'); }
  window.ontologyAuth = {request, login, logout};
})();
