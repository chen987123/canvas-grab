import { writeFileSync } from 'node:fs';

const HOSTS = ['p3', 'p6', 'p11', 'p26'];
const host = (i) => `https://${HOSTS[i % 4]}-flow-imagex-sign.byteimg.com/tos-cn-i-a9rns2rl98/rc_gen_image`;

function creation(id, n) {
  return {
    id: `c${n}`,
    image: {
      key: `k${n}`,
      image_thumb: { url: `${host(n)}/${id}.png~tplv-a9rns2rl98-cthumb_lwm3.png` },
      image_ori: { url: `${host(n + 1)}/${id}.png~tplv-a9rns2rl98-cgen_lwm3.png` },
      image_ori_raw: { url: `${host(n + 2)}/${id}.jpeg~tplv-a9rns2rl98-image_raw.jpeg` },
      width: 2848,
      height: 1600,
    },
  };
}

// 三个来源：内联脚本、双引号 data-fn-args、单引号 data-fn-args + rich_media 嵌套
const script = {
  loaderData: {
    thread: { page: { data: { creation_block: { creations: [creation('aaa111', 1)] } } } },
  },
};
const attrDouble = { creation_block: { creations: [creation('bbb222', 2)] } };
const attrSingle = { rich_media_layout_block: { media: [{ creation: creation('ccc333', 3) }] } };

// 装饰图：头像 + bot 图标，必须被过滤掉
const decorations = {
  creation_block: {
    creations: [
      { image: { image_ori_raw: { url: 'https://p3-flow-imagex-sign.byteimg.com/tos-cn-i/user-avatar/abc~tplv-a9rns2rl98-image_raw.png' } } },
      { image: { image_ori_raw: { url: 'https://p3-flow-imagex-sign.byteimg.com/ocean-cloud-tos/FileBizType.BIZ_BOT_ICON/xyz.png' } } },
    ],
  },
};

const esc = (value) => JSON.stringify(value).replace(/&/g, '&amp;').replace(/"/g, '&quot;');

const html = `<!doctype html>
<html lang="zh-CN">
<head>
<meta charset="utf-8" />
<title>fixture: image</title>
<script>
window._ROUTER_DATA = ${JSON.stringify(script)}
</script>
</head>
<body>
  <div data-fn-args="${esc(attrDouble)}"></div>
  <div data-fn-args='${JSON.stringify(attrSingle)}'></div>
  <div data-fn-args="${esc(decorations)}"></div>
</body>
</html>
`;

writeFileSync(new URL('./image.html', import.meta.url), html);
console.log('wrote image.html', html.length, 'bytes');
