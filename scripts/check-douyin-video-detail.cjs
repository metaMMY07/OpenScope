const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const root = path.resolve(__dirname, '..');
const assetPath = path.join(root, 'app', 'src', 'main', 'assets', 'browser', 'douyin-video-detail.js');
const asset = fs.readFileSync(assetPath, 'utf8');
const id = '7692362378063272891';
const observedTitle = '慎入！光看就眼睛发酸的越南泪腺按摩+采耳 #asmr #助眠 #解压 #采耳 #洗眼';
let passed = 0;

function element({ text = '', selectors = {}, href = '', src = '', currentSrc = '', poster = '', duration = NaN,
  width = 0, height = 0, readyState = 0, rect = null, visible = true, displayContents = false, descendants = [], inFeed = false, attributes = {} } = {}) {
  return {
    innerText: text,
    textContent: text,
    href,
    src,
    currentSrc,
    poster,
    duration,
    readyState,
    videoWidth: width,
    videoHeight: height,
    getBoundingClientRect: () => rect || (visible && !displayContents ? ({ width: 400, height: 220 }) : ({ width: 0, height: 0 })),
    getAttribute: name => Object.hasOwn(attributes, name) ? attributes[name] : (name === 'href' ? href : null),
    querySelectorAll: selector => selector === '*' ? descendants : (selectors[selector] || []),
    closest: selector => inFeed && selector.includes('feed') ? ({}) : null,
  };
}

function domFixture({
  canonicalId = id,
  canonicalHost = 'www.douyin.com',
  documentTitle = `${observedTitle} - 抖音`,
  detailTitle = observedTitle,
  videoCount = 1,
  extraVideo = null,
  currentSrc = 'https://v11-weba.douyinvod.com/video/current.mp4?sign=fixture',
  src = 'https://v11-weba.douyinvod.com/video/current.mp4?sign=fixture',
  poster = 'https://p3.douyinpic.com/cover/current.webp',
  duration = 71.400998,
  width = 1080,
  height = 1920,
  stats = { likes: '6.3万', comments: '6.1万', favorites: '2900', shares: '4618' },
  authorName = '小林打包日记',
  authorAvatar = 'https://p3.douyinpic.com/avatar/current.webp',
  authorCopies = null,
  displayContentsStats = false,
  hiddenStats = false,
  duplicateStats = [],
  publishText = '发布时间：2026-10-04 13:12',
} = {}) {
  const canonicalHref = `https://${canonicalHost}/video/${canonicalId}`;
  const canonical = element({ href: canonicalHref, attributes: { href: canonicalHref } });
  const info = element({ text: detailTitle });
  const videos = Array.from({ length: videoCount }, (_, index) => element(index === 0 ? {
    currentSrc, src, poster, duration, width, height,
  } : (extraVideo || {
    currentSrc: `https://v11-weba.douyinvod.com/video/extra-${index}.mp4`,
    src: `https://v11-weba.douyinvod.com/video/extra-${index}.mp4`,
    poster,
    duration,
    width,
    height,
  })));
  const authorSpecs = authorCopies || [{ name: authorName, avatar: authorAvatar, path: 'MS4wLjABAAA-fixture', visible: true }];
  const userCards = authorSpecs.map(spec => {
    const linkSpecs = spec.links || [{ path: spec.path || 'MS4wLjABAAA-fixture', text: spec.linkText || spec.name || authorName }];
    const userLinks = linkSpecs.map(linkSpec => {
      const userUrl = `https://www.douyin.com/user/${linkSpec.path || spec.path || 'MS4wLjABAAA-fixture'}`;
      const text = linkSpec.text || '';
      return element({ text, href: userUrl, attributes: { href: userUrl } });
    });
    const avatarUrl = spec.avatar === undefined ? authorAvatar : spec.avatar;
    const avatar = element({ src: avatarUrl, currentSrc: avatarUrl });
    const child = element({ visible: spec.childVisible === undefined ? spec.visible !== false : spec.childVisible });
    return element({
      text: `${spec.name || authorName}\n关注 100\n粉丝 200`,
      visible: spec.visible !== false,
      displayContents: !!spec.displayContents,
      descendants: [child],
      inFeed: !!spec.inFeed,
      selectors: { 'a[href*="/user/"]': userLinks, img: avatarUrl ? [avatar] : [] },
    });
  });
  const selectorByName = {
    likes: '[data-e2e="video-player-digg"]',
    comments: '[data-e2e="feed-comment-icon"]',
    favorites: '[data-e2e="video-player-collect"]',
    shares: '[data-e2e="video-player-share"]',
  };
  const detailSelectors = {
    '[data-e2e="detail-video-info"]': [info],
    video: videos,
    '[data-e2e="user-info"]': userCards,
    '[data-e2e="detail-video-publish-time"]': publishText == null ? [] : [element({ text: publishText })],
  };
  for (const [key, selector] of Object.entries(selectorByName)) {
    const labels = Object.hasOwn(stats, key) ? [element({
      text: stats[key],
      visible: !hiddenStats,
      displayContents: displayContentsStats,
      descendants: displayContentsStats ? [element({ visible: !hiddenStats })] : [],
    })] : [];
    if (Object.hasOwn(stats, key) && duplicateStats.includes(key)) labels.push(element({ text: stats[key], visible: !hiddenStats }));
    detailSelectors[selector] = labels;
  }
  const detail = element({ selectors: detailSelectors });
  return { canonical, detail, documentTitle };
}

function runPage({
  host = 'www.douyin.com',
  pathname = `/video/${id}`,
  router,
  initial,
  next,
  scripts = [],
  body = '',
  loginInputVisible = false,
  challengeVisible = false,
  capture,
  dom = null,
} = {}) {
  const input = { getBoundingClientRect: () => ({ width: 180, height: 36 }) };
  const challenge = { getBoundingClientRect: () => ({ width: 200, height: 100 }) };
  const document = {
    body: { innerText: body },
    title: dom?.documentTitle || '',
    querySelectorAll: selector => {
      if (selector.startsWith('script[')) return scripts.map(textContent => ({ textContent }));
      if (selector.startsWith('input[')) return loginInputVisible ? [input] : [];
      if (selector.startsWith('iframe[') || selector.includes('captcha') || selector.includes('verify')) return challengeVisible ? [challenge] : [];
      if (selector === 'link[rel="canonical"]') return dom ? [dom.canonical] : [];
      if (selector === '[data-e2e="video-detail"]') return dom ? [dom.detail] : [];
      return [];
    },
  };
  const window = {
    _ROUTER_DATA: router,
    __INITIAL_STATE__: initial,
    __NEXT_DATA__: next,
    __OpenScopeDouyinDetail: capture,
  };
  const context = {
    window,
    location: { hostname: host, pathname, href: `https://${host}${pathname}` },
    URL,
    document,
    decodeURIComponent,
    getComputedStyle: () => ({ visibility: 'visible', display: 'block' }),
  };
  return JSON.parse(vm.runInNewContext(asset, context, { filename: assetPath }));
}

function check(name, fn) {
  fn();
  passed += 1;
  process.stdout.write(`ok ${passed} - ${name}\n`);
}

check('snake-case aweme_detail returns only current id fields and prefers explicit H264', () => {
  const page = runPage({ router: { loaderData: { aweme_detail: {
    aweme_id: id, desc: '一段视频介绍', create_time: 1730000000,
    author: { nickname: '作者', signature: '作者简介', avatar_thumb: { url_list: ['https://p3.douyinpic.com/avatar.webp'] } },
    statistics: { digg_count: 12, comment_count: 3, collect_count: 4, share_count: 5, play_count: 99 },
    video: {
      duration: 9100, width: 1080, height: 1920,
      cover: { url_list: ['https://p3-dy.byteimg.com/cover.jpeg'] },
      play_addr: { url_list: ['https://v.douyinvod.com/generic.mp4'] },
      play_addr_h264: { url_list: ['https://v.douyinvod.com/h264.mp4'] },
    },
  } } } });
  assert.equal(page.id, id);
  assert.equal(page.complete, true);
  assert.equal(page.description, '一段视频介绍');
  assert.equal(page.title, '一段视频介绍');
  assert.deepEqual(page.author, { name: '作者', avatar: 'https://p3.douyinpic.com/avatar.webp', description: '作者简介' });
  assert.deepEqual(page.stats, { likes: 12, comments: 3, favorites: 4, shares: 5, views: 99 });
  assert.equal(page.durationMs, 9100);
  assert.deepEqual(page.media, ['https://v.douyinvod.com/h264.mp4', 'https://v.douyinvod.com/generic.mp4']);
});

check('camel-case current awemeId is matched exactly', () => {
  const page = runPage({ initial: { awemeDetail: {
    awemeId: id, title: '当前标题', description: '当前描述', createTime: 1730000000,
    authorInfo: { nickName: '当前作者', avatarMedium: { urlList: ['https://p3.douyinpic.com/a.webp'] } },
    statistics: { diggCount: '7', commentCount: 2 },
    videoInfo: { durationMs: 5000, width: 720, height: 1280, playAddrH264: { urlList: ['https://v.douyinvod.com/current.mp4'] } },
  } } });
  assert.equal(page.complete, true);
  assert.equal(page.title, '当前标题');
  assert.equal(page.author.name, '当前作者');
  assert.deepEqual(page.stats, { likes: 7, comments: 2 });
  assert.deepEqual(page.media, ['https://v.douyinvod.com/current.mp4']);
});

check('observed canonical current video DOM extracts its sole player and labeled detail fields', () => {
  const page = runPage({ dom: domFixture() });
  assert.equal(page.id, id);
  assert.equal(page.complete, true);
  assert.equal(page.title, observedTitle);
  assert.equal(page.description, page.title);
  assert.equal(page.media[0], 'https://v11-weba.douyinvod.com/video/current.mp4?sign=fixture');
  assert.equal(page.durationMs, 71401);
  assert.equal(page.width, 1080);
  assert.equal(page.height, 1920);
  assert.equal(page.cover, 'https://p3.douyinpic.com/cover/current.webp');
  assert.deepEqual(page.stats, { likes: 63000, comments: 61000, favorites: 2900, shares: 4618 });
  assert.deepEqual(page.author, { name: '小林打包日记', avatar: 'https://p3.douyinpic.com/avatar/current.webp', description: '' });
  assert.equal(page.publishedAt, Math.floor(new Date(2026, 9, 4, 13, 12, 0, 0).getTime() / 1000));
  assert.match(page.notice, /近似值/);
});

check('display-contents counters and visible responsive author copy are recovered safely', () => {
  const page = runPage({ dom: domFixture({
    displayContentsStats: true,
    authorCopies: [
      { name: '小林打包日记', path: 'MS4wLjABAAA-fixture', visible: true, displayContents: true, avatar: 'https://p3.douyinpic.com/avatar/current.webp' },
      { name: '小林打包日记', path: 'MS4wLjABAAA-fixture', visible: false, displayContents: true, childVisible: false, avatar: 'https://p3.douyinpic.com/avatar/current.webp' },
    ],
  }) });
  assert.deepEqual(page.stats, { likes: 63000, comments: 61000, favorites: 2900, shares: 4618 });
  assert.equal(page.author.name, '小林打包日记');
  assert.equal(page.author.avatar, 'https://p3.douyinpic.com/avatar/current.webp');
  assert.match(page.notice, /近似值/);
});

check('unique hidden detail counters and same-path name/avatar links are used after identity checks', () => {
  const page = runPage({ dom: domFixture({
    hiddenStats: true,
    authorCopies: [{
      name: '小林打包日记',
      path: 'MS4wLjABAAA-fixture',
      visible: true,
      avatar: 'https://p3.douyinpic.com/avatar/current.webp',
      links: [
        { path: 'MS4wLjABAAA-fixture', text: '' },
        { path: 'MS4wLjABAAA-fixture', text: '小林打包日记' },
      ],
    }],
  }) });
  assert.deepEqual(page.stats, { likes: 63000, comments: 61000, favorites: 2900, shares: 4618 });
  assert.deepEqual(page.author, { name: '小林打包日记', avatar: 'https://p3.douyinpic.com/avatar/current.webp', description: '' });
});

check('verified nickname link keeps only its first line', () => {
  const page = runPage({ dom: domFixture({
    authorCopies: [{
      name: '小林打包日记',
      path: 'MS4wLjABAAA-fixture',
      visible: true,
      avatar: 'https://p3.douyinpic.com/avatar/current.webp',
      links: [
        { path: 'MS4wLjABAAA-fixture', text: '' },
        { path: 'MS4wLjABAAA-fixture', text: '小林打包日记\n认证徽章' },
      ],
    }],
  }) });
  assert.equal(page.author.name, '小林打包日记');
  assert.equal(page.author.name.includes('认证徽章'), false);
});

check('multiple distinct user paths and duplicate or missing counters are rejected', () => {
  const ambiguousAuthor = runPage({ dom: domFixture({
    authorCopies: [{
      name: '小林打包日记', path: 'MS4wLjABAAA-fixture', visible: true,
      links: [
        { path: 'MS4wLjABAAA-fixture', text: '小林打包日记' },
        { path: 'MS4wLjABAAA-recommend', text: '推荐作者' },
      ],
    }],
  }) });
  assert.deepEqual(ambiguousAuthor.author, { name: '', avatar: '', description: '' });
  const ambiguousStats = runPage({ dom: domFixture({
    hiddenStats: true,
    duplicateStats: ['likes'],
    stats: { likes: '6.3万', comments: '6.1万', favorites: '2900' },
  }) });
  assert.deepEqual(ambiguousStats.stats, { comments: 61000, favorites: 2900 });
});

check('standard episode prefix is accepted and an empty hidden preload slot is ignored', () => {
  const episodeTitle = `第78集 | ${observedTitle}`;
  const page = runPage({ dom: domFixture({
    detailTitle: episodeTitle,
    videoCount: 2,
    extraVideo: { visible: false, rect: { width: 412, height: 0 }, currentSrc: '', src: '', duration: NaN, width: 0, height: 0 },
  }) });
  assert.equal(page.complete, true);
  assert.equal(page.title, episodeTitle);
  assert.equal(page.description, episodeTitle);
  assert.deepEqual(page.media, ['https://v11-weba.douyinvod.com/video/current.mp4?sign=fixture']);
});

check('hidden video with a source remains active and makes the player selection ambiguous', () => {
  const page = runPage({ dom: domFixture({
    videoCount: 2,
    extraVideo: {
      visible: false,
      rect: { width: 412, height: 0 },
      currentSrc: '',
      src: 'https://v11-weba.douyinvod.com/video/hidden.mp4',
      duration: NaN,
      width: 0,
      height: 0,
    },
  }) });
  assert.equal(page.complete, false);
  assert.deepEqual(page.media, []);
});

check('multiple distinct visible user identities are not guessed as the video author', () => {
  const page = runPage({ dom: domFixture({
    authorCopies: [
      { name: '小林打包日记', path: 'MS4wLjABAAA-fixture', visible: true, avatar: 'https://p3.douyinpic.com/avatar/current.webp' },
      { name: '推荐作者', path: 'MS4wLjABAAA-recommend', visible: true, avatar: 'https://p3.douyinpic.com/avatar/recommend.webp' },
    ],
  }) });
  assert.equal(page.complete, true);
  assert.deepEqual(page.author, { name: '', avatar: '', description: '' });
});

check('canonical ID mismatch prevents all DOM fallback fields', () => {
  const page = runPage({ dom: domFixture({ canonicalId: '7692362378063272892' }) });
  assert.equal(page.complete, false);
  assert.equal(page.title, '');
  assert.deepEqual(page.media, []);
  assert.deepEqual(page.stats, {});
});

check('ambiguous players and a title mismatch reject DOM fallback', () => {
  const multiple = runPage({ dom: domFixture({ videoCount: 2 }) });
  assert.equal(multiple.complete, false);
  assert.deepEqual(multiple.media, []);
  const titleMismatch = runPage({ dom: domFixture({ detailTitle: '另一个视频标题' }) });
  assert.equal(titleMismatch.complete, false);
  assert.equal(titleMismatch.title, '');
  const episodeRemainderMismatch = runPage({ dom: domFixture({ detailTitle: `第78集 | ${observedTitle} 改编版` }) });
  assert.equal(episodeRemainderMismatch.complete, false);
  assert.equal(episodeRemainderMismatch.title, '');
});

check('unknown DOM values and Blob currentSrc never become zeros or playable URLs', () => {
  const page = runPage({ dom: domFixture({
    currentSrc: 'blob:https://www.douyin.com/current-player',
    src: 'blob:https://www.douyin.com/current-player',
    poster: 'blob:https://www.douyin.com/poster',
    duration: NaN,
    width: 0,
    height: 0,
    stats: {},
    publishText: '发布时间：未知',
  }) });
  assert.equal(page.complete, true);
  assert.deepEqual(page.stats, {});
  assert.deepEqual(page.media, []);
  assert.equal(page.durationMs, null);
  assert.equal(page.width, null);
  assert.equal(page.height, null);
  assert.equal(page.cover, '');
  assert.equal(Object.hasOwn(page, 'publishedAt'), false);
  assert.match(page.notice, /官方页面观看/);
});

check('recommendation with another id cannot supply current video fields', () => {
  const page = runPage({ router: { awemeList: [
    { aweme_id: '7420000000000000099', desc: '推荐视频正文', video: { play_addr: { url_list: ['https://v.douyinvod.com/recommended.mp4'] } } },
  ] } });
  assert.equal(page.complete, false);
  assert.equal(page.description, '');
  assert.deepEqual(page.media, []);
  assert.equal(JSON.stringify(page).includes('recommended.mp4'), false);
  const whitespaceId = runPage({ initial: { awemeDetail: {
    awemeId: ` ${id} `, desc: '不应匹配的详情', videoInfo: { playAddr: { urlList: ['https://v.douyinvod.com/wrong.mp4'] } },
  } } });
  assert.equal(whitespaceId.complete, false);
  assert.deepEqual(whitespaceId.media, []);
});

check('missing statistics stay absent and blob-only media yields a return notice', () => {
  const page = runPage({ initial: { aweme_detail: {
    aweme_id: id, desc: '当前视频正文', statistics: {},
    video: { duration: 3000, width: 640, height: 360, play_addr: { url_list: ['blob:https://www.douyin.com/player'] } },
  } } });
  assert.equal(page.complete, true);
  assert.deepEqual(page.stats, {});
  assert.deepEqual(page.media, []);
  assert.match(page.notice, /官方页面观看/);
  assert.equal(JSON.stringify(page).includes('blob:'), false);
});

check('lookalike and credentialed CDN URLs are rejected', () => {
  const page = runPage({ next: { awemeDetail: {
    awemeId: id, desc: '带封面的视频', video: {
      cover: { urlList: ['https://douyinvod.com.attacker.test/cover.jpg', 'https://user@v.douyinvod.com/cover.jpg', 'https://@v.douyinvod.com/empty-user.jpg'] },
      playAddrH264: { urlList: ['https://v.douyinvod.com.attacker.test/video.mp4'] },
    },
  } } });
  assert.equal(page.complete, true);
  assert.equal(page.cover, '');
  assert.deepEqual(page.media, []);
  assert.match(page.notice, /官方页面观看/);
});

check('image aweme and DRM video omit playable media', () => {
  const image = runPage({ initial: { awemeDetail: {
    awemeId: id, awemeType: 68, desc: '图片作品', images: [{ displayImage: { urlList: ['https://p3.douyinpic.com/image.webp'] } }],
    statistics: { diggCount: 1 },
  } } });
  assert.equal(image.kind, 'image');
  assert.equal(image.complete, true);
  assert.equal(image.cover, 'https://p3.douyinpic.com/image.webp');
  assert.deepEqual(image.media, []);
  const drm = runPage({ initial: { awemeDetail: {
    awemeId: id, desc: '加密视频', video: { is_drm: true, duration: 9000, playAddrH264: { urlList: ['https://v.douyinvod.com/encrypted.mp4'] } },
  } } });
  assert.equal(drm.kind, 'video');
  assert.equal(drm.complete, true);
  assert.deepEqual(drm.media, []);
  assert.match(drm.notice, /官方页面观看/);
});

check('percent-encoded RENDER_DATA JSON is parsed', () => {
  const json = JSON.stringify({ awemeList: [{
    aweme_id: id, desc: '编码数据正文', video: { duration: 1200, play_addr_h264: { url_list: ['https://v.douyinvod.com/encoded.mp4'] } },
  }] });
  const page = runPage({ scripts: [encodeURIComponent(json)] });
  assert.equal(page.complete, true);
  assert.equal(page.description, '编码数据正文');
  assert.deepEqual(page.media, ['https://v.douyinvod.com/encoded.mp4']);
});

check('bounded traversal ignores too-deep detail and detects a challenge', () => {
  let deep = { aweme_id: id, desc: '深层正文', video: { duration: 1200 } };
  for (let index = 0; index < 24; index++) deep = { nested: deep };
  const page = runPage({ initial: { outer: deep }, body: '请完成安全验证后继续' });
  assert.equal(page.complete, false);
  assert.equal(page.challenge, true);
  assert.match(page.notice, /安全验证/);
});

check('login button alone is not classified as a login wall', () => {
  const page = runPage({ initial: { aweme_detail: { aweme_id: id, desc: '正常正文' } }, body: '登录后查看更多推荐' });
  assert.equal(page.loginVisible, false);
  assert.equal(page.complete, true);
});

process.stdout.write(`1..${passed}\n${passed} fixture groups passed\n`);
