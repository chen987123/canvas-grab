/**
 * 分享链接 → 原始文件直链 → 落盘。
 *
 * 桌面版和安卓版共用同一套协议理解，这里按同样的顺序实现：
 *   分享页 HTML → 挖 video_model / creation_block → 播放接口 → 解密信封 → CDN 下载
 * 不依赖 Bun 专有 API，Node 18+ 也能跑（只有 server.ts 用 Bun.serve）。
 */
import { createDecipheriv, createHash, randomUUID } from 'node:crypto';
import { once } from 'node:events';
import { createWriteStream, mkdirSync, promises as fs } from 'node:fs';
import path from 'node:path';

export type Kind = 'SHARE' | 'PLAYBACK' | 'MEDIA';

/** 所有可预期的失败都走这里，message 直接展示给用户。 */
export class GrabError extends Error {
  constructor(message: string) {
    super(message);
    this.name = 'GrabError';
  }
}

export type SharedVideo = { vid: string; model: Record<string, unknown> };

export type ResolvedVideo = {
  id: string;
  name: string;
  vid: string;
  url: string;
  width: number;
  height: number;
  definition: string;
};

export type ResolvedImage = { id: string; name: string; url: string };

export type ParseResult = { shareUrl: string; videos: ResolvedVideo[]; warnings: string[] };
export type ImageParseResult = { shareUrl: string; images: ResolvedImage[]; warnings: string[] };
export type SavedFile = { path: string; name: string };

const UA = 'Mozilla/5.0';
/** 国内站与国际站（dola.com）是同一套产品，分享页结构一致，Referer 各用各的 origin。 */
const SHARE_HOSTS = ['www.doubao.com', 'www.dola.com'];
const DEFAULT_REFERER = 'https://www.doubao.com/';
const MAX_HTML = 12 * 1024 * 1024;
const MAX_VIDEO = 1024 * 1024 * 1024;
const MAX_IMAGE = 32 * 1024 * 1024;
const PARSE_TIMEOUT = 60_000;
const DOWNLOAD_TIMEOUT = 180_000;
const REDIRECTS = new Set([301, 302, 303, 307, 308]);

/** vid 只允许字母数字下划线连字符，长度 1~100（同时用于防注入文件名）。 */
const VID_PATTERN = /^[\w-]{1,100}$/;

const MEDIA_DOMAINS = [
  'doubao.com',
  // aka.doubaocdn.com 是封面/缩略图的 CDN，不在 doubao.com 域下，漏了会让封面下载 400
  'doubaocdn.com',
  'dola.com',
  'byteimg.com',
  'ibytedtos.com',
  '365yg.com',
  'douyinvod.com',
  'douyin.com',
];
const PLAYBACK_DOMAINS = ['snssdk.com'];

const SALT_B64 =
  'TdTC5rgxYgkOUrPHpnM7pByyRiuCmrWKGWs521cXdST0m69/COjWjSanLjfBqVovHwWlGJKu8pSXMrYqOKrdWA==';

// ------------------------------------------------------------------ 链接

// 捕获域名与 id：输入可能不带 www，统一归一化成 www.<域名>/thread/<id>
const THREAD = /https:\/\/(?:www\.)?((?:doubao|dola)\.com)\/thread\/([A-Za-z0-9_-]+)(?=$|[\s/?#。，、）)\]」])/;
const SEPARATORS = /[\s，,;；]+/;

/** 只认 https://www.{doubao,dola}.com/thread/<id>，多余参数一律丢掉。 */
export function normalizeShareUrl(input: string | null | undefined): string {
  if (!input || input.length > 10_000) throw new GrabError('请粘贴有效的分享链接');
  const match = THREAD.exec(input);
  if (!match) {
    throw new GrabError('请使用分享功能生成的分享链接，形如 https://www.doubao.com/thread/…');
  }
  const [, domain, id] = match;
  return `https://www.${domain}/thread/${id}`;
}

/** 一次贴多条：按空白/中英文逗号分号切开，去空去重，保持原顺序。 */
export function splitLinks(text: string): string[] {
  const seen = new Set<string>();
  const out: string[] = [];
  for (const item of text.split(SEPARATORS)) {
    const value = item.trim();
    if (!value || seen.has(value)) continue;
    seen.add(value);
    out.push(value);
  }
  return out;
}

// ------------------------------------------------------------------ 网络

function validate(raw: string, kind: Kind): URL {
  let url: URL;
  try {
    url = new URL(raw);
  } catch {
    throw new GrabError('返回了不受支持的资源地址');
  }
  if (url.protocol !== 'https:' || url.username || url.password || (url.port && url.port !== '443')) {
    throw new GrabError('返回了不受支持的资源地址');
  }
  if (kind === 'SHARE') {
    if (!SHARE_HOSTS.includes(url.hostname) || !url.pathname.startsWith('/thread/')) {
      throw new GrabError('分享链接跳转到了不支持的页面');
    }
    return url;
  }
  const domains = kind === 'MEDIA' ? MEDIA_DOMAINS : PLAYBACK_DOMAINS;
  if (!domains.some((domain) => url.hostname.endsWith(`.${domain}`))) {
    throw new GrabError('返回了不受支持的资源地址');
  }
  if (kind === 'PLAYBACK' && !url.pathname.startsWith('/video/fplay/')) {
    throw new GrabError('视频播放信息格式已变化，请稍后重试');
  }
  return url;
}

/** 手动跟跳转（最多 4 次），每一跳都重新做域名/协议校验，避免被 302 带去任意主机。 */
async function request(initial: string, kind: Kind, timeoutMs: number): Promise<Response> {
  let current = initial;
  for (let attempt = 0; attempt <= 4; attempt += 1) {
    validate(current, kind);
    // 分享页用目标站自己的 origin 当 Referer，CDN 只认国内站的固定值
    const referer = kind === 'SHARE' ? `${new URL(current).origin}/` : DEFAULT_REFERER;
    const response = await fetch(current, {
      headers: { 'user-agent': UA, referer },
      redirect: 'manual',
      signal: AbortSignal.timeout(timeoutMs),
    });
    if (REDIRECTS.has(response.status)) {
      const location = response.headers.get('location');
      await response.body?.cancel();
      if (!location) throw new GrabError('资源跳转异常');
      current = new URL(location, current).toString();
      continue;
    }
    if (!response.ok) {
      const code = response.status;
      await response.body?.cancel();
      throw new GrabError(`资源暂时无法访问（HTTP ${code}），请重新解析`);
    }
    return response;
  }
  throw new GrabError('跳转次数过多');
}

async function readText(url: string, kind: Kind, timeoutMs: number): Promise<string> {
  const response = await request(url, kind, timeoutMs);
  const body = response.body;
  if (!body) throw new GrabError('服务端返回了空内容，请稍后重试');
  const reader = body.getReader();
  const chunks: Uint8Array[] = [];
  let total = 0;
  while (true) {
    const { done, value } = await reader.read();
    if (done) break;
    if (!value) continue;
    total += value.byteLength;
    if (total > MAX_HTML) throw new GrabError('分享内容过大，请减少分享的数量');
    chunks.push(value);
  }
  return Buffer.concat(chunks.map((chunk) => Buffer.from(chunk))).toString('utf8');
}

// ------------------------------------------------------------------ HTML 抽取

/**
 * 注意 `\{` 的转义：安卓侧 ICU 正则不接受裸 `{`，桌面 V8 接受，
 * 两端共用一个写法可以避免"本地测通了、装机崩了"。
 */
const ATTR = /data-fn-args=(?:"([^"]+)"|'([^']+)')/g;
const SCRIPT = /(?:_ROUTER_DATA|_SSR_DATA)\s*=\s*(\{[\s\S]*?)<\/script>/g;
const ENTITY = /&(?:quot|apos|amp|lt|gt|#\d+|#x[0-9a-f]+);/gi;

const NAMED: Record<string, string> = { '&quot;': '"', '&apos;': "'", '&amp;': '&', '&lt;': '<', '&gt;': '>' };

function unescapeHtml(value: string): string {
  return value.replace(ENTITY, (entity) => {
    const lower = entity.toLowerCase();
    if (NAMED[lower]) return NAMED[lower];
    const code = lower.startsWith('&#x')
      ? Number.parseInt(lower.slice(3, -1), 16)
      : Number.parseInt(lower.slice(2, -1), 10);
    return Number.isFinite(code) && code >= 0 && code <= 0x10ffff ? String.fromCodePoint(code) : entity;
  });
}

/** 按出现位置排序后解析：两类块在页面里交替出现，分开收集会打乱顺序。 */
function roots(html: string): unknown[] {
  const blocks: Array<[number, string]> = [];
  for (const match of html.matchAll(ATTR)) {
    const payload = match[1] || match[2] || '';
    if (payload) blocks.push([match.index ?? 0, unescapeHtml(payload)]);
  }
  for (const match of html.matchAll(SCRIPT)) {
    const body = match[1].trim().replace(/;$/, '');
    if (body) blocks.push([match.index ?? 0, body]);
  }
  blocks.sort((a, b) => a[0] - b[0]);
  const out: unknown[] = [];
  for (const [, text] of blocks) {
    try {
      out.push(JSON.parse(text));
    } catch {
      /* 解不出来的块直接跳过，页面里总有几个不是 JSON 的脚本 */
    }
  }
  return out;
}

// ------------------------------------------------------------------ 视频

export function extractVideos(html: string): SharedVideo[] {
  const found = new Map<string, SharedVideo>();
  let visited = 0;

  /** vid + video_model.fallback_api 齐了才算一条可解析的视频。两条通道共用这个判定。 */
  const add = (node: Record<string, unknown>) => {
    const raw = node.video_model;
    if (raw === undefined || raw === null) return;
    let model: Record<string, unknown> | null = null;
    if (typeof raw === 'object') model = raw as Record<string, unknown>;
    else if (typeof raw === 'string') {
      try {
        model = JSON.parse(raw) as Record<string, unknown>;
      } catch {
        model = null;
      }
    }
    if (!model || typeof model.fallback_api !== 'string') return;
    const vid = String(node.vid ?? model.video_id ?? '');
    if (!VID_PATTERN.test(vid)) return;
    found.set(vid, { vid, model });
  };

  /**
   * 通道一：结构化。
   * creation_block.creations[] 与 rich_media_layout_block.media[] 里的每一项，
   * 要么自己就是视频对象（vid + video_model），要么把视频包在 video / creation.video 下。
   * 按数组顺序收，多视频的编号才和页面上看到的一致。
   */
  const takeContainer = (list: unknown[]) => {
    for (const item of list) {
      if (!item || typeof item !== 'object' || Array.isArray(item)) continue;
      const rec = item as Record<string, unknown>;
      for (const candidate of [rec, rec.video, (rec.creation as Record<string, unknown> | undefined)?.video]) {
        if (candidate && typeof candidate === 'object' && !Array.isArray(candidate)) {
          add(candidate as Record<string, unknown>);
        }
      }
    }
  };

  const findContainers = (value: unknown, depth: number) => {
    if (depth > 32 || ++visited > 80_000) return;
    if (typeof value === 'string') {
      const head = value.trimStart();
      if (head.startsWith('{') || head.startsWith('[')) {
        try {
          findContainers(JSON.parse(value), depth + 1);
        } catch {
          /* 不是 JSON */
        }
      }
      return;
    }
    if (Array.isArray(value)) {
      for (const item of value) findContainers(item, depth + 1);
      return;
    }
    if (value && typeof value === 'object') {
      for (const [key, child] of Object.entries(value as Record<string, unknown>)) {
        // video_list 是 video_model 内部的清晰度档位数组，不是创作容器，别当成一路
        if ((key === 'creations' || key === 'media') && Array.isArray(child)) takeContainer(child);
        findContainers(child, depth + 1);
      }
    }
  };

  /** 通道二：整页扫描。结构变了、容器改名了都还能捞到，作为兜底。 */
  const walk = (value: unknown, depth: number) => {
    if (depth > 32 || ++visited > 160_000) return;
    if (typeof value === 'string') {
      const head = value.trimStart();
      if (head.startsWith('{') || head.startsWith('[')) {
        try {
          walk(JSON.parse(value), depth + 1);
        } catch {
          /* 不是 JSON */
        }
      }
      return;
    }
    if (Array.isArray(value)) {
      for (const item of value) walk(item, depth + 1);
      return;
    }
    if (value && typeof value === 'object') {
      add(value as Record<string, unknown>);
      for (const key of Object.keys(value)) walk((value as Record<string, unknown>)[key], depth + 1);
    }
  };

  const allRoots = roots(html);
  for (const root of allRoots) findContainers(root, 0);
  for (const root of allRoots) walk(root, 0);

  if (!found.size) {
    throw new GrabError('没有找到可解析的视频。请确认分享中包含已生成的视频，且链接未失效。');
  }
  if (found.size > 20) throw new GrabError('单次最多解析 20 个视频，请缩小分享范围');
  return [...found.values()];
}

/** SHA512(SHA512(seed) || SALT) 前 32 字节 = key(16) + iv(16)，密文去掉 4 字节前缀后按 PKCS#7 解。 */
function decodePlayback(encoded: string, seed: string | null): string {
  let bytes = Buffer.from(encoded, 'base64');
  const head = bytes.subarray(0, 8).toString('utf8');
  if (!head.startsWith('https://')) {
    if (!seed || bytes.length < 20) throw new GrabError('视频地址格式已变化');
    const seedHash = createHash('sha512').update(Buffer.from(seed, 'base64')).digest();
    const material = createHash('sha512')
      .update(Buffer.concat([seedHash, Buffer.from(SALT_B64, 'base64')]))
      .digest();
    const decipher = createDecipheriv('aes-128-cbc', material.subarray(0, 16), material.subarray(16, 32));
    bytes = Buffer.concat([decipher.update(bytes.subarray(4)), decipher.final()]);
  }
  const text = bytes.toString('utf8').replace(/[\x00-\x20]+$/, '');
  return validate(text, 'MEDIA').toString();
}

function positive(value: unknown): number {
  if (typeof value === 'number') return value > 0 ? value : 0;
  if (typeof value === 'string') {
    const parsed = Number(value);
    return Number.isFinite(parsed) && parsed > 0 ? parsed : 0;
  }
  return 0;
}

function truthy(value: unknown): boolean {
  if (value === null || value === undefined) return false;
  if (typeof value === 'boolean') return value;
  if (typeof value === 'number') return value !== 0;
  if (typeof value === 'string') return value.length > 0;
  return true;
}

type Rendition = { url: string; width: number; height: number; definition: string };

/** 分辨率 → 码率 → 体积降序，取第一个没有水印标记、没有加密、mp4 的档位。 */
function selectCleanRendition(model: Record<string, unknown>): Rendition {
  const raw = model.video_list;
  const entries: Array<Record<string, unknown>> = [];
  if (Array.isArray(raw)) {
    for (const item of raw) if (item && typeof item === 'object') entries.push(item as Record<string, unknown>);
  } else if (raw && typeof raw === 'object') {
    for (const value of Object.values(raw as Record<string, unknown>)) {
      if (value && typeof value === 'object') entries.push(value as Record<string, unknown>);
    }
  }

  entries.sort((a, b) => {
    const area = positive(b.vwidth) * positive(b.vheight) - positive(a.vwidth) * positive(a.vheight);
    if (area !== 0) return area;
    const rateA = positive(a.real_bitrate) || positive(a.bitrate);
    const rateB = positive(b.real_bitrate) || positive(b.bitrate);
    if (rateA !== rateB) return rateB - rateA;
    return positive(b.size) - positive(a.size);
  });

  const seed = typeof model.key_seed === 'string' && model.key_seed ? model.key_seed : null;

  for (const entry of entries) {
    const logo = entry.logo_type == null ? '' : String(entry.logo_type).trim().toLowerCase();
    if (logo && logo !== '0' && logo !== 'unwatermarked') continue;
    if (truthy(entry.encryption_method)) continue;
    if (entry.vtype !== 'mp4') continue;

    for (const key of ['main_url', 'backup_url_1']) {
      const encoded = typeof entry[key] === 'string' ? (entry[key] as string) : '';
      if (!encoded) continue;
      try {
        const url = decodePlayback(encoded, seed);
        const label = (new URL(url).searchParams.get('lr') || '').trim().toLowerCase();
        if (label !== 'unwatermarked' && label.includes('watermark')) continue;
        return {
          url,
          width: Math.trunc(positive(entry.vwidth)),
          height: Math.trunc(positive(entry.vheight)),
          definition: typeof entry.definition === 'string' ? entry.definition : '',
        };
      } catch {
        /* 这一档坏了就试备份地址或下一档 */
      }
    }
  }
  throw new GrabError('暂未获得可下载的无水印视频，请重新解析或稍后重试；没有用带水印版本代替。');
}

async function resolveVideo(video: SharedVideo, name: string): Promise<ResolvedVideo> {
  if (!VID_PATTERN.test(video.vid)) throw new GrabError('无法识别选中的视频');

  // 页面里 fallback_api 的路径斜杠常被转义成 \u002f，先还原再校验
  const rawApi = String(video.model.fallback_api ?? '').replace(/\\u002[fF]/g, '/');
  const api = validate(rawApi, 'PLAYBACK');
  if (!api.searchParams.get('key_seed')) throw new GrabError('此视频暂不支持原文件解析');

  api.searchParams.set('logo_type', 'unwatermarked');
  api.searchParams.delete('force_fids');
  api.searchParams.set('channel', 'no');
  api.searchParams.set('codec_type', '8');

  const text = await readText(api.toString(), 'PLAYBACK', PARSE_TIMEOUT);
  let payload: Record<string, unknown>;
  try {
    payload = JSON.parse(text) as Record<string, unknown>;
  } catch {
    throw new GrabError('服务端暂时没有返回有效数据，请检查网络后重试');
  }

  if (Number(payload.code ?? -1) !== 0) throw new GrabError('暂未返回可用的播放信息');
  const info = payload.video_info as Record<string, unknown> | undefined;
  if (!info || Number(info.code ?? -1) !== 0) throw new GrabError('暂未返回可用的播放信息');
  const data = info.data as Record<string, unknown> | undefined;
  if (!data) throw new GrabError('暂未返回可用的播放信息');

  const returnedVid = typeof data.video_id === 'string' ? data.video_id : '';
  if (returnedVid && returnedVid !== video.vid) {
    throw new GrabError('视频信息不匹配，已停止下载，请重新解析');
  }

  const best = selectCleanRendition(data);
  return {
    id: randomUUID(),
    name,
    vid: video.vid,
    url: best.url,
    width: best.width,
    height: best.height,
    definition: best.definition,
  };
}

// ------------------------------------------------------------------ 图片

const IMAGE_HOSTS = ['byteimg.com', 'ibytedtos.com', 'bytecdn.cn', 'volccdn.com', 'doubao.com', 'doubaocdn.com', 'dola.com'];
const EXCLUDE_PATH = [
  'user-avatar', 'filebiztype', 'icon-tiny', '/icon/', '/icons/', '/avatar/', '/avatars/',
  '/emoticon/', '/emoji/', '/obj/', '/static/', '/assets/',
];
const IMAGE_EXT = /\.(?:jpe?g|png|webp|heic|heif|avif|gif)(?:$|~)/i;
const CREATION_FIELDS = ['image_ori_raw', 'image_ori', 'image_raw', 'image_preview', 'image_thumb'];
const CONTAINER_KEYS = ['creations', 'media', 'items'];
const MAX_IMAGES = 60;
const MAX_URLS = 400;

function watermarkOf(raw: string): number {
  const pathOnly = raw.split('?')[0].toLowerCase();
  const cut = pathOnly.indexOf('~tplv');
  const tplv = cut >= 0 ? pathOnly.slice(cut + 5) : '';
  if (tplv.includes('image_raw') || tplv.includes('ori_raw')) return 0;
  if (!tplv) return 0;
  if (tplv.includes('lwm') || tplv.includes('watermark')) return 2;
  return 1;
}

type Candidate = { url: string; watermark: number; format: number };

function classifyImage(raw: string): Candidate | null {
  let url: URL;
  try {
    url = new URL(raw);
  } catch {
    return null;
  }
  if (url.protocol !== 'https:' || (url.port && url.port !== '443')) return null;
  if (!IMAGE_HOSTS.some((host) => url.hostname === host || url.hostname.endsWith(`.${host}`))) return null;

  const pathOnly = decodeURIComponent(url.pathname).toLowerCase();
  if (EXCLUDE_PATH.some((item) => pathOnly.includes(item))) return null;

  if (!IMAGE_EXT.test(pathOnly)) {
    const imageHost = url.hostname.includes('imagex') || url.hostname.includes('image');
    const signed =
      url.searchParams.has('x-signature') || url.searchParams.has('lk3s') || url.searchParams.has('rk3s');
    if (!(imageHost && signed)) return null;
  }

  const ext = pathOnly.slice(pathOnly.lastIndexOf('.') + 1);
  const format = ext === 'png' || ext === 'jpg' || ext === 'jpeg' ? 0 : ext === 'webp' ? 1 : 2;
  return { url: raw, watermark: watermarkOf(raw), format };
}

/** 去掉 `~tplv` 模板段与扩展名，且**不带主机**——同一张图的变体分布在不同 CDN 主机上。 */
function stemOf(raw: string): string {
  const pathOnly = decodeURIComponent(new URL(raw).pathname);
  let value = pathOnly;
  const cut = value.indexOf('~tplv');
  if (cut > 0) value = value.slice(0, cut);
  const dot = value.lastIndexOf('.');
  if (dot > value.lastIndexOf('/')) value = value.slice(0, dot);
  return value;
}

function urlOf(value: unknown): string | null {
  if (typeof value === 'string') return value.trim().startsWith('http') ? value.trim() : null;
  if (value && typeof value === 'object') {
    const url = (value as Record<string, unknown>).url;
    if (typeof url === 'string' && url.trim().startsWith('http')) return url.trim();
  }
  return null;
}

export function extractImages(html: string): { images: ResolvedImage[]; warnings: string[] } {
  const creations: Array<Record<string, unknown>> = [];
  const allUrls = new Set<string>();
  let visited = 0;

  const harvest = (node: Record<string, unknown>) => {
    if (node.image && typeof node.image === 'object') creations.push(node);
    for (const key of CONTAINER_KEYS) {
      const arr = node[key];
      if (!Array.isArray(arr)) continue;
      for (const item of arr) {
        if (!item || typeof item !== 'object') continue;
        const entry = item as Record<string, unknown>;
        if (entry.image && typeof entry.image === 'object') creations.push(entry);
        const nested = entry.creation;
        if (nested && typeof nested === 'object') {
          const creation = nested as Record<string, unknown>;
          if (creation.image && typeof creation.image === 'object') creations.push(creation);
        }
      }
    }
  };

  const walk = (value: unknown, depth: number) => {
    if (depth > 32 || ++visited > 120_000 || creations.length > MAX_IMAGES * 2) return;
    if (typeof value === 'string') {
      const trimmed = value.trim();
      if (trimmed.startsWith('http')) {
        if (trimmed.length <= 4096 && allUrls.size < MAX_URLS) allUrls.add(trimmed);
      } else if (trimmed.startsWith('{') || trimmed.startsWith('[')) {
        try {
          walk(JSON.parse(trimmed), depth + 1);
        } catch {
          /* 不是 JSON */
        }
      }
      return;
    }
    if (Array.isArray(value)) {
      for (const item of value) walk(item, depth + 1);
      return;
    }
    if (value && typeof value === 'object') {
      harvest(value as Record<string, unknown>);
      for (const key of Object.keys(value)) walk((value as Record<string, unknown>)[key], depth + 1);
    }
  };

  for (const root of roots(html)) walk(root, 0);

  // 结构化优先：一条 creation = 一张图，不用猜变体
  const structured = new Map<string, string>();
  for (const creation of creations) {
    const image = creation.image;
    if (!image || typeof image !== 'object') continue;
    let picked: string | null = null;
    for (const field of CREATION_FIELDS) {
      const candidate = urlOf((image as Record<string, unknown>)[field]);
      if (!candidate) continue;
      if (watermarkOf(candidate) >= 2) continue;
      picked = candidate;
      break;
    }
    if (!picked || !classifyImage(picked)) continue;
    const stem = stemOf(picked);
    if (!structured.has(stem)) structured.set(stem, picked);
    if (structured.size >= MAX_IMAGES) break;
  }
  if (structured.size) return finishImages([...structured.values()], 0);

  // 兜底：整页扫描
  const groups = new Map<string, Candidate[]>();
  for (const text of allUrls) {
    const candidate = classifyImage(text);
    if (!candidate) continue;
    const stem = stemOf(text);
    const bucket = groups.get(stem);
    if (bucket) bucket.push(candidate);
    else groups.set(stem, [candidate]);
  }

  const chosen: string[] = [];
  let onlyWatermark = 0;
  for (const variants of groups.values()) {
    variants.sort((a, b) => a.watermark - b.watermark || a.format - b.format);
    const best = variants[0];
    // 宁可不给，也不拿带水印的凑数
    if (best.watermark >= 2) {
      onlyWatermark += 1;
      continue;
    }
    chosen.push(best.url);
    if (chosen.length >= MAX_IMAGES) break;
  }

  if (!chosen.length) {
    throw new GrabError(
      onlyWatermark > 0
        ? `这条分享里的 ${onlyWatermark} 张图只有带水印版本，已跳过。`
        : '没有找到可下载的图片。请确认这条分享里包含已生成的图片（视频请切到「视频下载」）。',
    );
  }
  return finishImages(chosen, onlyWatermark);
}

function finishImages(urls: string[], onlyWatermark: number): { images: ResolvedImage[]; warnings: string[] } {
  return {
    images: urls.map((url, index) => ({ id: `img-${index}`, name: `图片 ${index + 1}`, url })),
    warnings: onlyWatermark > 0 ? [`${onlyWatermark} 张图只有带水印版本，已跳过`] : [],
  };
}

// ------------------------------------------------------------------ 落盘

function sniffImageMime(head: Buffer): string | null {
  if (head.length < 4) return null;
  if (head[0] === 0xff && head[1] === 0xd8) return 'image/jpeg';
  if (head[0] === 0x89 && head[1] === 0x50 && head[2] === 0x4e && head[3] === 0x47) return 'image/png';
  if (head.length >= 12 && head.subarray(0, 4).toString('ascii') === 'RIFF' && head.subarray(8, 10).toString('ascii') === 'WE') {
    return 'image/webp';
  }
  if (head.subarray(0, 3).toString('ascii') === 'GIF') return 'image/gif';
  if (head.length >= 12 && head.subarray(4, 8).toString('ascii') === 'ftyp') {
    const brand = head.subarray(8, 12).toString('ascii').toLowerCase();
    if (brand.startsWith('heic') || brand.startsWith('heix') || brand.startsWith('mif1')) return 'image/heic';
    if (brand.startsWith('avif')) return 'image/avif';
  }
  return null;
}

function imageExtension(mime: string): string {
  switch (mime.toLowerCase()) {
    case 'image/png':
      return 'png';
    case 'image/webp':
      return 'webp';
    case 'image/gif':
      return 'gif';
    case 'image/heic':
    case 'image/heif':
      return 'heic';
    case 'image/avif':
      return 'avif';
    default:
      return 'jpg';
  }
}

function shortHash(text: string): string {
  return createHash('sha1').update(text).digest('hex').slice(0, 8);
}

export type Progress = (received: number, total: number) => void;

type SaveOptions = {
  kind: 'video' | 'image';
  /** 扩展名要等文件头到手才知道，所以文件名在流开头决定。 */
  fileName: (head: Buffer, headerMime: string) => string;
  onProgress?: Progress;
};

/**
 * 下载并落盘。视频校验 MP4 头，图片校验文件头并据此定扩展名。
 * 先写 .part 再改名：中断不会留下半截文件，也不会和同名文件抢句柄。
 */
async function save(url: string, dir: string, options: SaveOptions): Promise<SavedFile> {
  const limit = options.kind === 'video' ? MAX_VIDEO : MAX_IMAGE;
  const need = options.kind === 'video' ? 12 : 16;
  const response = await request(url, 'MEDIA', DOWNLOAD_TIMEOUT);
  const declared = Number(response.headers.get('content-length') ?? -1);
  if (declared > limit) {
    await response.body?.cancel();
    throw new GrabError(options.kind === 'video' ? '视频超过 1 GB，暂不支持保存' : '图片超过 32 MB，已跳过');
  }
  if (!response.body) throw new GrabError(options.kind === 'video' ? '视频文件为空' : '图片内容为空');

  const headerMime = (response.headers.get('content-type') || '').split(';')[0].trim().toLowerCase();
  const reader = response.body.getReader();

  let head = Buffer.alloc(0);
  let size = 0;
  let target = '';
  let temp = '';
  let output: ReturnType<typeof createWriteStream> | null = null;

  try {
    while (true) {
      const { done, value } = await reader.read();
      if (done) break;
      if (!value) continue;
      const chunk = Buffer.from(value);
      size += chunk.byteLength;
      if (size > limit) {
        throw new GrabError(options.kind === 'video' ? '视频超过 1 GB，已停止保存' : '图片超过 32 MB，已停止保存');
      }

      if (!output) {
        // 头部还没攒够就先不下盘，避免用错扩展名建文件
        head = Buffer.concat([head, chunk]);
        if (head.length < need) continue;
        if (options.kind === 'video' && head.subarray(4, 8).toString('ascii') !== 'ftyp') {
          throw new GrabError('返回内容不是 MP4 视频，请重新解析');
        }
        if (options.kind === 'image' && head.length < 4) throw new GrabError('图片内容为空');

        mkdirSync(dir, { recursive: true });
        target = path.join(dir, options.fileName(head, headerMime));
        temp = `${target}.part`;
        output = createWriteStream(temp);
        output.write(head);
        options.onProgress?.(size, declared);
        continue;
      }

      output.write(chunk);
      options.onProgress?.(size, declared);
    }

    if (!output) {
      throw new GrabError(options.kind === 'video' ? '视频文件不完整，请重试' : '图片内容为空');
    }
    output.end();
    // once() 在 'error' 事件上会 reject，不用另挂监听
    await once(output, 'close');

    if (size < 32) throw new GrabError(options.kind === 'video' ? '视频文件不完整，请重试' : '图片文件不完整，请重试');
    if (options.kind === 'video' && declared > 0 && size !== declared) throw new GrabError('视频下载不完整，请重试');
    // 图片只判截断：多几个尾部字节不影响解码，少了才是真坏
    if (options.kind === 'image' && declared > 0 && size < declared) throw new GrabError('图片下载不完整，请重试');

    await fs.rename(temp, target);
    return { path: target, name: path.basename(target) };
  } catch (error) {
    output?.destroy();
    if (temp) await fs.rm(temp, { force: true }).catch(() => undefined);
    throw error;
  }
}

// ------------------------------------------------------------------ 对外

export class ShareService {
  /** 一条分享链接 → 可下载的视频列表。单个视频失败不影响其它视频。 */
  async parse(input: string): Promise<ParseResult> {
    const shareUrl = normalizeShareUrl(input);
    const html = await readText(shareUrl, 'SHARE', PARSE_TIMEOUT);
    const videos = extractVideos(html);
    const resolved: ResolvedVideo[] = [];
    const warnings: string[] = [];

    for (const [index, video] of videos.entries()) {
      try {
        resolved.push(await resolveVideo(video, `视频 ${index + 1}`));
      } catch (error) {
        const message = error instanceof Error ? error.message : String(error);
        warnings.push(
          `视频 ${index + 1}：` +
            (error instanceof GrabError && !message.includes('http') ? message : '解析失败，请稍后重试'),
        );
      }
    }
    if (!resolved.length) throw new GrabError(warnings.join('\n') || '暂未找到可用的视频');
    return { shareUrl, videos: resolved, warnings };
  }

  /** 一条分享链接 → 可下载的图片列表。 */
  async parseImages(input: string): Promise<ImageParseResult> {
    const shareUrl = normalizeShareUrl(input);
    const html = await readText(shareUrl, 'SHARE', PARSE_TIMEOUT);
    const { images, warnings } = extractImages(html);
    return { shareUrl, images, warnings };
  }

  saveVideo(video: ResolvedVideo, dir: string, onProgress?: Progress): Promise<SavedFile> {
    return save(video.url, dir, {
      kind: 'video',
      fileName: () => `canvas-${video.vid}-${randomUUID().slice(0, 8)}.mp4`,
      onProgress,
    });
  }

  saveImage(image: ResolvedImage, dir: string, onProgress?: Progress): Promise<SavedFile> {
    return save(image.url, dir, {
      kind: 'image',
      fileName: (head, headerMime) => {
        // 认不出文件头就用 Content-Type，再不行按 jpg 存——总比存成 .bin 打不开强
        const mime = sniffImageMime(head) || (headerMime.startsWith('image/') ? headerMime : 'image/jpeg');
        return `canvas-img-${shortHash(image.url)}-${randomUUID().slice(0, 6)}.${imageExtension(mime)}`;
      },
      onProgress,
    });
  }
}
