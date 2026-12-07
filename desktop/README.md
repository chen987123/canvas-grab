# CanvasGrab · Windows

把豆老师分享链接里的图片、视频存成本地原始文件。

单文件 exe：双击启动一个只监听 `127.0.0.1` 的本地服务，自动打开浏览器界面。关掉页面 5 秒后进程自己退出，不留后台。

- TypeScript，零运行时依赖
- 用 Bun 编译成单文件 exe（约 110 MB，其中绝大部分是 Bun 自带的运行时）
- 界面是内联 HTML（`ui.ts`），不需要外部资源文件

## 跑起来

```bash
bun run src/server.ts        # 开发模式
```

想让它别自动开浏览器（调试时有用）：

```bash
CANVAS_GRAB_NO_OPEN=1 bun run src/server.ts
```

## 打包

```bash
bun build --compile --minify src/server.ts --outfile dist/CanvasGrab.exe
```

## 结构

```
src/
├── share.ts    协议层：解析、解密、下载。不依赖 Bun 专有 API
├── server.ts   Bun.serve、生命周期、端口占用、旧实例清理
└── ui.ts       界面 HTML（模板字符串，无外部依赖）
```

`share.ts` 只用了 `fetch` 和 `node:crypto`，所以在 Node 18+ 里也能直接跑——`test/live.mjs` 就是这么用的，方便不装 Bun 时调试协议。

## 生命周期

exe 是「用完就走」的模型，不是常驻服务：

1. 启动时先探 `127.0.0.1:17650`。已有实例正在下载 → 只把界面调出来，不打断它；已有实例空闲或是僵尸 → `taskkill` 收掉再启动。
2. 端口被占就从 17650 往上试 10 个，再不行让系统随机分配。
3. 界面通过 SSE（`/api/live`）维持一条长连接。页面关掉 → 连接断 → 5 秒后退出。
4. 下载进行中不退出，等跑完再退。
5. 60 秒内没有任何页面连上来（比如浏览器没起来）也退出。

## 接口

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/` | 界面 |
| GET | `/api/meta` | 版本号 + 默认目录 |
| GET | `/api/progress` | 当前任务状态 |
| GET | `/api/live` | SSE 长连接，用于存活探测 |
| GET | `/api/pick-folder` | 弹系统文件夹选择框（走 PowerShell） |
| POST | `/api/start` | `{ text, dir, kind }`，`kind` 为 `video` / `image` |
| POST | `/api/open-folder` | 在资源管理器里打开目录 |
| POST | `/api/shutdown` | 退出进程 |

## 测试

```bash
node --experimental-strip-types test/parse.test.ts
```

离线夹具在 `test/fixtures/`，不发网络请求。真实回归见仓库根 README 的「测试」一节。

## Windows 相关

- 文件夹选择框、消息框、进程清理都走 PowerShell，所以首次运行可能被安全软件拦一下；
- 日志写到 exe 同目录的 `运行日志.txt`（超过 1 MB 自动清空），界面地址写到 `界面地址.txt`；
- 没有控制台窗口时，启动失败会弹 Windows 消息框，不会静默退出。
