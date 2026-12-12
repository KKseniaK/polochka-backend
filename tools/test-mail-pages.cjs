// Standard-library checks for the browser fallback. No network or real account is used.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const vm = require('node:vm');
const fs = require('node:fs');
const path = require('node:path');
const script = fs.readFileSync(path.join(__dirname, '../src/main/resources/mail-links/app.js'), 'utf8');
const token = 'a'.repeat(43);
function page(pathname, hash = '#token=' + token, responseStatus = 204) {
  const nodes = new Map(), requests = [], history = [];
  const node = id => {
    if (!nodes.has(id)) nodes.set(id, {hidden: ['form', 'passwords'].includes(id), disabled: false,
      textContent: '', value: '', addEventListener(name, handler) { this[name] = handler; }});
    return nodes.get(id);
  };
  vm.runInNewContext(script, {navigator: {language: 'en'}, location: {pathname, hash},
    history: {replaceState(...args) { history.push(args); }}, TextEncoder,
    document: {documentElement: {}, getElementById: node},
    fetch: async (url, options) => { requests.push({url, options}); return {status: responseStatus}; }});
  return {node, requests, history, submit: async () => node('form').submit?.({preventDefault() {}})};
}
test('opening any link only clears the fragment and never consumes it automatically', () => {
  for (const purpose of ['reset-password', 'verify-email', 'change-email']) {
    const view = page('/auth/' + purpose);
    assert.equal(view.requests.length, 0);
    assert.equal(view.history[0][2], '/auth/' + purpose);
    assert.equal(view.node('message').textContent.includes(token), false);
  }
});
test('malformed fragments do not offer confirmation', () => {
  for (const hash of ['', '#token=short', '#token=' + token + '&next=evil', '#token=%61' + token.slice(1)]) {
    const view = page('/auth/verify-email', hash);
    assert.equal(view.node('form').hidden, true);
    assert.equal(view.requests.length, 0);
  }
});
test('verification submits the token in a body once and hides the form after success', async () => {
  const view = page('/auth/verify-email');
  await view.submit(); await view.submit();
  assert.equal(view.requests.length, 1);
  assert.equal(view.requests[0].url, '/auth/email/confirm');
  assert.deepEqual(JSON.parse(view.requests[0].options.body), {token});
  assert.equal(view.requests[0].options.credentials, 'omit');
  assert.equal(view.requests[0].options.redirect, 'error');
  assert.equal(view.node('form').hidden, true);
});
test('password reset validates fields, submits once, and erases both password fields', async () => {
  const view = page('/auth/reset-password');
  view.node('password').value = 'short'; view.node('repeat').value = 'short';
  await view.submit(); assert.equal(view.requests.length, 0);
  view.node('password').value = 'a long test password'; view.node('repeat').value = 'a long test password';
  await view.submit();
  assert.equal(view.requests[0].url, '/auth/password/reset');
  assert.equal(JSON.parse(view.requests[0].options.body).password, 'a long test password');
  assert.equal(view.node('password').value, ''); assert.equal(view.node('repeat').value, '');
});
test('email change uses its own endpoint and accepts its exact success status', async () => {
  const view = page('/auth/change-email', '#token=' + token, 200);
  await view.submit();
  assert.equal(view.requests[0].url, '/auth/email/change/confirm');
  assert.equal(view.node('form').hidden, true);
});
test('expired, throttled, unavailable and ambiguous responses never claim success', async () => {
  for (const status of [400, 409, 429, 500, 503]) {
    const view = page('/auth/verify-email', '#token=' + token, status);
    await view.submit();
    assert.equal(view.node('form').hidden, false);
    assert.equal(view.node('message').textContent.includes('Email verified.'), false);
    assert.equal(view.node('submit').disabled, false);
  }
});
test('family fallback never sends the invitation without authenticated app consent', async () => {
  const view = page('/family/invite');
  await view.submit();
  assert.equal(view.node('form').hidden, true); assert.equal(view.requests.length, 0);
  assert.match(view.node('message').textContent, /phone with Polochka/);
});
