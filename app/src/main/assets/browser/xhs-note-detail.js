(() => {
  // Read only the currently routed official note. Never return the raw store or video URLs.
  const unwrap = value => {
    let current = value;
    for (let i = 0; i < 4 && current && typeof current === 'object' && Object.prototype.hasOwnProperty.call(current, 'value'); i++) {
      current = current.value;
    }
    return current;
  };
  const cleanText = value => typeof value === 'string' ? value.replace(/\r\n?/g, '\n').trim() : '';
  const visible = element => {
    if (!element) return false;
    const rect = element.getBoundingClientRect();
    const style = getComputedStyle(element);
    return rect.width > 0 && rect.height > 0 && style.visibility !== 'hidden' && style.display !== 'none';
  };
  const currentId = (() => {
    if (!['www.xiaohongshu.com', 'xiaohongshu.com'].includes(location.hostname.toLowerCase())) return '';
    const match = location.pathname.match(/^\/(?:explore|search_result|discovery\/item)\/([a-f0-9]{24})\/?$/i);
    return match ? match[1].toLowerCase() : '';
  })();
  const state = unwrap(window.__INITIAL_STATE__);
  const noteState = unwrap(state?.note);
  const routedId = cleanText(unwrap(noteState?.currentNoteId)).toLowerCase();
  const routeMatches = !!currentId && (!routedId || routedId === currentId);
  const bodyText = document.body?.innerText || '';
  const challenge = /访问频繁|安全验证|请完成验证|滑动滑块|完成安全验证/.test(bodyText);
  const loginVisible = [...document.querySelectorAll('input[placeholder*=手机号], input[placeholder*=手机], input[type=password]')].some(visible) ||
    [...document.querySelectorAll('[id*=login], [class*=login-modal], [class*=login-container]')].some(el => visible(el) && !!el.querySelector('input'));
  const restricted = /笔记已删除|内容不可见|仅自己可见|笔记暂不支持查看|内容因违规无法查看/.test(bodyText);

  const storeEntry = routeMatches ? unwrap(unwrap(noteState?.noteDetailMap)?.[currentId]) : null;
  const storeNote = unwrap(storeEntry?.note) || unwrap(storeEntry?.noteInfo) || storeEntry;
  const storeId = cleanText(storeNote?.noteId || storeNote?.note_id || storeNote?.id ||
    storeEntry?.noteId || storeEntry?.note_id).toLowerCase();
  const storeMatches = !!storeNote && storeId === currentId;
  const note = storeMatches ? storeNote : null;
  const storeTitle = cleanText(note?.title);
  const storeDescription = cleanText(note?.desc) || cleanText(note?.description);

  const numberCount = raw => {
    if (typeof raw === 'number') return Number.isFinite(raw) && raw >= 0 ? Math.floor(raw) : null;
    if (typeof raw !== 'string') return null;
    const match = raw.replace(/,/g, '').trim().match(/^([0-9]+(?:\.[0-9]+)?)\s*(万|亿|[kKmM])?\+?$/);
    if (!match) return null;
    const factor = ({ '万': 10000, '亿': 100000000, k: 1000, K: 1000, m: 1000000, M: 1000000 })[match[2]] || 1;
    const count = Number(match[1]) * factor;
    return Number.isFinite(count) && count >= 0 && count < Number.MAX_SAFE_INTEGER ? Math.floor(count) : null;
  };
  const timestampSeconds = raw => {
    if (raw == null || raw === '') return null;
    const value = typeof raw === 'number' ? raw : Number(String(raw).trim());
    if (!Number.isFinite(value) || value <= 0) return null;
    const seconds = value > 1e12 ? Math.floor(value / 1000) : Math.floor(value);
    return seconds > 0 ? seconds : null;
  };
  const safeImageUrl = raw => {
    if (typeof raw !== 'string' || !raw.trim()) return '';
    try {
      const url = new URL(raw.startsWith('//') ? `https:${raw}` : raw, location.href);
      const host = url.hostname.toLowerCase();
      if (url.protocol !== 'https:' || url.username || url.password || (url.port && url.port !== '443') ||
          !(host === 'xhscdn.com' || host.endsWith('.xhscdn.com'))) return '';
      url.hash = '';
      return url.href;
    } catch (_) { return ''; }
  };
  const dimensions = raw => {
    const value = Number(raw);
    return Number.isSafeInteger(value) && value > 0 && value <= 20000 ? value : null;
  };
  const storeImages = [];
  if (note && Array.isArray(unwrap(note.imageList))) {
    for (const image of unwrap(note.imageList)) {
      if (!image || typeof image !== 'object') continue;
      const info = Array.isArray(unwrap(image.infoList)) ? unwrap(image.infoList) : [];
      const preferred = ['WB_DFT', 'WB_PRV'];
      const candidates = preferred.flatMap(scene => info.filter(x => cleanText(x?.imageScene) === scene).map(x => x?.url));
      candidates.push(image.urlDefault, image.url);
      for (const source of candidates) {
        const url = safeImageUrl(source);
        if (url) {
          storeImages.push({ url, width: dimensions(image.width), height: dimensions(image.height) });
          break;
        }
      }
    }
  }

  const titleElement = document.querySelector('#detail-title');
  const descriptionElement = document.querySelector('#detail-desc') || document.querySelector('.note-content');
  let domTitle = '';
  let domDescription = '';
  let detailRoot = null;
  if (routeMatches && visible(titleElement) && visible(descriptionElement)) {
    for (let ancestor = titleElement; ancestor && ancestor !== document.body && ancestor !== document.documentElement; ancestor = ancestor.parentElement) {
      if (ancestor.contains(descriptionElement)) { detailRoot = ancestor; break; }
    }
    domTitle = cleanText(titleElement.innerText || titleElement.textContent);
    domDescription = cleanText(descriptionElement.innerText || descriptionElement.textContent);
  }
  const domImages = [];
  if (detailRoot) {
    const sliderScopes = detailRoot.matches('.note-slider, .note-detail-slider, [data-note-detail-slider]')
      ? [detailRoot]
      : detailRoot.querySelectorAll('.note-slider, .note-detail-slider, [data-note-detail-slider]');
    const slides = [...sliderScopes].flatMap(slider => [...slider.querySelectorAll('.swiper-slide img, img')]);
    for (const image of slides) {
      if (!visible(image)) continue;
      const url = safeImageUrl(image.currentSrc || image.src);
      if (!url) continue;
      domImages.push({ url, width: dimensions(image.naturalWidth || image.width), height: dimensions(image.naturalHeight || image.height) });
      if (domImages.length >= 30) break;
    }
  }
  const description = storeDescription || domDescription;
  const images = storeImages.length ? storeImages : domImages;
  const type = cleanText(note?.type).toLowerCase();
  const kind = type === 'video' || !!unwrap(note?.video) || !!unwrap(note?.videoInfo) ? 'video' : 'normal';
  const confirmedVideo = storeMatches && kind === 'video';
  const domConfirmed = !!detailRoot && (!!domTitle || !!domDescription || domImages.length > 0);
  const title = storeTitle || domTitle || (description ? description.split('\n').find(line => line.trim())?.trim() || '' : '') ||
    (confirmedVideo ? '视频笔记' : storeMatches && images.length ? '图文笔记' : '');
  const contentConfirmed = !!description || images.length > 0 || confirmedVideo;
  const complete = routeMatches && (storeMatches || domConfirmed) && contentConfirmed;

  const interact = unwrap(note?.interactInfo) || unwrap(note?.stats) || {};
  const stats = {};
  for (const [key, raw] of Object.entries({
    likes: interact.likedCount ?? interact.likeCount ?? interact.likes,
    favorites: interact.collectedCount ?? interact.collectCount ?? interact.favorites,
    comments: interact.commentCount ?? interact.comments,
    shares: interact.shareCount ?? interact.shares
  })) {
    const count = numberCount(raw);
    if (count != null) stats[key] = count;
  }
  const user = unwrap(note?.user) || unwrap(note?.userInfo) || {};
  const avatar = safeImageUrl(user.avatar || user.avatarUrl || user.imageb || user.image);
  const publishedAt = [note?.time, note?.createTime, note?.publishTime, note?.uploadTime]
    .map(timestampSeconds).find(value => value != null) ?? null;
  const notices = [];
  if (challenge) notices.push('小红书要求完成安全验证，请在官方页面处理后返回。');
  if (loginVisible) notices.push('请在小红书官方页面登录后查看笔记。');
  if (restricted) notices.push('小红书当前限制显示这篇笔记的内容。');
  if (kind === 'video') notices.push('这是视频笔记，当前仅提供封面与介绍；请通过小红书官方页面观看。');
  const limited = challenge || loginVisible || restricted || !complete;

  return JSON.stringify({
    id: currentId, title, description,
    author: cleanText(user.nickname || user.nickName || user.name), avatar,
    publishedAt, stats, images, kind, challenge, loginVisible, complete, limited,
    notice: notices.length ? notices.join(' ') : null
  });
})()
