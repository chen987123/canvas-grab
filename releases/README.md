# releases

构建产物不放版本库，走 [GitHub Releases](https://github.com/chen987123/canvas-grab/releases)：

- `CanvasGrab-1.2.0.apk` — 安卓
- `CanvasGrab-2.0.0-win-x64.exe` — Windows

原因：exe 有 110 MB，超过 GitHub 单文件 100 MB 的硬限制；APK 每次构建都变，塞进 git 历史只会让仓库越来越胖。

自己构建的话看仓库根 README 的「构建」一节，产物直接丢这个目录即可（`.gitignore` 已经把这里的 `*.apk` / `*.exe` 排除了）。
