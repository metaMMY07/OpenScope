(() => {
  // This probe reads only known page stores and JSON script payloads. It never walks window.
  const MAX_TREE_NODES = 12000;
  const MAX_DEPTH = 18;
  const MAX_SCRIPT_COUNT = 12;
  const MAX_SCRIPT_CHARS = 1000000;
  const MAX_MEDIA_URLS = 4;
  const allowedHosts = [
    'douyinvod.com', 'douyin.com', 'bytecdn.cn', 'byteimg.com',
    'douyinpic.com', 'douyinstatic.com', 'amemv.com', 'ibytedtos.com', 'snssdk.com'
  ];
  const cleanText = value => typeof value === 'string' ? value.replace(/\r\n?/g, '\n').trim() : '';
  const unwrap = value => {
    let current = value;
    for (let depth = 0; depth < 5 && current && typeof current === 'object' &&
      !Array.isArray(current) && Object.prototype.hasOwnProperty.call(current, 'value'); depth++) {
      current = current.value;
    }
    return current;
  };
  const currentId = (() => {
    const host = String(location.hostname || '').toLowerCase();
    if (host !== 'douyin.com' && host !== 'www.douyin.com') return '';
    const match = String(location.pathname || '').match(/^\/video\/(\d{8,30})\/?$/);
    return match ? match[1] : '';
  })();
  const safeUrl = raw => {
    if (typeof raw !== 'string') return '';
    const value = raw.trim();
    if (!value || value.length > 4096 || (!/^https:\/\//i.test(value) && !value.startsWith('//'))) return '';
    try {
      const url = new URL(value.startsWith('//') ? `https:${value}` : value);
      const host = url.hostname.toLowerCase();
      const authority = (value.startsWith('//') ? value.slice(2) : value.replace(/^https:\/\//i, '')).split(/[/?#]/, 1)[0];
      if (url.protocol !== 'https:' || authority.includes('@') || url.username || url.password || (url.port && url.port !== '443') ||
          !allowedHosts.some(domain => host === domain || host.endsWith(`.${domain}`))) return '';
      url.hash = '';
      return url.href;
    } catch (_) { return ''; }
  };
  const parseCount = value => {
    if (value == null || value === '') return null;
    if (typeof value === 'string' && !/^\d+$/.test(value.trim())) return null;
    const number = typeof value === 'number' ? value : Number(value);
    return Number.isSafeInteger(number) && number >= 0 ? number : null;
  };
  const positiveDimension = value => {
    const number = parseCount(value);
    return number != null && number > 0 && number <= 20000 ? number : null;
  };
  const parseDisplayCount = value => {
    if (typeof value !== 'string' || value.length > 40) return null;
    const match = value.replace(/,/g, '').trim().match(/^([0-9]{1,12}(?:\.[0-9]{1,4})?)\s*(万|亿|[kKmM])?\+?$/);
    if (!match) return null;
    const factor = ({ '万': 10000, '亿': 100000000, k: 1000, K: 1000, m: 1000000, M: 1000000 })[match[2]] || 1;
    const number = Math.floor(Number(match[1]) * factor);
    return Number.isSafeInteger(number) && number >= 0 ? number : null;
  };
  const parseLocalPublishTime = value => {
    if (typeof value !== 'string' || value.length > 80) return null;
    const match = value.trim().match(/^(?:发布时间\s*[:：]\s*)?(\d{4})-(\d{2})-(\d{2})\s+(\d{2}):(\d{2})$/);
    if (!match) return null;
    const parts = match.slice(1).map(Number);
    const date = new Date(parts[0], parts[1] - 1, parts[2], parts[3], parts[4], 0, 0);
    if (date.getFullYear() !== parts[0] || date.getMonth() !== parts[1] - 1 || date.getDate() !== parts[2] ||
        date.getHours() !== parts[3] || date.getMinutes() !== parts[4]) return null;
    return Math.floor(date.getTime() / 1000);
  };
  const timeSeconds = value => {
    const number = parseCount(value);
    if (number == null || number === 0) return null;
    return number > 100000000000 ? Math.floor(number / 1000) : number;
  };
  const firstValue = (...values) => values.map(unwrap).find(value => value != null && value !== '');
  const objectValue = value => {
    const result = unwrap(value);
    return result && typeof result === 'object' && !Array.isArray(result) ? result : null;
  };
  const candidateUrls = (raw, depth = 0) => {
    if (depth > 4 || raw == null) return [];
    const value = unwrap(raw);
    if (typeof value === 'string') {
      const url = safeUrl(value);
      return url ? [url] : [];
    }
    if (Array.isArray(value)) return value.slice(0, 12).flatMap(item => candidateUrls(item, depth + 1));
    if (typeof value !== 'object') return [];
    const urls = [];
    for (const key of ['url_list', 'urlList', 'urls', 'url', 'uri']) {
      if (Object.prototype.hasOwnProperty.call(value, key)) urls.push(...candidateUrls(value[key], depth + 1));
    }
    return urls;
  };
  const isDrm = value => {
    let current = unwrap(value);
    for (let depth = 0; depth < 4 && current && typeof current === 'object'; depth++) {
      if (current.is_drm === true || current.is_drm === 1 || current.isDrm === true || current.isDrm === 1 ||
          current.encrypted_video === true || current.encryptedVideo === true ||
          parseCount(current.drm_type ?? current.drmType) > 0) return true;
      current = objectValue(current.play_addr || current.playAddr || current.play_addr_h264 || current.playAddrH264);
    }
    return false;
  };
  const isH264 = value => {
    const codec = cleanText(value?.codec_type || value?.codecType || value?.codec || value?.gear_type || value?.gearType).toLowerCase();
    return codec.includes('h264') || codec.includes('avc');
  };
  const isKnownNonH264 = value => value?.is_h265 === true || value?.is_h265 === 1 || value?.isH265 === true ||
    value?.is_bytevc1 === true || value?.isBytevc1 === true || /h265|hevc|bytevc1/.test(
      cleanText(value?.codec_type || value?.codecType || value?.codec).toLowerCase());

  const sources = [];
  if (currentId) {
    try { sources.push({ value: window.__OpenScopeDouyinResponse }); } catch (_) {}
    try { sources.push({ value: window._ROUTER_DATA }); } catch (_) {}
    try { sources.push({ value: window.__INITIAL_STATE__ }); } catch (_) {}
    try { sources.push({ value: window.__NEXT_DATA__ }); } catch (_) {}
    try {
      const scripts = document.querySelectorAll('script[type="application/json"], script#__NEXT_DATA__, script#RENDER_DATA');
      const count = Math.min(scripts?.length || 0, MAX_SCRIPT_COUNT);
      for (let index = 0; index < count; index++) {
        const text = scripts[index]?.textContent || '';
        if (!text || text.length > MAX_SCRIPT_CHARS) continue;
        const payloads = [text];
        try {
          const decoded = decodeURIComponent(text);
          if (decoded !== text) payloads.push(decoded);
        } catch (_) {}
        for (const payload of payloads) {
          try {
            let parsed = JSON.parse(payload);
            if (typeof parsed === 'string') parsed = JSON.parse(parsed);
            sources.push({ value: parsed });
          } catch (_) {}
        }
      }
    } catch (_) {}
  }

  const matches = [];
  let visited = 0;
  const hasContentShape = value => ['desc', 'description', 'title', 'video', 'video_info', 'videoInfo',
    'images', 'statistics', 'author'].some(key => Object.prototype.hasOwnProperty.call(value, key));
  const scan = input => {
    const stack = [{ value: unwrap(input), depth: 0 }];
    const seen = new WeakSet();
    while (stack.length && visited < MAX_TREE_NODES && matches.length < 24) {
      const current = stack.pop();
      const value = unwrap(current.value);
      if (!value || typeof value !== 'object' || current.depth > MAX_DEPTH || seen.has(value)) continue;
      seen.add(value);
      visited++;
      if (!Array.isArray(value)) {
        const awemeId = typeof value.aweme_id === 'string' ? value.aweme_id : typeof value.awemeId === 'string' ? value.awemeId : '';
        if (awemeId === currentId && hasContentShape(value)) matches.push({ value });
      }
      if (current.depth === MAX_DEPTH) continue;
      if (Array.isArray(value)) {
        for (let index = Math.min(value.length, 500) - 1; index >= 0; index--) stack.push({ value: value[index], depth: current.depth + 1 });
      } else {
        const children = [];
        try {
          let count = 0;
          for (const key in value) {
            if (!Object.prototype.hasOwnProperty.call(value, key)) continue;
            const child = value[key];
            if (child && typeof child === 'object') children.push(child);
            if (++count >= 300) break;
          }
        } catch (_) { continue; }
        const available = Math.max(0, MAX_TREE_NODES - visited - stack.length);
        for (let index = Math.min(children.length, available) - 1; index >= 0; index--) {
          stack.push({ value: children[index], depth: current.depth + 1 });
        }
      }
    }
  };
  for (const source of sources) {
    if (visited >= MAX_TREE_NODES || matches.length >= 24) break;
    scan(source.value);
  }
  const score = entry => {
    const value = entry.value;
    return ['desc', 'description', 'title', 'video', 'video_info', 'videoInfo', 'images', 'statistics', 'author']
      .reduce((count, key) => count + (Object.prototype.hasOwnProperty.call(value, key) ? 1 : 0), 0);
  };
  matches.sort((left, right) => score(right) - score(left));
  const match = matches[0] || null;
  const aweme = match?.value || null;

  let bodyText = '';
  try { bodyText = String(document.body?.innerText || '').slice(0, 3000); } catch (_) {}
  const challengePattern = /验证码|安全验证|请完成验证|滑动滑块|拖动滑块|访问频繁|操作过于频繁|captcha|verify you are human/i;
  const visible = element => {
    try {
      const rect = element?.getBoundingClientRect?.();
      const style = getComputedStyle(element);
      return !!rect && rect.width > 0 && rect.height > 0 && style.visibility !== 'hidden' && style.display !== 'none';
    } catch (_) { return false; }
  };
  const visibleWithDescendant = element => {
    if (visible(element)) return true;
    try {
      const descendants = element?.querySelectorAll?.('*');
      for (let index = 0; index < Math.min(descendants?.length || 0, 32); index++) {
        if (visible(descendants[index])) return true;
      }
    } catch (_) {}
    return false;
  };
  let challenge = challengePattern.test(bodyText);
  let loginVisible = false;
  try {
    const challengeNodes = document.querySelectorAll('iframe[src*="captcha"], [id*="captcha"], [class*="captcha"], [id*="verify"], [class*="verify"]');
    for (let index = 0; index < Math.min(challengeNodes?.length || 0, 12); index++) challenge = challenge || visible(challengeNodes[index]);
  } catch (_) {}
  try {
    const loginInputs = document.querySelectorAll('input[placeholder*="手机号"], input[placeholder*="手机"], input[type="password"], input[type="tel"], input[autocomplete="tel"], input[autocomplete="one-time-code"], [class*="login-modal"] input, [class*="login-dialog"] input');
    for (let index = 0; index < Math.min(loginInputs?.length || 0, 12); index++) loginVisible = loginVisible || visible(loginInputs[index]);
  } catch (_) {}

  const domFallback = (() => {
    if (!currentId) return null;
    try {
      const canonicalLinks = document.querySelectorAll('link[rel="canonical"]');
      if (canonicalLinks.length !== 1) return null;
      const canonicalLink = canonicalLinks[0];
      const rawCanonicalValue = typeof canonicalLink.getAttribute === 'function' ? canonicalLink.getAttribute('href') : canonicalLink.href;
      const rawCanonical = String(rawCanonicalValue || '').trim();
      if (!rawCanonical) return null;
      const canonical = new URL(rawCanonical, location.href);
      if (canonical.protocol !== 'https:' || !['douyin.com', 'www.douyin.com'].includes(canonical.hostname.toLowerCase()) ||
          canonical.pathname !== `/video/${currentId}`) return null;

      const details = document.querySelectorAll('[data-e2e="video-detail"]');
      if (details.length !== 1 || !visible(details[0])) return null;
      const detail = details[0];
      const infoNodes = detail.querySelectorAll('[data-e2e="detail-video-info"]');
      if (infoNodes.length !== 1 || !visible(infoNodes[0])) return null;
      const documentTitle = cleanText(document.title);
      const titleSuffix = ' - 抖音';
      if (!documentTitle.endsWith(titleSuffix)) return null;
      const titleFromDocument = documentTitle.slice(0, -titleSuffix.length).trim();
      const titleLines = String(infoNodes[0].innerText || infoNodes[0].textContent || '').split('\n').map(cleanText).filter(Boolean);
      const detailTitle = titleLines[0] || '';
      const episodePrefix = detailTitle.match(/^第[0-9]{1,9}集\s*[|｜]\s*(.+)$/);
      const titleMatches = detailTitle === titleFromDocument || !!episodePrefix && episodePrefix[1].trim() === titleFromDocument;
      if (!titleFromDocument || !titleMatches) return null;

      const queryAll = (scope, selector) => {
        try { return Array.from(scope?.querySelectorAll?.(selector) || []).slice(0, 30); } catch (_) { return []; }
      };
      const hasVideoSource = video => {
        if (cleanText(video?.currentSrc) || cleanText(video?.src)) return true;
        return queryAll(video, 'source').some(source => {
          try { return !!cleanText(source.src || source.getAttribute?.('src')); } catch (_) { return false; }
        });
      };
      const hasVideoMetadata = video => {
        const duration = Number(video?.duration);
        const readyState = Number(video?.readyState);
        return Number.isFinite(duration) && duration > 0 || positiveDimension(video?.videoWidth) != null ||
          positiveDimension(video?.videoHeight) != null || Number.isFinite(readyState) && readyState >= 1;
      };
      const activeVideos = scope => queryAll(scope, 'video').filter(video =>
        visible(video) || hasVideoSource(video) || hasVideoMetadata(video));
      const localVideos = activeVideos(detail);
      let videoElement = null;
      if (localVideos.length === 1) videoElement = localVideos[0];
      else if (localVideos.length > 1) return null;
      else {
        let scope = detail.parentElement;
        for (let depth = 0; scope && scope !== document.documentElement && depth < 6; depth++, scope = scope.parentElement) {
          const videos = activeVideos(scope);
          if (videos.length > 1) return null;
          if (videos.length === 1) { videoElement = videos[0]; break; }
        }
      }
      if (!videoElement || !visible(videoElement)) return null;
      try {
        if (videoElement.closest?.('[data-e2e*="feed"], [data-e2e*="recommend"], [data-e2e*="comment"], [data-e2e*="related"]')) return null;
      } catch (_) { return null; }

      const currentSource = cleanText(videoElement.currentSrc);
      const declaredSource = cleanText(videoElement.src);
      const selectedSource = currentSource || declaredSource;
      const blobSource = /^blob:/i.test(selectedSource);
      const mediaUrl = blobSource ? '' : safeUrl(selectedSource);
      const durationSeconds = Number(videoElement.duration);
      const durationMs = Number.isFinite(durationSeconds) && durationSeconds > 0 && durationSeconds <= 86400
        ? Math.round(durationSeconds * 1000) : null;
      const width = positiveDimension(videoElement.videoWidth);
      const height = positiveDimension(videoElement.videoHeight);
      const cover = safeUrl(videoElement.poster) || '';

      const counts = {};
      for (const [name, selector] of Object.entries({
        likes: '[data-e2e="video-player-digg"]', comments: '[data-e2e="feed-comment-icon"]',
        favorites: '[data-e2e="video-player-collect"]', shares: '[data-e2e="video-player-share"]'
      })) {
        const nodes = queryAll(detail, selector);
        if (nodes.length !== 1) continue;
        const count = parseDisplayCount(nodes[0].innerText || nodes[0].textContent || '');
        if (count != null) counts[name] = count;
      }

      let author = { name: '', avatar: '', description: '' };
      const userCards = queryAll(detail, '[data-e2e="user-info"]');
      const authorCandidates = [];
      for (const card of userCards) {
        if (!visibleWithDescendant(card)) continue;
        try {
          if (card.closest?.('[data-e2e*="feed"], [data-e2e*="recommend"]')) continue;
        } catch (_) { continue; }
        const userLinks = queryAll(card, 'a[href*="/user/"]');
        const cardLines = String(card.innerText || card.textContent || '').split('\n').map(cleanText).filter(Boolean);
        const pathsInCard = new Map();
        for (const link of userLinks) {
          try {
            const userUrl = new URL(link.href, location.href);
            if (userUrl.protocol !== 'https:' || userUrl.username || userUrl.password || (userUrl.port && userUrl.port !== '443') ||
                !['douyin.com', 'www.douyin.com'].includes(userUrl.hostname.toLowerCase()) || !/^\/user\/[^/]+\/?$/.test(userUrl.pathname)) continue;
            const userPath = userUrl.pathname.replace(/\/+$/, '');
            if (!pathsInCard.has(userPath)) pathsInCard.set(userPath, []);
            pathsInCard.get(userPath).push(link);
          } catch (_) {}
        }
        const avatars = queryAll(card, 'img').map(image => safeUrl(image.currentSrc || image.src)).filter(Boolean);
        for (const [userPath, links] of pathsInCard) {
          const linkNames = [...new Set(links.map(link => String(link.innerText || link.textContent || '').split('\n').map(cleanText).find(Boolean) || '')
            .filter(name => name && name.length <= 80 && !/^(关注|已关注|关注中|粉丝|获赞|获赞数|作品|私信|直播)(?:\s|[:：]|$)/.test(name)))];
          authorCandidates.push({ path: userPath, linkNames, fallbackName: cardLines[0] || '', avatar: avatars[0] || '' });
        }
      }
      const authorsByPath = new Map();
      for (const candidate of authorCandidates) {
        let existing = authorsByPath.get(candidate.path);
        if (!existing) {
          existing = { linkNames: new Set(), fallbackNames: new Set(), avatar: '' };
          authorsByPath.set(candidate.path, existing);
        }
        for (const name of candidate.linkNames) existing.linkNames.add(name);
        if (candidate.fallbackName) existing.fallbackNames.add(candidate.fallbackName);
        if (!existing.avatar && candidate.avatar) existing.avatar = candidate.avatar;
      }
      if (authorsByPath.size === 1) {
        const candidate = authorsByPath.values().next().value;
        const name = candidate.linkNames.size === 1 ? [...candidate.linkNames][0] :
          candidate.linkNames.size === 0 && candidate.fallbackNames.size === 1 ? [...candidate.fallbackNames][0] : '';
        if (name) author = { name, avatar: candidate.avatar, description: '' };
      }
      const publishNodes = queryAll(detail, '[data-e2e="detail-video-publish-time"]');
      const publishedAt = publishNodes.length === 1 ? parseLocalPublishTime(publishNodes[0].innerText || publishNodes[0].textContent || '') : null;
      return { title: detailTitle, mediaUrl, blobSource, durationMs, width, height, cover, counts, author, publishedAt };
    } catch (_) { return null; }
  })();

  const description = cleanText(firstValue(aweme?.desc, aweme?.description)) || domFallback?.title || '';
  const explicitTitle = cleanText(firstValue(aweme?.title));
  const title = domFallback?.title || explicitTitle || description.split('\n').find(line => line.trim())?.trim() || '';
  const authorRaw = objectValue(firstValue(aweme?.author, aweme?.authorInfo, aweme?.user)) || {};
  const avatarRaw = firstValue(authorRaw.avatar_thumb, authorRaw.avatarThumb, authorRaw.avatar_medium, authorRaw.avatarMedium,
    authorRaw.avatar_300x300, authorRaw.avatar, authorRaw.avatarUrl);
  const avatar = candidateUrls(avatarRaw)[0] || '';
  const apiAuthor = {
    name: cleanText(firstValue(authorRaw.nickname, authorRaw.nick_name, authorRaw.nickName, authorRaw.name)),
    avatar,
    description: cleanText(firstValue(authorRaw.signature, authorRaw.description, authorRaw.signatureDescription))
  };
  const author = {
    name: apiAuthor.name || domFallback?.author.name || '',
    avatar: apiAuthor.avatar || domFallback?.author.avatar || '',
    description: apiAuthor.description
  };
  const statistics = objectValue(aweme?.statistics) || {};
  const stats = {};
  let approximateStats = false;
  for (const [name, fields] of Object.entries({
    likes: ['digg_count', 'diggCount'], comments: ['comment_count', 'commentCount'],
    favorites: ['collect_count', 'collectCount'], shares: ['share_count', 'shareCount'],
    views: ['play_count', 'playCount']
  })) {
    const raw = firstValue(...fields.map(key => statistics[key]));
    const count = parseCount(raw);
    if (count != null) stats[name] = count;
    else if (domFallback && Object.prototype.hasOwnProperty.call(domFallback.counts, name)) {
      stats[name] = domFallback.counts[name];
      approximateStats = true;
    }
  }
  const video = objectValue(firstValue(aweme?.video, aweme?.videoInfo, aweme?.video_info));
  const images = Array.isArray(unwrap(aweme?.images)) ? unwrap(aweme.images) : [];
  const awemeType = parseCount(aweme?.aweme_type ?? aweme?.awemeType ?? aweme?.item_type ?? aweme?.itemType);
  const kind = awemeType === 68 || (!video && images.length > 0) ? 'image' : 'video';
  const durationMs = parseCount(firstValue(video?.duration, video?.duration_ms, video?.durationMs)) ?? domFallback?.durationMs ?? null;
  const width = positiveDimension(firstValue(video?.width, video?.origin_width, video?.originWidth)) ?? domFallback?.width ?? null;
  const height = positiveDimension(firstValue(video?.height, video?.origin_height, video?.originHeight)) ?? domFallback?.height ?? null;
  const coverRaw = firstValue(video?.cover, video?.origin_cover, video?.originCover, video?.dynamic_cover, video?.dynamicCover,
    images[0]?.display_image, images[0]?.displayImage, images[0]?.origin_image, images[0]?.originImage, images[0]?.url_list, images[0]?.urlList);
  const cover = candidateUrls(coverRaw)[0] || safeUrl(coverRaw) || domFallback?.cover || '';
  const media = [];
  const addMedia = value => {
    for (const url of candidateUrls(value)) {
      if (!media.includes(url) && media.length < MAX_MEDIA_URLS) media.push(url);
    }
  };
  if (kind === 'video' && video && !isDrm(video) && !isDrm(aweme)) {
    addMedia(video.play_addr_h264 || video.playAddrH264);
    const bitRates = Array.isArray(unwrap(video.bit_rate)) ? unwrap(video.bit_rate).slice(0, 12) :
      (Array.isArray(unwrap(video.bitRate)) ? unwrap(video.bitRate).slice(0, 12) : []);
    for (const rate of bitRates.filter(isH264)) addMedia(rate?.play_addr || rate?.playAddr);
    addMedia(video.play_addr || video.playAddr);
    for (const rate of bitRates.filter(rate => !isH264(rate) && !isKnownNonH264(rate))) addMedia(rate?.play_addr || rate?.playAddr);
  }
  if (kind === 'video' && domFallback && !isDrm(video) && !isDrm(aweme)) {
    if (domFallback.blobSource) media.length = 0;
    else if (!media.length && domFallback.mediaUrl) addMedia(domFallback.mediaUrl);
  }
  const publishedAt = timeSeconds(firstValue(
    aweme?.create_time, aweme?.createTime, aweme?.publish_time, aweme?.publishTime, aweme?.create_time_sec)) ?? domFallback?.publishedAt ?? null;
  const hasVideoDetail = (!!video && (durationMs != null || width != null || height != null || !!cover || !!firstValue(video.play_addr, video.playAddr))) ||
    !!domFallback && (durationMs != null || width != null || height != null || !!domFallback.mediaUrl || domFallback.blobSource);
  const hasImageDetail = images.length > 0 || !!cover;
  const complete = !!currentId && ((!!aweme && (description.length > 0 || title.length > 0 || (kind === 'video' ? hasVideoDetail : hasImageDetail))) || !!domFallback);
  const notices = [];
  if (challenge) notices.push('抖音当前页面显示安全验证，请在官方页面完成验证后返回。');
  if (loginVisible) notices.push('请在抖音官方页面登录后查看。');
  if (approximateStats) notices.push('互动数来自抖音页面显示，可能为近似值。');
  if (kind === 'image' && complete) notices.push('这是图片内容，请返回抖音官方页面查看。');
  if (kind === 'video' && complete && media.length === 0) notices.push('未找到可直接交给播放器的当前视频地址，请返回抖音官方页面观看。');
  if (!complete) notices.push('未能确认与当前视频对应的完整详情，请返回抖音官方页面查看。');
  return JSON.stringify({
    id: currentId,
    title,
    description,
    author,
    publishedAt: publishedAt ?? undefined,
    durationMs: kind === 'video' ? durationMs : null,
    width,
    height,
    cover,
    stats,
    media,
    kind,
    complete,
    loginVisible,
    challenge,
    notice: notices.length ? notices.join(' ') : null
  });
})()
