const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const { TextDecoder, TextEncoder } = require('node:util');

const root = path.resolve(__dirname, '..');
const assetPath = path.join(root, 'app', 'src', 'main', 'assets', 'browser', 'douyin-detail-response.js');
const asset = fs.readFileSync(assetPath, 'utf8');
const id = '7692362378063272891';
const endpoint = 'https://www.douyin.com/aweme/v1/web/aweme/detail/?aweme_id=fixture';
const observedAlternateEndpoint = 'https://www-hj.douyin.com/aweme/v1/web/aweme/detail/?aweme_id=fixture';
const mediaUrl = 'https://v11-weba.douyinvod.com/video/current.mp4?sign=fixture';
let passed = 0;

function payload(awemeId = id) {
  return {
    status_code: 0,
    aweme_detail: {
      aweme_id: awemeId,
      desc: '当前视频介绍',
      create_time: 1730000000,
      aweme_type: 0,
      author: {
        nickname: '小林打包日记',
        signature: '作者简介',
        avatar_thumb: { url_list: ['https://p3.douyinpic.com/avatar.webp'] },
        follower_count: 999999,
        token: 'author-secret',
      },
      statistics: {
        digg_count: 123,
        comment_count: 45,
        collect_count: 6,
        share_count: 7,
        play_count: 890,
        author_total_favorited: 123456,
        token: 'stats-secret',
      },
      video: {
        duration: 71401,
        width: 1080,
        height: 1920,
        cover: { url_list: ['https://p3.douyinpic.com/cover.webp'] },
        origin_cover: { url_list: ['https://p3.douyinpic.com/origin.webp'] },
        play_addr_h264: { url_list: [mediaUrl], url_key: 'secret-key' },
        play_addr: { url_list: [mediaUrl] },
        bit_rate: [
          { codec_type: 'h264', is_h265: false, play_addr: { url_list: [mediaUrl], token: 'rate-secret' }, token: 'bitrate-secret' },
          { codec_type: 'bytevc1', is_bytevc1: true, play_addr: { url_list: ['https://v11-weba.douyinvod.com/video/alt.mp4'] } },
        ],
        url_key: 'video-secret',
        token: 'video-token',
      },
      web_rid: 'response-secret',
      token: 'top-secret',
    },
    extra: 'never-copy-this',
  };
}

function makeResponse({
  body = JSON.stringify(payload()),
  url = endpoint,
  status = 200,
  contentLength = null,
  chunkSize = 17000,
  onRead = null,
} = {}) {
  const bytes = new TextEncoder().encode(body);
  const chunks = [];
  for (let offset = 0; offset < bytes.byteLength; offset += chunkSize) chunks.push(bytes.slice(offset, offset + chunkSize));
  let cloneCalls = 0;
  let canceled = false;
  const response = {
    url,
    status,
    ok: status >= 200 && status < 300,
    headers: { get: name => name.toLowerCase() === 'content-length' ? contentLength : null },
    clone() {
      cloneCalls++;
      return {
        body: {
          getReader: () => {
            let index = 0;
            return {
              read: () => {
                onRead?.();
                return Promise.resolve(index < chunks.length ? { done: false, value: chunks[index++] } : { done: true });
              },
              cancel: () => { canceled = true; return Promise.resolve(); },
            };
          },
        },
      };
    },
  };
  return { response, get cloneCalls() { return cloneCalls; }, get canceled() { return canceled; } };
}

function createEnvironment({ routeId = id } = {}) {
  const location = {
    protocol: 'https:',
    hostname: 'www.douyin.com',
    pathname: `/video/${routeId}`,
    href: `https://www.douyin.com/video/${routeId}`,
  };
  let fetchHandler = () => Promise.resolve(makeResponse().response);
  let fetchCalls = 0;
  class MockXHR {
    constructor() {
      this.listeners = {};
      this.status = 200;
      this.responseType = '';
      this.responseText = '';
      this.response = null;
      this.responseURL = '';
      this.contentLength = null;
      this.openReturn = 'opened';
      this.sendReturn = 'sent';
    }
    open(method, url) {
      this.method = method;
      this.url = new URL(url, location.href).href;
      return this.openReturn;
    }
    addEventListener(type, listener, options) {
      this.listeners[type] = this.listeners[type] || [];
      this.listeners[type].push({ listener, options });
    }
    removeEventListener(type, listener) {
      this.listeners[type] = (this.listeners[type] || []).filter(item => item.listener !== listener);
    }
    getResponseHeader(name) {
      return name.toLowerCase() === 'content-length' ? this.contentLength : null;
    }
    send() {
      if (!this.abortOnSend) {
        queueMicrotask(() => {
          for (const item of this.listeners.load || []) item.listener.call(this, { type: 'load' });
        });
      }
      return this.sendReturn;
    }
  }
  const window = {
    fetch(...args) { fetchCalls++; return fetchHandler(...args); },
    XMLHttpRequest: MockXHR,
  };
  Object.defineProperties(window, {
    document: { get() { throw new Error('document must not be read'); } },
    localStorage: { get() { throw new Error('storage must not be read'); } },
    Android: { get() { throw new Error('native bridge must not be read'); } },
  });
  const context = { window, location, URL, TextDecoder, TextEncoder, Uint8Array };
  vm.runInNewContext(asset, context, { filename: assetPath });
  return {
    window,
    location,
    setFetchHandler(handler) { fetchHandler = handler; },
    get fetchCalls() { return fetchCalls; },
    context,
    installAgain() { vm.runInNewContext(asset, context, { filename: assetPath }); },
  };
}

function assertProjected(slot) {
  assert.ok(slot);
  const frozenSlot = slot;
  const plainSlot = JSON.parse(JSON.stringify(slot));
  assert.deepEqual(Object.keys(plainSlot), ['aweme_detail']);
  const detail = plainSlot.aweme_detail;
  assert.equal(detail.aweme_id, id);
  assert.equal(detail.desc, '当前视频介绍');
  assert.equal(detail.create_time, 1730000000);
  assert.equal(detail.aweme_type, 0);
  assert.deepEqual(detail.statistics, { digg_count: 123, comment_count: 45, collect_count: 6, share_count: 7, play_count: 890 });
  assert.deepEqual(detail.author, {
    nickname: '小林打包日记',
    signature: '作者简介',
    avatar_thumb: { url_list: ['https://p3.douyinpic.com/avatar.webp'] },
  });
  assert.equal(detail.video.duration, 71401);
  assert.equal(detail.video.width, 1080);
  assert.equal(detail.video.height, 1920);
  assert.deepEqual(detail.video.play_addr_h264, { url_list: [mediaUrl] });
  const serialized = JSON.stringify(plainSlot);
  for (const secret of ['token', 'response-secret', 'follower_count', 'author_total_favorited', 'url_key', 'never-copy-this']) {
    assert.equal(serialized.includes(secret), false, `unexpected copied field: ${secret}`);
  }
  assert.equal(Object.isFrozen(frozenSlot), true);
  assert.equal(Object.isFrozen(frozenSlot.aweme_detail), true);
}

async function flush() {
  await new Promise(resolve => setImmediate(resolve));
  await new Promise(resolve => setImmediate(resolve));
}

async function check(name, fn) {
  await fn();
  passed++;
  process.stdout.write(`ok ${passed} - ${name}\n`);
}

(async () => {
  await check('fetch observes a cloned exact success while preserving native promise and response', async () => {
    const env = createEnvironment();
    let resolveFetch;
    const nativePromise = new Promise(resolve => { resolveFetch = resolve; });
    env.setFetchHandler((...args) => {
      assert.equal(args[0], endpoint);
      return nativePromise;
    });
    const returned = env.window.fetch(endpoint);
    assert.strictEqual(returned, nativePromise);
    const fake = makeResponse();
    resolveFetch(fake.response);
    const resolved = await returned;
    await flush();
    assert.strictEqual(resolved, fake.response);
    assert.equal(fake.cloneCalls, 1);
    assert.equal(env.fetchCalls, 1);
    assertProjected(env.window.__OpenScopeDouyinResponse);
    const descriptor = Object.getOwnPropertyDescriptor(env.window, '__OpenScopeDouyinResponse');
    assert.equal(typeof descriptor.get, 'function');
    assert.equal(descriptor.set, undefined);
    assert.equal(descriptor.configurable, false);
  });

  await check('XHR observes only load and preserves open/send results', async () => {
    const env = createEnvironment();
    const xhr = new env.window.XMLHttpRequest();
    assert.equal(xhr.open('GET', endpoint), 'opened');
    xhr.responseURL = endpoint;
    xhr.responseText = JSON.stringify(payload());
    assert.equal(xhr.send(), 'sent');
    await flush();
    assert.deepEqual(Object.keys(xhr.listeners), ['load']);
    assert.equal(xhr.listeners.load.length, 1);
    assertProjected(env.window.__OpenScopeDouyinResponse);
  });

  await check('wrong ID, non-GET, cross-origin, redirected, and malformed JSON responses are ignored', async () => {
    for (const scenario of [
      { request: endpoint, body: JSON.stringify(payload('7692362378063272892')) },
      { request: 'https://evil.test/aweme/v1/web/aweme/detail/' },
      { request: endpoint, method: 'POST' },
      { request: endpoint, responseUrl: 'https://evil.test/aweme/v1/web/aweme/detail/' },
      { request: endpoint, body: '{bad json' },
    ]) {
      const env = createEnvironment();
      let resolveFetch;
      const promise = new Promise(resolve => { resolveFetch = resolve; });
      env.setFetchHandler(() => promise);
      const returned = env.window.fetch(scenario.request, scenario.method ? { method: scenario.method } : undefined);
      resolveFetch(makeResponse({ body: scenario.body || JSON.stringify(payload()), url: scenario.responseUrl || endpoint }).response);
      await returned;
      await flush();
      assert.equal(env.window.__OpenScopeDouyinResponse, null);
    }
  });

  await check('SPA route changes discard in-flight details and hide a captured other-route value', async () => {
    const env = createEnvironment();
    let resolveFetch;
    const promise = new Promise(resolve => { resolveFetch = resolve; });
    env.setFetchHandler(() => promise);
    const returned = env.window.fetch(endpoint);
    env.location.pathname = '/video/7680556202438282546';
    resolveFetch(makeResponse().response);
    await returned;
    await flush();
    assert.equal(env.window.__OpenScopeDouyinResponse, null);
    env.location.pathname = `/video/${id}`;
    assert.equal(env.window.__OpenScopeDouyinResponse, null);
  });

  await check('oversized declared and streamed fetch bodies are bounded', async () => {
    const tooLarge = 1024 * 1024 + 1;
    const declaredEnv = createEnvironment();
    const declared = makeResponse({ contentLength: String(tooLarge) });
    declaredEnv.setFetchHandler(() => Promise.resolve(declared.response));
    await declaredEnv.window.fetch(endpoint);
    await flush();
    assert.equal(declared.cloneCalls, 0);
    assert.equal(declaredEnv.window.__OpenScopeDouyinResponse, null);

    const streamedEnv = createEnvironment();
    const oversizedText = JSON.stringify(payload()).padEnd(tooLarge, ' ');
    const streamed = makeResponse({ body: oversizedText, chunkSize: tooLarge, onRead: null });
    streamedEnv.setFetchHandler(() => Promise.resolve(streamed.response));
    await streamedEnv.window.fetch(endpoint);
    await flush();
    assert.equal(streamed.canceled, true);
    assert.equal(streamedEnv.window.__OpenScopeDouyinResponse, null);
  });

  await check('XHR failure, abort, and oversize responses never publish a slot', async () => {
    const failed = createEnvironment();
    const failedXhr = new failed.window.XMLHttpRequest();
    failedXhr.open('GET', endpoint);
    failedXhr.status = 503;
    failedXhr.responseURL = endpoint;
    failedXhr.responseText = JSON.stringify(payload());
    failedXhr.send();
    await flush();
    assert.equal(failed.window.__OpenScopeDouyinResponse, null);

    const aborted = createEnvironment();
    const abortedXhr = new aborted.window.XMLHttpRequest();
    abortedXhr.open('GET', endpoint);
    abortedXhr.abortOnSend = true;
    abortedXhr.send();
    await flush();
    assert.equal(aborted.window.__OpenScopeDouyinResponse, null);

    const large = createEnvironment();
    const largeXhr = new large.window.XMLHttpRequest();
    largeXhr.open('GET', endpoint);
    largeXhr.responseURL = endpoint;
    largeXhr.responseText = JSON.stringify(payload()).padEnd(1024 * 1024 + 1, ' ');
    largeXhr.send();
    await flush();
    assert.equal(large.window.__OpenScopeDouyinResponse, null);
  });

  await check('XHR JSON response type and exact endpoint capture work', async () => {
    const env = createEnvironment();
    const xhr = new env.window.XMLHttpRequest();
    xhr.open('GET', '/aweme/v1/web/aweme/detail/?aweme_id=fixture');
    xhr.responseType = 'json';
    xhr.response = payload();
    xhr.responseURL = endpoint;
    xhr.send();
    await flush();
    assertProjected(env.window.__OpenScopeDouyinResponse);
  });

  await check('observed www-hj detail origin is accepted for fetch and XHR', async () => {
    const fetchEnv = createEnvironment();
    let resolveFetch;
    const fetchPromise = new Promise(resolve => { resolveFetch = resolve; });
    fetchEnv.setFetchHandler(() => fetchPromise);
    const fetchResult = fetchEnv.window.fetch(observedAlternateEndpoint);
    resolveFetch(makeResponse({ url: observedAlternateEndpoint }).response);
    await fetchResult;
    await flush();
    assertProjected(fetchEnv.window.__OpenScopeDouyinResponse);

    const xhrEnv = createEnvironment();
    const xhr = new xhrEnv.window.XMLHttpRequest();
    xhr.open('GET', observedAlternateEndpoint);
    xhr.responseURL = observedAlternateEndpoint;
    xhr.responseText = JSON.stringify(payload());
    xhr.send();
    await flush();
    assertProjected(xhrEnv.window.__OpenScopeDouyinResponse);
  });

  await check('unobserved Douyin subdomains and lookalike origins are rejected', async () => {
    const rejectedEndpoints = [
      'https://m.douyin.com/aweme/v1/web/aweme/detail/',
      'https://other.douyin.com/aweme/v1/web/aweme/detail/',
      'https://www-hj.douyin.com.evil.test/aweme/v1/web/aweme/detail/',
      'https://evilwww-hj.douyin.com/aweme/v1/web/aweme/detail/',
    ];
    for (const rejectedEndpoint of rejectedEndpoints) {
      const fetchEnv = createEnvironment();
      let resolveFetch;
      const fetchPromise = new Promise(resolve => { resolveFetch = resolve; });
      fetchEnv.setFetchHandler(() => fetchPromise);
      const fetchResult = fetchEnv.window.fetch(rejectedEndpoint);
      resolveFetch(makeResponse({ url: rejectedEndpoint }).response);
      await fetchResult;
      await flush();
      assert.equal(fetchEnv.window.__OpenScopeDouyinResponse, null, `fetch accepted ${rejectedEndpoint}`);

      const xhrEnv = createEnvironment();
      const xhr = new xhrEnv.window.XMLHttpRequest();
      xhr.open('GET', rejectedEndpoint);
      xhr.responseURL = rejectedEndpoint;
      xhr.responseText = JSON.stringify(payload());
      xhr.send();
      await flush();
      assert.equal(xhrEnv.window.__OpenScopeDouyinResponse, null, `XHR accepted ${rejectedEndpoint}`);
    }
  });

  await check('repeated document-start installation leaves one wrapper and one capture', async () => {
    const env = createEnvironment();
    const wrappedFetch = env.window.fetch;
    const wrappedOpen = env.window.XMLHttpRequest.prototype.open;
    const wrappedSend = env.window.XMLHttpRequest.prototype.send;
    env.installAgain();
    assert.strictEqual(env.window.fetch, wrappedFetch);
    assert.strictEqual(env.window.XMLHttpRequest.prototype.open, wrappedOpen);
    assert.strictEqual(env.window.XMLHttpRequest.prototype.send, wrappedSend);
    const fake = makeResponse();
    env.setFetchHandler(() => Promise.resolve(fake.response));
    const returned = env.window.fetch(endpoint);
    await returned;
    await flush();
    assert.equal(fake.cloneCalls, 1);
    assert.equal(env.fetchCalls, 1);
    assertProjected(env.window.__OpenScopeDouyinResponse);
  });

  process.stdout.write(`1..${passed}\n${passed} response-capture fixture groups passed\n`);
})().catch(error => {
  process.stderr.write(`${error.stack || error}\n`);
  process.exitCode = 1;
});
