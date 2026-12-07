/**
 * 离线冒烟测试：跑解析逻辑，不发网络请求。
 *
 *   node --experimental-strip-types test/parse.test.ts
 *
 * 想拿真实分享页验证，把 html 存成文件后设置环境变量：
 *
 *   CANVAS_GRAB_REAL_VIDEO=path/to/video.html CANVAS_GRAB_REAL_IMAGE=path/to/image.html ...
 */
import { readFileSync } from 'node:fs';
import { extractImages, extractVideos, normalizeShareUrl, splitLinks } from '../src/share.ts';

let failed = 0;

function check(label: string, ok: boolean, detail = '') {
  console.log(`${ok ? 'PASS' : 'FAIL'}  ${label}${detail ? `  ${detail}` : ''}`);
  if (!ok) failed += 1;
}

// ---- 链接归一化 ----
check('去掉多余参数', normalizeShareUrl('https://www.doubao.com/thread/abc123?x=1') === 'https://www.doubao.com/thread/abc123');
check(
  '从整段文字里抠出链接',
  normalizeShareUrl('看这个 https://www.doubao.com/thread/xsJLVZDdVVhTg6JYw 不错') ===
    'https://www.doubao.com/thread/xsJLVZDdVVhTg6JYw',
);
try {
  normalizeShareUrl('https://example.com/thread/1');
  check('拒绝非目标域名', false);
} catch {
  check('拒绝非目标域名', true);
}
check('多链接切分去重', JSON.stringify(splitLinks('a，b c;d\na')) === JSON.stringify(['a', 'b', 'c', 'd']));

// ---- 国际站 dola ----
check('dola 链接归一化', normalizeShareUrl('https://www.dola.com/thread/AbC123?from=share') === 'https://www.dola.com/thread/AbC123');
check('无 www 的 dola 也认', normalizeShareUrl('https://dola.com/thread/xyz') === 'https://www.dola.com/thread/xyz');
try {
  normalizeShareUrl('https://www.dola.com/chat/abc');
  check('dola 非 thread 路径被拒', false);
} catch {
  check('dola 非 thread 路径被拒', true);
}

// ---- 视频解析 ----
const videoHtml = readFileSync(new URL('./fixtures/video.html', import.meta.url), 'utf8');
const videos = extractVideos(videoHtml);
check('同一 vid 只留一条', videos.length === 1, `vid=${videos[0]?.vid}`);
check('非法 vid 被丢弃', videos.every((video) => /^[\w-]{1,100}$/.test(video.vid)));
check('两种引号的 data-fn-args 都认', typeof videos[0]?.model.fallback_api === 'string');
check('key_seed 保持完整', String(videos[0]?.model.key_seed).length > 40);

// ---- 结构化通道：creation_block.creations[] 与 media[].creation.video ----
const model = (tag: string) => JSON.stringify({ fallback_api: `https://api/${tag}`, video_list: [] });
const structured = `<script>window._ROUTER_DATA = ${JSON.stringify({
  loaderData: {
    creation_block: {
      creations: [
        { video: { vid: 'vAAA', video_model: model('a') } },
        { video: { vid: 'vBBB', video_model: model('b') } },
      ],
    },
    rich_media_layout_block: {
      media: [{ creation: { video: { vid: 'vCCC', video_model: model('c') } } }],
    },
  },
})}</script>`;
const ordered = extractVideos(structured);
check('结构化容器全收齐', ordered.length === 3, ordered.map((v) => v.vid).join(','));
check('按数组顺序编号', ordered.map((v) => v.vid).join(',') === 'vAAA,vBBB,vCCC');
check('media[].creation.video 也认', ordered.some((v) => v.vid === 'vCCC'));

// ---- 图片解析 ----
const imageHtml = readFileSync(new URL('./fixtures/image.html', import.meta.url), 'utf8');
const { images } = extractImages(imageHtml);
check('三个来源各取一张', images.length === 3, images.map((image) => image.url.split('/').pop()).join(' '));
check('全部命中 image_raw', images.every((image) => image.url.includes('image_raw')));
check('没有带水印的', images.every((image) => !image.url.includes('lwm')));
check('头像和 bot 图标被过滤', images.every((image) => !image.url.includes('user-avatar') && !image.url.includes('FileBizType')));

// ---- 可选：真实页面 ----
const realVideo = process.env.CANVAS_GRAB_REAL_VIDEO;
if (realVideo) {
  const found = extractVideos(readFileSync(realVideo, 'utf8'));
  check('真实视频页解析', found.length > 0, `${found.length} 个`);
}
const realImage = process.env.CANVAS_GRAB_REAL_IMAGE;
if (realImage) {
  const result = extractImages(readFileSync(realImage, 'utf8'));
  check('真实图片页解析', result.images.length > 0, `${result.images.length} 张`);
  check('真实图片页命中原图', result.images.every((image) => !image.url.includes('lwm')));
}

console.log(failed ? `\n${failed} 项失败` : '\n全部通过');
if (failed) process.exitCode = 1;
