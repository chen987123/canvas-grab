/**
 * CanvasGrab 桌面版 —— 本地小工具（编译成单文件 exe）
 *
 * 起一个只监听 127.0.0.1 的 HTTP 服务，界面是内联 HTML（ui.ts），
 * 关掉页面就自动退出，不留后台进程。
 *
 * 构建：
 *   bun build --compile --minify src/server.ts --outfile CanvasGrab.exe
 */
import os from 'node:os';
import path from 'node:path';
import fs from 'node:fs';
import { ShareService, normalizeShareUrl, splitLinks } from './share.ts';
import type { ResolvedImage, ResolvedVideo } from './share.ts';
import { UI_HTML } from './ui.ts';

const VERSION = '2.0.1';
const PREFERRED_PORT = 17650;

type Kind = 'video' | 'image';
type ItemStatus = 'queued' | 'saving' | 'done' | 'failed';

type JobItem = {
  id: string;
  name: string;
  status: ItemStatus;
  path?: string;
  error?: string;
};

type Job = {
  id: string;
  kind: Kind;
  dir: string;
  state: 'parsing' | 'downloading' | 'done' | 'failed';
  message?: string;
  items: JobItem[];
  warnings: string[];
  startedAt: number;
  finishedAt?: number;
};

const service = new ShareService();
let current: Job | null = null;

/** 运行日志：失败时落到 exe 同目录，方便排查（只记结果，不记链接里的参数）。 */
function logLine(text: string) {
  try {
    if (!process.execPath.toLowerCase().endsWith('.exe')) return;
    const file = path.join(path.dirname(process.execPath), '运行日志.txt');
    try {
      if (fs.statSync(file).size > 1024 * 1024) fs.writeFileSync(file, '', 'utf8');
    } catch {
      /* 文件还不存在 */
    }
    fs.appendFileSync(file, `${new Date().toISOString()} ${text}\n`, 'utf8');
  } catch {
    /* 目录不可写就忽略 */
  }
}

// 页面存活探测：界面开一条 SSE 长连接，关页面就断，比轮询更可靠（不受后台节流影响）
const liveClients = new Set<() => void>();
const startedAt = Date.now();
let everHadClient = false;
let noClientSince = 0;
const IDLE_EXIT_MS = 5000;
const NO_CLIENT_STARTUP_EXIT_MS = 60000;

function jobRunning() {
  return Boolean(current && (current.state === 'parsing' || current.state === 'downloading'));
}

function defaultDir() {
  const home = process.env.USERPROFILE || os.homedir();
  return path.join(home, 'Downloads', 'CanvasGrab');
}

function json(data: unknown, status = 200) {
  return new Response(JSON.stringify(data), {
    status,
    headers: { 'content-type': 'application/json; charset=utf-8' },
  });
}

async function pickFolder(): Promise<string> {
  const script = [
    'Add-Type -AssemblyName System.Windows.Forms | Out-Null',
    '$dialog = New-Object System.Windows.Forms.FolderBrowserDialog',
    '$dialog.Description = "选择保存位置"',
    'if ($dialog.ShowDialog() -eq "OK") { [Console]::Out.Write($dialog.SelectedPath) }',
  ].join('; ');
  const proc = Bun.spawnSync(['powershell', '-NoProfile', '-STA', '-Command', script], {
    stdout: 'pipe',
    stderr: 'pipe',
  });
  return proc.stdout.toString().trim();
}

async function runJob(links: string[], dir: string, kind: Kind) {
  const job: Job = {
    id: crypto.randomUUID(),
    kind,
    dir,
    state: 'parsing',
    items: [],
    warnings: [],
    startedAt: Date.now(),
  };
  current = job;
  const noun = kind === 'image' ? '张图片' : '个视频';
  logLine(`开始 kind=${kind} dir=${dir} links=${links.length}`);

  try {
    if (!dir) throw new Error('请先选择保存位置');
    fs.mkdirSync(dir, { recursive: true });

    const videos: ResolvedVideo[] = [];
    const images: ResolvedImage[] = [];
    const seen = new Set<string>();

    for (const link of links) {
      try {
        if (kind === 'video') {
          const parsed = await service.parse(normalizeShareUrl(link));
          job.warnings.push(...parsed.warnings);
          for (const video of parsed.videos) {
            if (seen.has(video.vid)) continue;
            seen.add(video.vid);
            videos.push(video);
          }
        } else {
          const parsed = await service.parseImages(normalizeShareUrl(link));
          job.warnings.push(...parsed.warnings);
          for (const image of parsed.images) {
            if (seen.has(image.url)) continue;
            seen.add(image.url);
            images.push(image);
          }
        }
      } catch (error) {
        const message = error instanceof Error ? error.message : String(error);
        job.warnings.push(`${link}：${message}`);
        logLine(`解析失败 ${link} :: ${message}`);
      }
    }

    // 合并后统一重编号，避免多条链接各从「1」开始
    videos.forEach((video, index) => {
      job.items.push({ id: video.id, name: `视频 ${index + 1}`, status: 'queued' });
    });
    images.forEach((image, index) => {
      job.items.push({ id: image.id, name: `图片 ${index + 1}`, status: 'queued' });
    });

    if (!job.items.length) throw new Error(job.warnings.join('；') || `没有找到可下载的${noun}`);
    job.state = 'downloading';

    for (const [index, item] of job.items.entries()) {
      item.status = 'saving';
      try {
        const saved =
          kind === 'video'
            ? await service.saveVideo(videos[index], dir)
            : await service.saveImage(images[index], dir);
        item.status = 'done';
        item.path = saved.path;
        logLine(`保存成功 ${saved.path}`);
      } catch (error) {
        item.status = 'failed';
        item.error = error instanceof Error ? error.message : String(error);
        logLine(`保存失败 :: ${item.error}`);
      }
    }
    job.state = 'done';
  } catch (error) {
    job.state = 'failed';
    job.message = error instanceof Error ? error.message : String(error);
    logLine(`任务失败 :: ${job.message}`);
    for (const item of job.items) {
      if (item.status === 'queued' || item.status === 'saving') {
        item.status = 'failed';
        item.error = job.message;
      }
    }
  } finally {
    job.finishedAt = Date.now();
  }
}

async function handler(request: Request) {
  const url = new URL(request.url);

  if (url.pathname === '/') {
    return new Response(UI_HTML, { headers: { 'content-type': 'text/html; charset=utf-8' } });
  }
  if (url.pathname === '/api/meta') return json({ version: VERSION, defaultDir: defaultDir() });
  if (url.pathname === '/api/pick-folder') return json({ dir: await pickFolder() });
  if (url.pathname === '/api/progress') return json({ job: current });

  if (url.pathname === '/api/live') {
    let close = () => {};
    const stream = new ReadableStream({
      start(controller) {
        const encoder = new TextEncoder();
        const send = (text: string) => {
          try {
            controller.enqueue(encoder.encode(text));
          } catch {
            /* 客户端已断开 */
          }
        };
        everHadClient = true;
        noClientSince = 0;
        send(': connected\n\n');
        const timer = setInterval(() => send(': ping\n\n'), 15000);
        close = () => {
          clearInterval(timer);
          liveClients.delete(close);
          try {
            controller.close();
          } catch {
            /* 已关闭 */
          }
        };
        liveClients.add(close);
      },
      cancel() {
        close();
      },
    });
    // 只靠流的 cancel 判定断开：Bun 在流式响应建立后就会触发 request.signal，
    // 用它会把刚连上的页面误判成已关闭。
    return new Response(stream, {
      headers: {
        'content-type': 'text/event-stream; charset=utf-8',
        'cache-control': 'no-store',
        connection: 'keep-alive',
      },
    });
  }

  if (url.pathname === '/api/open-folder' && request.method === 'POST') {
    const body = (await request.json().catch(() => ({}))) as { dir?: string };
    const dir = body.dir || defaultDir();
    if (fs.existsSync(dir)) Bun.spawn(['explorer.exe', dir], { stdio: ['ignore', 'ignore', 'ignore'] });
    return json({ ok: true });
  }

  if (url.pathname === '/api/start' && request.method === 'POST') {
    const body = (await request.json().catch(() => ({}))) as { text?: string; dir?: string; kind?: string };
    const kind: Kind = body.kind === 'image' ? 'image' : 'video';
    const links = splitLinks(body.text || '');
    if (!links.length) return json({ error: '请粘贴分享链接' }, 400);
    if (current && current.state !== 'done' && current.state !== 'failed') {
      return json({ error: '上一个任务还在进行中，请等它完成' }, 409);
    }
    const dir = path.resolve((body.dir || '').trim() || defaultDir());
    void runJob(links, dir, kind);
    return json({ started: true, links: links.length, dir, kind });
  }

  if (url.pathname === '/api/shutdown' && request.method === 'POST') {
    setTimeout(() => process.exit(0), 100);
    return json({ ok: true });
  }

  return new Response('not found', { status: 404 });
}

/** 没有控制台窗口时，出问题必须让用户看见——用 Windows 消息框兜底。 */
function showDialog(message: string, title = 'CanvasGrab') {
  try {
    Bun.spawn(
      [
        'powershell',
        '-NoProfile',
        '-WindowStyle',
        'Hidden',
        '-Command',
        "Add-Type -AssemblyName System.Windows.Forms; [System.Windows.Forms.MessageBox]::Show($env:DLG_MSG,$env:DLG_TITLE,'OK','Warning') | Out-Null",
      ],
      { env: { ...process.env, DLG_MSG: message, DLG_TITLE: title }, stdio: ['ignore', 'ignore', 'ignore'] },
    );
  } catch {
    /* 弹不出来就只能看日志 */
  }
}

function openBrowser(target: string) {
  if (process.env.CANVAS_GRAB_NO_OPEN === '1') return true;
  const attempts: Array<[string, string[]]> = [
    ['cmd', ['/c', 'start', '', target]],
    ['rundll32', ['url.dll,FileProtocolHandler', target]],
    ['explorer.exe', [target]],
  ];
  for (const [command, args] of attempts) {
    try {
      Bun.spawn([command, ...args], { stdio: ['ignore', 'ignore', 'ignore'] });
      logLine(`打开浏览器：${command}`);
      return true;
    } catch (error) {
      logLine(`打开浏览器失败 ${command}：${error instanceof Error ? error.message : String(error)}`);
    }
  }
  logLine('三种方式都没能打开浏览器');
  showDialog(
    `界面没能自动打开。\n\n请手动在浏览器地址栏输入：\n${target}\n\n若打不开，请检查安全软件是否拦截了本程序（日志见同目录「运行日志.txt」）。`,
  );
  return false;
}

/** 已有实例的状态：没响应算 none（可能是僵尸），能响应但空闲算 idle。 */
async function existingInstanceState(port: number): Promise<'none' | 'idle' | 'busy'> {
  try {
    const response = await fetch(`http://127.0.0.1:${port}/api/meta`, { signal: AbortSignal.timeout(600) });
    if (!response.ok) return 'none';
    const meta = (await response.json()) as { version?: string };
    if (!meta?.version) return 'none';
    try {
      const progress = await fetch(`http://127.0.0.1:${port}/api/progress`, { signal: AbortSignal.timeout(800) });
      const data = (await progress.json()) as { job?: { state?: string } };
      const state = data?.job?.state;
      return state === 'parsing' || state === 'downloading' ? 'busy' : 'idle';
    } catch {
      // 端口通但接口卡住，当僵尸处理
      return 'idle';
    }
  } catch {
    return 'none';
  }
}

/** 收掉同名的旧进程（不含自己），僵尸版也不会漏。 */
function killOtherInstances() {
  const image = `${path.basename(process.execPath, '.exe')}.exe`;
  try {
    const result = Bun.spawnSync(
      ['taskkill', '/F', '/T', '/FI', `IMAGENAME eq ${image}`, '/FI', `PID ne ${process.pid}`],
      { stdout: 'pipe', stderr: 'pipe' },
    );
    const text = `${result.stdout.toString()}${result.stderr.toString()}`.replace(/\s+/g, ' ').trim();
    // taskkill 的提示是本地编码（GBK），写进 UTF-8 日志会乱码，只记结果不记原文
    if (result.exitCode === 0) {
      logLine(text.includes('PID') ? '已关闭旧实例（含子进程）' : '已关闭旧实例');
      return;
    }
    logLine('没有需要清理的旧实例');
  } catch (error) {
    logLine(`taskkill 失败：${error instanceof Error ? error.message : String(error)}`);
  }
  try {
    Bun.spawnSync([
      'powershell',
      '-NoProfile',
      '-Command',
      `Get-Process -Name '${path.basename(process.execPath, '.exe')}' -ErrorAction SilentlyContinue | Where-Object { $_.Id -ne ${process.pid} } | Stop-Process -Force`,
    ]);
    logLine('已用备用方式清理旧实例');
  } catch (error) {
    logLine(`备用清理也失败：${error instanceof Error ? error.message : String(error)}`);
  }
}

async function main() {
  const state = await existingInstanceState(PREFERRED_PORT);
  if (state === 'busy') {
    // 正在下载就不打断，只把界面调出来
    logLine('已有实例正在下载，直接打开界面');
    openBrowser(`http://127.0.0.1:${PREFERRED_PORT}/`);
    process.exit(0);
  }
  logLine(state === 'idle' ? '检测到空闲旧实例，先关闭再启动' : '没有可用旧实例，检查端口占用');
  killOtherInstances();
  for (let wait = 0; wait < 10; wait += 1) {
    if ((await existingInstanceState(PREFERRED_PORT)) === 'none') break;
    await Bun.sleep(200);
  }

  let server: ReturnType<typeof Bun.serve> | null = null;
  for (let port = PREFERRED_PORT; port < PREFERRED_PORT + 10 && !server; port += 1) {
    try {
      server = Bun.serve({ hostname: '127.0.0.1', port, fetch: handler });
    } catch (error) {
      logLine(`端口 ${port} 绑定失败：${error instanceof Error ? error.message : String(error)}`);
      server = null;
    }
  }
  if (!server) {
    try {
      server = Bun.serve({ hostname: '127.0.0.1', port: 0, fetch: handler });
    } catch (error) {
      const message = error instanceof Error ? error.message : String(error);
      logLine(`随机端口也绑定失败：${message}`);
      showDialog(
        `程序无法启动：本地端口被占用或被安全软件拦截。\n\n错误：${message}\n\n日志：${path.join(path.dirname(process.execPath), '运行日志.txt')}`,
      );
      process.exit(1);
    }
  }

  const target = `http://127.0.0.1:${server.port}/`;
  console.log(`CanvasGrab v${VERSION}`);
  console.log(`界面地址：${target}`);
  logLine(`启动 v${VERSION} port=${server.port}`);

  // 没有控制台窗口时，界面找不到就靠这个文件
  try {
    if (process.execPath.toLowerCase().endsWith('.exe')) {
      fs.writeFileSync(path.join(path.dirname(process.execPath), '界面地址.txt'), `${target}\n`, 'utf8');
    }
  } catch {
    /* 目录不可写就跳过 */
  }

  // 没有任何页面连着就退出；下载进行中不退出，等它跑完再退
  setInterval(() => {
    if (jobRunning()) {
      noClientSince = 0;
      return;
    }
    if (liveClients.size > 0) {
      noClientSince = 0;
      return;
    }
    if (!everHadClient) {
      if (Date.now() - startedAt > NO_CLIENT_STARTUP_EXIT_MS) {
        logLine('60 秒内没有页面连上来，退出');
        process.exit(0);
      }
      return;
    }
    if (!noClientSince) {
      noClientSince = Date.now();
      return;
    }
    if (Date.now() - noClientSince > IDLE_EXIT_MS) {
      logLine('页面已关闭，退出');
      process.exit(0);
    }
  }, 1000);

  openBrowser(target);
}

main().catch((error) => {
  const message = error instanceof Error ? `${error.name}: ${error.message}` : String(error);
  logLine(`启动异常：${message}`);
  showDialog(
    `程序启动失败：\n${message}\n\n日志：${path.join(path.dirname(process.execPath), '运行日志.txt')}`,
  );
  process.exit(1);
});
