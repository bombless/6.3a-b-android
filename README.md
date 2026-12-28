# b-android

这是 B Browser 的 Android 客户端，使用 Kotlin 和 Jetpack Compose。服务端负责 Chromium、网页脚本、Cookie 和登录状态，Android 只接收页面帧并转发触摸和键盘输入。

默认显示 JPEG。在连接设置中打开「HTML + CSS（实验）」并点击连接，可以改用禁用 JavaScript、文件访问和网络加载的 WebView 显示快照。底部状态栏显示实际格式。服务端遇到不支持的内容会回退到 JPEG。两种模式共用触控和输入转发，缩放仍以远端桌面视口为准。

在 Android Studio 中打开本目录，等待 Gradle 同步后运行 `app`。启动后填写服务端 HTTPS 地址、访问令牌和 Profile。开发时可以使用 HTTP 地址，发布到生产环境应只使用 HTTPS，并关闭不必要的明文流量许可。

```bash
gradle :app:assembleRelease --no-daemon
```

APK 位于 `app/build/outputs/apk/release/app-release.apk`。当前预览包使用 Android debug keystore 签名，方便直接安装验证。正式发布前应替换为组织自己的签名配置。GitHub Actions 会在 `v*` tag 下自动生成并上传 APK。
