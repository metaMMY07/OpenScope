const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const root = path.resolve(__dirname, '..');
const assetPath = path.join(root, 'app', 'src', 'main', 'assets', 'browser', 'xhs-note-detail.js');
const asset = fs.readFileSync(assetPath, 'utf8');
const id = '64a1b2c3d4e5f67890123456';
let passed = 0;

function runPage({
  host = 'www.xiaohongshu.com',
  route = 'explore',
  routedId = id,
  note = {},
  body = '',
  loginInputVisible = false,
} = {}) {
  const state = {
    note: {
      value: {
        currentNoteId: { value: { value: routedId } },
        noteDetailMap: {
          value: {
            [id]: {
              value: {
                note: {
                  value: { noteId: id, ...note },
                },
              },
            },
          },
        },
      },
    },
  };
  const visibleInput = {
    getBoundingClientRect: () => ({ width: 160, height: 36 }),
  };
  const document = {
    body: { innerText: body },
    querySelector: () => null,
    querySelectorAll: selector =>
      loginInputVisible && selector.startsWith('input[') ? [visibleInput] : [],
  };
  const context = {
    window: { __INITIAL_STATE__: state },
    location: {
      hostname: host,
      pathname: `/${route}/${id}`,
      href: `https://${host}/${route}/${id}`,
    },
    URL,
    document,
    getComputedStyle: () => ({ visibility: 'visible', display: 'block' }),
  };
  return JSON.parse(vm.runInNewContext(asset, context, { filename: assetPath }));
}

function check(name, fn) {
  fn();
  passed += 1;
  process.stdout.write(`ok ${passed} - ${name}\n`);
}

check('official root host and search_result route match current note', () => {
  const page = runPage({ host: 'xiaohongshu.com', route: 'search_result', note: { title: '标题', desc: '正文' } });
  assert.equal(page.id, id);
  assert.equal(page.complete, true);
  assert.equal(page.title, '标题');
  assert.equal(runPage({ host: 'xiaohongshu.com.attacker.test', note: { title: '标题', desc: '正文' } }).complete, false);
});

check('nested Vue values are unwrapped and another current note is rejected', () => {
  const page = runPage({ note: { title: '嵌套笔记', desc: '实际正文' } });
  assert.equal(page.complete, true);
  assert.equal(page.description, '实际正文');
  const stale = runPage({ routedId: '64a1b2c3d4e5f67890123457', note: { title: '别的笔记', desc: '旧正文' } });
  assert.equal(stale.complete, false);
  assert.equal(stale.title, '');
});

check('image order is retained and WB_DFT is preferred over WB_PRV', () => {
  const page = runPage({ note: {
    title: '图集',
    imageList: [
      { infoList: [
        { imageScene: 'WB_PRV', url: 'https://sns-img-qc.xhscdn.com/first-preview' },
        { imageScene: 'WB_DFT', url: 'https://sns-img-qc.xhscdn.com/first-full' },
      ] },
      { infoList: [{ imageScene: 'WB_DFT', url: 'https://sns-img-qc.xhscdn.com/second-full' }] },
    ],
  } });
  assert.deepEqual(page.images.map(image => image.url), [
    'https://sns-img-qc.xhscdn.com/first-full',
    'https://sns-img-qc.xhscdn.com/second-full',
  ]);
  assert.equal(page.complete, true);
});

check('non-CDN and lookalike image hosts are rejected', () => {
  const page = runPage({ note: {
    title: '图集',
    imageList: [
      { infoList: [{ imageScene: 'WB_DFT', url: 'https://images.example.test/photo' }] },
      { infoList: [{ imageScene: 'WB_DFT', url: 'https://sns-img-qc.xhscdn.com.attacker.test/photo' }] },
    ],
  } });
  assert.deepEqual(page.images, []);
  assert.equal(page.complete, false);
});

check('missing engagement counts stay absent while displayed counts and milliseconds parse', () => {
  const page = runPage({ note: {
    title: '笔记',
    desc: '正文',
    time: 1730000000000,
    interactInfo: { likedCount: '1.2万', collectedCount: '', commentCount: null },
  } });
  assert.deepEqual(page.stats, { likes: 12000 });
  assert.equal(page.publishedAt, 1730000000);
  assert.equal(Object.hasOwn(page.stats, 'favorites'), false);
  assert.equal(Object.hasOwn(page.stats, 'comments'), false);
});

check('video playback and signed addresses are not returned', () => {
  const page = runPage({ note: {
    title: '视频笔记',
    type: 'video',
    video: { url: 'https://sns-video-qc.xhscdn.com/private-signature' },
  } });
  assert.equal(page.kind, 'video');
  assert.equal(page.complete, true);
  assert.match(page.notice, /官方页面观看/);
  assert.equal(JSON.stringify(page).includes('private-signature'), false);
});

check('login form and challenge text remain observable', () => {
  const login = runPage({ loginInputVisible: true });
  assert.equal(login.loginVisible, true);
  assert.equal(login.complete, false);
  const challenge = runPage({ body: '请完成安全验证' });
  assert.equal(challenge.challenge, true);
  assert.equal(challenge.complete, false);
});

process.stdout.write(`1..${passed}\n${passed} fixture groups passed\n`);
