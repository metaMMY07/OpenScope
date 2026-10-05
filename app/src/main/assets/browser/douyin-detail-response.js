(() => {
  const SLOT = '__OpenScopeDouyinResponse';
  const MAX_RESPONSE_BYTES = 1024 * 1024;
  const MAX_TEXT = 12000;
  const MAX_URLS = 8;
  const MAX_BIT_RATES = 8;
  const DETAIL_ORIGINS = new Set(['https://www.douyin.com', 'https://www-hj.douyin.com']);
  const mediaHosts = [
    'douyinvod.com', 'douyin.com', 'bytecdn.cn', 'byteimg.com',
    'douyinpic.com', 'douyinstatic.com', 'amemv.com', 'ibytedtos.com', 'snssdk.com'
  ];
  try {
    if (Object.prototype.hasOwnProperty.call(window, SLOT)) return;
  } catch (_) { return; }

  let latest = null;
  const readCurrentId = () => {
    try {
      if (location.protocol !== 'https:' || String(location.hostname || '').toLowerCase() !== 'www.douyin.com') return '';
      const match = String(location.pathname || '').match(/^\/video\/(\d{8,30})\/?$/);
      return match ? match[1] : '';
    } catch (_) { return ''; }
  };
  try {
    Object.defineProperty(window, SLOT, {
      enumerable: false,
      configurable: false,
      get: () => {
        const currentId = readCurrentId();
        return latest && currentId && latest.aweme_detail.aweme_id === currentId ? latest : null;
      }
    });
  } catch (_) { return; }

  const isPlainObject = value => !!value && typeof value === 'object' && !Array.isArray(value);
  const safeMediaUrl = raw => {
    if (typeof raw !== 'string' || raw.length > 4096 || !/^https:\/\//i.test(raw)) return '';
    try {
      const url = new URL(raw);
      const host = url.hostname.toLowerCase();
      if (url.protocol !== 'https:' || url.username || url.password || (url.port && url.port !== '443') ||
          !mediaHosts.some(domain => host === domain || host.endsWith(`.${domain}`))) return '';
      url.hash = '';
      return url.href;
    } catch (_) { return ''; }
  };
  const copyText = (source, key, target, maxLength = 1000) => {
    const value = source?.[key];
    if (typeof value === 'string' && value.length <= maxLength) target[key] = value;
  };
  const copyScalar = (source, key, target) => {
    const value = source?.[key];
    if (typeof value === 'number' && Number.isFinite(value)) target[key] = value;
    else if (typeof value === 'string' && value.length <= 40 && /^\d+$/.test(value)) target[key] = value;
  };
  const copyFlag = (source, key, target) => {
    const value = source?.[key];
    if (typeof value === 'boolean' || typeof value === 'number' && Number.isFinite(value)) target[key] = value;
  };
  const copyUrlList = source => {
    if (!isPlainObject(source) || !Array.isArray(source.url_list)) return null;
    const urls = [];
    for (const item of source.url_list.slice(0, MAX_URLS)) {
      const url = safeMediaUrl(item);
      if (url && !urls.includes(url)) urls.push(url);
    }
    return urls.length ? { url_list: urls } : null;
  };
  const copyAddress = source => {
    const address = copyUrlList(source);
    return address;
  };
  const copyVideo = source => {
    if (!isPlainObject(source)) return null;
    const video = {};
    for (const key of ['duration', 'width', 'height']) copyScalar(source, key, video);
    for (const key of ['is_drm', 'drm_type', 'encrypted_video']) copyFlag(source, key, video);
    for (const key of ['cover', 'origin_cover', 'dynamic_cover', 'play_addr_h264', 'play_addr']) {
      const address = copyAddress(source[key]);
      if (address) video[key] = address;
    }
    const bitRates = Array.isArray(source.bit_rate) ? source.bit_rate.slice(0, MAX_BIT_RATES) : [];
    const safeRates = [];
    for (const sourceRate of bitRates) {
      if (!isPlainObject(sourceRate)) continue;
      const rate = {};
      for (const key of ['codec_type', 'gear_type']) copyText(sourceRate, key, rate, 80);
      for (const key of ['is_h265', 'is_bytevc1']) copyFlag(sourceRate, key, rate);
      const address = copyAddress(sourceRate.play_addr);
      if (address) rate.play_addr = address;
      if (Object.keys(rate).length) safeRates.push(rate);
    }
    if (safeRates.length) video.bit_rate = safeRates;
    return Object.keys(video).length ? video : null;
  };
  const copyAuthor = source => {
    if (!isPlainObject(source)) return null;
    const author = {};
    for (const key of ['nickname', 'nick_name', 'name', 'signature']) copyText(source, key, author, 500);
    const avatar = copyUrlList(source.avatar_thumb) || copyUrlList(source.avatar_medium) || copyUrlList(source.avatar);
    if (avatar) author.avatar_thumb = avatar;
    return Object.keys(author).length ? author : null;
  };
  const copyStatistics = source => {
    if (!isPlainObject(source)) return null;
    const statistics = {};
    for (const key of ['digg_count', 'comment_count', 'collect_count', 'share_count', 'play_count']) copyScalar(source, key, statistics);
    return Object.keys(statistics).length ? statistics : null;
  };
  const projectPayload = (payload, expectedId) => {
    if (!isPlainObject(payload) || !isPlainObject(payload.aweme_detail)) return null;
    const source = payload.aweme_detail;
    if (typeof source.aweme_id !== 'string' || source.aweme_id !== expectedId) return null;
    const detail = { aweme_id: source.aweme_id };
    copyText(source, 'desc', detail, MAX_TEXT);
    copyScalar(source, 'create_time', detail);
    copyScalar(source, 'aweme_type', detail);
    const video = copyVideo(source.video);
    if (video) detail.video = video;
    const statistics = copyStatistics(source.statistics);
    if (statistics) detail.statistics = statistics;
    const author = copyAuthor(source.author);
    if (author) detail.author = author;
    return { aweme_detail: detail };
  };
  const deepFreeze = value => {
    if (!value || typeof value !== 'object' || Object.isFrozen(value)) return value;
    for (const key of Object.keys(value)) deepFreeze(value[key]);
    return Object.freeze(value);
  };
  const byteLength = text => {
    try { return new TextEncoder().encode(text).byteLength; } catch (_) { return text.length * 2; }
  };
  const publishPayload = (payload, expectedId) => {
    try {
      if (!expectedId || readCurrentId() !== expectedId) return;
      const projected = projectPayload(payload, expectedId);
      if (!projected) return;
      const serialized = JSON.stringify(projected);
      if (!serialized || byteLength(serialized) > MAX_RESPONSE_BYTES) return;
      latest = deepFreeze(projected);
    } catch (_) {}
  };
  const exactEndpoint = raw => {
    try {
      if (typeof raw !== 'string' || !raw) return false;
      const url = new URL(raw, location.href);
      return url.protocol === 'https:' && DETAIL_ORIGINS.has(url.origin) &&
        !url.username && !url.password && (!url.port || url.port === '443') && url.pathname === '/aweme/v1/web/aweme/detail/';
    } catch (_) { return false; }
  };
  const getRequestMeta = (rawUrl, method) => {
    const id = readCurrentId();
    if (!id || String(method || 'GET').toUpperCase() !== 'GET' || !exactEndpoint(rawUrl)) return null;
    return { id };
  };
  const responseUrl = response => {
    try { return typeof response?.url === 'string' ? response.url : ''; } catch (_) { return ''; }
  };
  const responseIsSuccessful = response => {
    try {
      const status = Number(response?.status);
      return response?.ok !== false && status >= 200 && status < 300;
    } catch (_) { return false; }
  };
  const exceedsDeclaredSize = headers => {
    try {
      const raw = headers?.get?.('content-length');
      if (!raw) return false;
      const size = Number(raw);
      return Number.isFinite(size) && size > MAX_RESPONSE_BYTES;
    } catch (_) { return false; }
  };
  const readLimitedResponseText = response => {
    let clone;
    try {
      if (exceedsDeclaredSize(response.headers)) return Promise.resolve(null);
      clone = response.clone();
      const body = clone?.body;
      if (!body || typeof body.getReader !== 'function') return Promise.resolve(null);
      const reader = body.getReader();
      const chunks = [];
      let total = 0;
      const pump = () => reader.read().then(result => {
        if (result.done) {
          const bytes = new Uint8Array(total);
          let offset = 0;
          for (const chunk of chunks) { bytes.set(chunk, offset); offset += chunk.byteLength; }
          return new TextDecoder('utf-8').decode(bytes);
        }
        const chunk = result.value;
        if (!chunk || typeof chunk.byteLength !== 'number') return null;
        total += chunk.byteLength;
        if (total > MAX_RESPONSE_BYTES) {
          try { Promise.resolve(reader.cancel()).catch(() => {}); } catch (_) {}
          return null;
        }
        chunks.push(chunk instanceof Uint8Array ? chunk : new Uint8Array(chunk));
        return pump();
      });
      return pump().catch(() => null);
    } catch (_) { return Promise.resolve(null); }
  };
  const observeFetchResponse = (response, meta) => {
    try {
      if (!meta || readCurrentId() !== meta.id || !responseIsSuccessful(response) || !exactEndpoint(responseUrl(response))) return;
      readLimitedResponseText(response).then(text => {
        if (typeof text !== 'string' || text.length > MAX_RESPONSE_BYTES || readCurrentId() !== meta.id) return;
        try { publishPayload(JSON.parse(text), meta.id); } catch (_) {}
      }).catch(() => {});
    } catch (_) {}
  };

  try {
    const nativeFetch = window.fetch;
    if (typeof nativeFetch === 'function') {
      window.fetch = function(input, init) {
        let method = 'GET';
        let rawUrl = typeof input === 'string' ? input : '';
        try {
          method = init?.method || input?.method || 'GET';
          if (input && typeof input === 'object' && typeof input.url === 'string') rawUrl = input.url;
          else if (typeof URL !== 'undefined' && input instanceof URL) rawUrl = input.href;
        } catch (_) {}
        const meta = getRequestMeta(rawUrl, method);
        const result = nativeFetch.apply(this, arguments);
        if (meta && result && typeof result.then === 'function') {
          try {
            const observer = result.then(response => { observeFetchResponse(response, meta); }, () => {});
            if (observer && typeof observer.catch === 'function') observer.catch(() => {});
          } catch (_) {}
        }
        return result;
      };
    }
  } catch (_) {}

  try {
    const Xhr = window.XMLHttpRequest;
    const prototype = Xhr?.prototype;
    const nativeOpen = prototype?.open;
    const nativeSend = prototype?.send;
    if (prototype && typeof nativeOpen === 'function' && typeof nativeSend === 'function') {
      const metadata = new WeakMap();
      prototype.open = function(method, url) {
        const meta = getRequestMeta(url, method);
        metadata.delete(this);
        const result = nativeOpen.apply(this, arguments);
        metadata.set(this, meta);
        return result;
      };
      prototype.send = function() {
        const meta = metadata.get(this);
        if (meta && readCurrentId() === meta.id) {
          const xhr = this;
          let handled = false;
          const onLoad = () => {
            if (handled) return;
            handled = true;
            try {
              if (readCurrentId() !== meta.id || !exactEndpoint(xhr.responseURL) || Number(xhr.status) < 200 || Number(xhr.status) >= 300) return;
              let declaredLength = null;
              try {
                const value = xhr.getResponseHeader?.('content-length');
                if (value) declaredLength = Number(value);
              } catch (_) {}
              if (Number.isFinite(declaredLength) && declaredLength > MAX_RESPONSE_BYTES) return;
              if (xhr.responseType === 'json') {
                publishPayload(xhr.response, meta.id);
                return;
              }
              if (xhr.responseType !== '' && xhr.responseType !== 'text') return;
              const text = xhr.responseText;
              if (typeof text !== 'string' || text.length > MAX_RESPONSE_BYTES || byteLength(text) > MAX_RESPONSE_BYTES) return;
              try { publishPayload(JSON.parse(text), meta.id); } catch (_) {}
            } catch (_) {}
          };
          try { xhr.addEventListener('load', onLoad, { once: true }); } catch (_) {}
        }
        return nativeSend.apply(this, arguments);
      };
    }
  } catch (_) {}
})()
