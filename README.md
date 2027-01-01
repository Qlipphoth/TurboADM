# TurboADM — Android 原生多线程断点续传下载器

一个仿 ADM（Advanced Download Manager）核心架构设计的完整 Android 原生应用工程，采用 **Kotlin + Jetpack Compose (Material 3) + Room + OkHttp + Coroutines + Foreground Service** 构建。

## 核心特性

- **多线程分片加速**：支持 1–16 线程并发下载（自动通过 `HEAD` + `Range: bytes=0-0` 探测服务端能力，不支持分片时自动回退单流模式）。
- **真·断点续传与防损坏校验**：
  - 使用 `RandomAccessFile` 按精确字节偏移直接流式写入 `.part` 临时文件，下载数十 GB 大文件也不占内存。
  - 每个分片的进度持久化到 Room 数据库（`download_tasks` + `download_chunks`）。
  - 续传自动携带 `If-Range`（`ETag` / `Last-Modified`）防止远端文件变更导致拼接错位。
  - 下载完成后校验总字节数并原子重命名为最终文件，避免命名冲突。
- **失败自动重试与任务队列**：
  - 针对网络抖动及 HTTP `408/429/5xx` 自动指数退避重试（可配置重试次数）。
  - 支持同时下载任务并发上限、全部暂停 / 全部继续、仅 Wi-Fi 下载开关。
- **Android 14/15 合规前台服务**：
  - `DownloadForegroundService`（`foregroundServiceType="dataSync"`）实时在通知栏展示总网速、进度条与「全部暂停」快捷按钮，配合局部 `WakeLock` 防止锁屏断连，全部任务结束后自动停止服务。
- **ADM 风格分段进度条 UI**：
  - 卡片内置多段分片可视化进度条（`ChunkProgressBar`），点击任务可展开查看每个线程的实时进度、保存路径、ETag 等详情。
  - 支持从浏览器或其他 App 通过系统「分享」菜单直接发送链接到 TurboADM。

## 构建与运行

```bash
# 运行核心引擎单元测试（含 MockWebServer 端到端分片/断点续传/重试测试）
./gradlew testDebugUnitTest

# 编译 Debug APK
./gradlew assembleDebug
```

输出的 APK 路径：`app/build/outputs/apk/debug/app-debug.apk`。
也可直接使用 Android Studio 打开 `TurboADM` 目录进行真机或模拟器运行。
