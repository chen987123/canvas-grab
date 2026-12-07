/** 界面 HTML（内联，保证单文件 exe 无需外部资源） */
export const UI_HTML = `<!DOCTYPE html>
<html lang="zh-CN">
<head>
<meta charset="utf-8" />
<meta name="viewport" content="width=device-width, initial-scale=1" />
<title>CanvasGrab</title>
<style>
  :root { color-scheme: light; }
  * { box-sizing: border-box; }
  body { margin: 0; padding: 28px 20px 40px; font: 15px/1.6 "Microsoft YaHei", system-ui, sans-serif; background: #f6f7f9; color: #1f2329; }
  .wrap { max-width: 760px; margin: 0 auto; }
  h1 { margin: 0 0 4px; font-size: 20px; letter-spacing: .3px; }
  .sub { margin: 0 0 18px; color: #6b7280; font-size: 13px; }
  .tabs { display: flex; gap: 4px; border-bottom: 1px solid #e5e7eb; margin-bottom: 16px; }
  .tab { padding: 9px 18px; border: none; background: none; font: inherit; font-size: 14px; color: #6b7280; cursor: pointer; border-bottom: 2px solid transparent; margin-bottom: -1px; }
  .tab.on { color: #2563eb; border-bottom-color: #2563eb; font-weight: 600; }
  .card { background: #fff; border: 1px solid #e5e7eb; border-radius: 12px; padding: 16px; margin-bottom: 14px; }
  label { display: block; font-size: 13px; color: #4b5563; margin-bottom: 6px; }
  textarea { width: 100%; min-height: 104px; resize: vertical; padding: 10px 12px; border: 1px solid #d1d5db; border-radius: 8px; font: inherit; font-size: 13px; outline: none; }
  textarea:focus, input:focus { border-color: #2563eb; box-shadow: 0 0 0 3px rgba(37,99,235,.12); }
  .row { display: flex; gap: 8px; align-items: center; }
  input[type=text] { flex: 1; padding: 9px 12px; border: 1px solid #d1d5db; border-radius: 8px; font: inherit; font-size: 13px; outline: none; background: #fff; }
  button { padding: 9px 16px; border: 1px solid #d1d5db; background: #fff; border-radius: 8px; font: inherit; font-size: 13px; cursor: pointer; white-space: nowrap; }
  button:hover:not(:disabled) { background: #f3f4f6; }
  button:disabled { opacity: .55; cursor: not-allowed; }
  button.primary { background: #2563eb; border-color: #2563eb; color: #fff; }
  button.primary:hover:not(:disabled) { background: #1d4ed8; }
  .actions { display: flex; gap: 10px; align-items: center; margin-top: 14px; }
  .hint { color: #6b7280; font-size: 12px; }
  #status { margin-top: 16px; }
  .job-head { display: flex; justify-content: space-between; align-items: baseline; margin-bottom: 10px; font-size: 13px; color: #4b5563; gap: 12px; }
  .item { display: flex; gap: 10px; align-items: flex-start; padding: 9px 0; border-top: 1px dashed #eef0f3; font-size: 13px; }
  .item:first-of-type { border-top: none; }
  .dot { width: 8px; height: 8px; border-radius: 50%; margin-top: 7px; flex: none; background: #d1d5db; }
  .dot.saving { background: #2563eb; animation: pulse 1s infinite; }
  .dot.done { background: #16a34a; }
  .dot.failed { background: #dc2626; }
  @keyframes pulse { 0%,100% { opacity: 1 } 50% { opacity: .35 } }
  .item .name { flex: 1; word-break: break-all; }
  .item .path { color: #6b7280; font-size: 12px; word-break: break-all; }
  .item .err { color: #dc2626; font-size: 12px; word-break: break-all; }
  .warn { margin-top: 12px; padding: 10px 12px; background: #fffbeb; border: 1px solid #fde68a; border-radius: 8px; font-size: 12px; color: #92400e; white-space: pre-wrap; }
  .error { margin-top: 12px; padding: 10px 12px; background: #fef2f2; border: 1px solid #fecaca; border-radius: 8px; font-size: 13px; color: #b91c1c; white-space: pre-wrap; }
  .footer { margin-top: 18px; color: #9ca3af; font-size: 12px; }

  /* 首次启动的合规声明 */
  #legal { position: fixed; inset: 0; background: rgba(15,17,21,.55); display: flex; align-items: center; justify-content: center; padding: 20px; z-index: 50; }
  #legal[hidden] { display: none; }
  .sheet { background: #fff; border-radius: 14px; width: 100%; max-width: 720px; max-height: 92vh; display: flex; flex-direction: column; overflow: hidden; box-shadow: 0 20px 60px rgba(0,0,0,.25); }
  .sheet-head { padding: 18px 20px 10px; border-bottom: 1px solid #eef0f3; }
  .sheet-head h2 { margin: 0 0 4px; font-size: 17px; }
  .sheet-head p { margin: 0; font-size: 12px; color: #6b7280; }
  .sheet-body { padding: 4px 20px 8px; overflow-y: auto; font-size: 13px; line-height: 1.75; }
  .sheet-body h3 { font-size: 13px; margin: 16px 0 6px; }
  .sheet-body p { margin: 0 0 8px; }
  .sheet-body blockquote { margin: 0 0 8px; padding: 9px 12px; background: #f3f4f6; border-left: 3px solid #2563eb; border-radius: 6px; font-size: 12px; color: #4b5563; line-height: 1.7; }
  .sheet-body ul { margin: 0 0 8px; padding-left: 20px; }
  .sheet-body li { margin-bottom: 4px; }
  .sheet-body .fine { color: #9ca3af; font-size: 11px; }
  .sheet-foot { padding: 12px 20px 16px; border-top: 1px solid #eef0f3; }
  .agree { display: flex; align-items: center; gap: 8px; font-size: 13px; margin-bottom: 10px; }
  .agree input { width: 16px; height: 16px; }
  .sheet-foot .row { justify-content: space-between; }
</style>
</head>
<body>
<div class="wrap">
  <h1>CanvasGrab</h1>
  <p class="sub">粘贴分享链接，直接下载 CDN 上的原始文件。一个链接里有多个作品会全部列出，多条链接可以一起贴。</p>

  <div class="tabs">
    <button class="tab on" data-kind="video">视频下载</button>
    <button class="tab" data-kind="image">图片下载</button>
  </div>

  <div class="card">
    <label for="links" id="links-label">分享链接（可一次贴多条，每行一条）</label>
    <textarea id="links" placeholder="https://www.doubao.com/thread/xxxxxxxx"></textarea>
    <div class="actions">
      <button id="start" class="primary">开始下载</button>
      <span class="hint" id="mode-hint">链接来自作品页「分享 → 复制链接」</span>
    </div>
  </div>

  <div class="card">
    <label for="dir">保存位置</label>
    <div class="row">
      <input id="dir" type="text" placeholder="默认：下载\\CanvasGrab" />
      <button id="pick">选择文件夹</button>
      <button id="open">打开</button>
    </div>
  </div>

  <div class="card" id="status" hidden></div>

  <p class="footer">不需要登录。只用于处理你自己创作或已获授权的内容。
    <button id="quit" style="margin-left:8px;padding:4px 10px;font-size:12px;">退出程序</button>
  </p>
</div>

<div id="legal" hidden>
  <div class="sheet">
    <div class="sheet-head">
      <h2>使用前须知</h2>
      <p>第一次打开需要确认下面几段内容，同意后不再弹出。</p>
    </div>
    <div class="sheet-body">
      <h3>一、本工具做什么</h3>
      <p>解析你粘贴的分享链接，把里面已经公开的图片、视频保存到本机。不需要登录，不读取你的账号，也不把内容上传到任何第三方服务器。</p>
      <p>文件是从原平台的 CDN 直接取的，所以拿到的通常是不带平台叠加水印的原始版本。</p>

      <h3>二、关于「AI 生成」标识</h3>
      <p>水印这件事，法规写得很具体（《人工智能生成合成内容标识办法》，2025 年 9 月 1 日施行）：</p>
      <blockquote>第九条　用户申请服务提供者提供没有添加显式标识的生成合成内容的，服务提供者可以在通过用户协议明确用户的标识义务和使用责任后，提供不含显式标识的生成合成内容，并依法留存提供对象信息等相关日志不少于六个月。</blockquote>
      <blockquote>第十条　用户使用网络信息内容传播服务发布生成合成内容的，应当主动声明并使用服务提供者提供的标识功能进行标识。任何组织和个人不得恶意删除、篡改、伪造、隐匿本办法规定的生成合成内容标识，不得为他人实施上述恶意行为提供工具或者服务，不得通过不正当标识手段损害他人合法权益。</blockquote>
      <p>豆老师官方的说明也是这个口径（摘自其「AI 生成水印设置」页面）：</p>
      <blockquote>经过你的申请，平台可以向用户提供未添加显式标识的 AI 生成合成内容。如你后续使用网络信息内容传播服务发布 AI 生成合成内容，请注意，你还需主动声明并使用传播平台提供的标识功能进行标识。你理解并承诺，如你未按照法律法规要求在 AI 生成合成内容上添加显式标识，导致公众混淆或者误认，因此所发生的后果和责任均由你自行承担。</blockquote>
      <p>换成一句话：拿掉水印这个动作，豆老师自己就提供了开关；但标识义务没有消失，它从平台转到了你身上。你把这个文件发到任何公开渠道时，需要自己声明它是 AI 生成的。</p>

      <h3>三、你承诺</h3>
      <ul>
        <li>只处理你自己账号下生成的内容，或已取得权利人授权的内容；</li>
        <li>不把结果用于搬运、洗稿、冒充真人创作，或规避平台查重；</li>
        <li>再发布时自行履行第二部分说的标识义务；</li>
        <li>不把本工具用于商业用途。</li>
      </ul>

      <h3>四、免责</h3>
      <p>本工具按「现状」提供，不附带任何明示或默示担保。因使用本工具产生的一切后果，由使用者自行承担。</p>
      <p>本项目为个人开源项目，与平台及其运营方、关联公司没有任何隶属、合作或授权关系。若权利人认为本项目侵权，可通过项目主页的 Issue 联系，核实后立即处理。</p>

      <p class="fine">法条原文来自国家互联网信息办公室 2025 年 3 月 14 日发布的《人工智能生成合成内容标识办法》；引用的平台说明为公开页面文字，此处仅作事实转述。</p>
    </div>
    <div class="sheet-foot">
      <label class="agree"><input type="checkbox" id="legal-ok" /> 我已阅读并同意上述内容</label>
      <div class="row">
        <button id="legal-no">不同意</button>
        <button id="legal-yes" class="primary" disabled>同意并继续</button>
      </div>
    </div>
  </div>
</div>

<script>
const $ = (id) => document.getElementById(id);
const LEGAL_KEY = 'canvasgrab.legal.v1';
let polling = null;
let kind = 'video';

function el(tag, cls, text) {
  const node = document.createElement(tag);
  if (cls) node.className = cls;
  if (text) node.textContent = text;
  return node;
}

async function api(path, body) {
  const init = body === undefined ? {} : { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify(body) };
  let response;
  try {
    response = await fetch(path, init);
  } catch (error) {
    throw new Error('连不上本地程序，它可能已经退出了。重新双击 exe 即可（同目录的「运行日志.txt」里有失败原因）。');
  }
  const data = await response.json().catch(() => ({}));
  if (!response.ok) throw new Error(data.error || ('HTTP ' + response.status));
  return data;
}

function render(job) {
  const box = $('status');
  if (!job) { box.hidden = true; return; }
  box.hidden = false;
  box.replaceChildren();

  const noun = job.kind === 'image' ? '张图片' : '个视频';
  const head = el('div', 'job-head');
  const stateText = { parsing: '正在解析…', downloading: '正在下载…', done: '已完成', failed: '失败' }[job.state] || job.state;
  head.appendChild(el('span', '', stateText + '　共 ' + job.items.length + ' ' + noun));
  head.appendChild(el('span', '', job.dir));
  box.appendChild(head);

  job.items.forEach(function (item, index) {
    const row = el('div', 'item');
    row.appendChild(el('span', 'dot ' + item.status));
    const main = el('div', 'name');
    const label = (item.status === 'done' ? '[完成] ' : item.status === 'failed' ? '[失败] ' : item.status === 'saving' ? '[下载中] ' : '[等待] ') + (index + 1) + '. ' + item.name;
    main.appendChild(el('div', '', label));
    if (item.path) main.appendChild(el('div', 'path', item.path));
    if (item.error) main.appendChild(el('div', 'err', item.error));
    row.appendChild(main);
    box.appendChild(row);
  });

  if (job.warnings && job.warnings.length) {
    box.appendChild(el('div', 'warn', job.warnings.join('\\n')));
  }
  if (job.message) box.appendChild(el('div', 'error', job.message));
}

function stopPolling() { if (polling) { clearInterval(polling); polling = null; } }

function startPolling() {
  stopPolling();
  polling = setInterval(async function () {
    try {
      const data = await api('/api/progress');
      render(data.job);
      if (!data.job || data.job.state === 'done' || data.job.state === 'failed') {
        stopPolling();
        $('start').disabled = false;
        $('start').textContent = '开始下载';
      }
    } catch { /* 忽略单次失败 */ }
  }, 600);
}

// ---- 合规声明 ----
function showLegal() {
  $('legal').hidden = false;
  $('legal-ok').onchange = function () { $('legal-yes').disabled = !$('legal-ok').checked; };
  $('legal-yes').onclick = function () {
    try { localStorage.setItem(LEGAL_KEY, '1'); } catch { /* 隐私模式下存不了，本次仍然放行 */ }
    $('legal').hidden = true;
  };
  $('legal-no').onclick = function () {
    $('legal').hidden = true;
    document.body.innerHTML = '<div style="padding:56px;text-align:center;color:#6b7280">已退出。关闭这个页面即可。</div>';
    void api('/api/shutdown', {});
  };
}

// ---- tab ----
document.querySelectorAll('.tab').forEach(function (node) {
  node.addEventListener('click', function () {
    document.querySelectorAll('.tab').forEach(function (other) { other.classList.remove('on'); });
    node.classList.add('on');
    kind = node.getAttribute('data-kind');
    $('links-label').textContent = kind === 'image'
      ? '分享链接（可一次贴多条，每行一条，支持一条链接里多张图）'
      : '分享链接（可一次贴多条，每行一条）';
    $('links').placeholder = 'https://www.doubao.com/thread/xxxxxxxx';
  });
});

$('pick').addEventListener('click', async function () {
  try {
    const data = await api('/api/pick-folder');
    if (data.dir) $('dir').value = data.dir;
  } catch (error) { alert(error.message); }
});

$('open').addEventListener('click', function () { void api('/api/open-folder', { dir: $('dir').value }); });

$('quit').addEventListener('click', async function () {
  if (!confirm('退出后界面会失效，确定关闭吗？')) return;
  try { await api('/api/shutdown', {}); } catch { /* 进程已退出 */ }
  document.body.innerHTML = '<div style="padding:48px;text-align:center;color:#6b7280">已退出，可以关闭这个页面了。</div>';
});

$('start').addEventListener('click', async function () {
  const text = $('links').value.trim();
  if (!text) { alert('请先粘贴分享链接'); return; }
  $('start').disabled = true;
  $('start').textContent = '下载中…';
  try {
    await api('/api/start', { text: text, dir: $('dir').value.trim(), kind: kind });
    startPolling();
  } catch (error) {
    alert(error.message);
    $('start').disabled = false;
    $('start').textContent = '开始下载';
  }
});

(async function init() {
  let agreed = false;
  try { agreed = localStorage.getItem(LEGAL_KEY) === '1'; } catch { agreed = false; }
  if (!agreed) showLegal();

  // 长连接：页面关掉即断开，服务端据此自动退出
  const live = new EventSource('/api/live');
  let failures = 0;
  live.onerror = function () {
    failures += 1;
    if (live.readyState === EventSource.CLOSED && failures > 2) {
      document.body.innerHTML = '<div style="padding:48px;text-align:center;color:#6b7280">程序已退出。重新双击 exe 即可再次打开。</div>';
    }
  };

  try {
    const meta = await api('/api/meta');
    $('dir').value = meta.defaultDir;
  } catch { /* 忽略 */ }
  const data = await api('/api/progress').catch(() => ({ job: null }));
  if (data.job) {
    render(data.job);
    if (data.job.state === 'parsing' || data.job.state === 'downloading') {
      $('start').disabled = true;
      $('start').textContent = '下载中…';
      startPolling();
    }
  }
})();
</script>
</body>
</html>`;
