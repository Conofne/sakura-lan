# SakuraFrp 好友联机

首版目标：Windows，Minecraft Java 版 **26.3 + Fabric Loader 0.20.1**。仅房主安装，不依赖 Fabric API。好友用相同的游戏版本直接连接；如果世界还有其他要求玩家安装的模组，好友仍需安装那些模组。

## 安装与使用

1. 把 `sakura-lan-fabric-26.3-0.1.0.jar` 放入游戏实例的 `mods`，先移除旧版 Sakura LAN JAR。不需要另外安装 frpc。
2. 进入单人存档，在暂停菜单点击「SakuraFrp 好友联机」。未开放局域网也能打开页面、登录账号和查看隧道。首次登录使用 SakuraFrp 网页控制台提供的访问密钥。
3. 需要联机时，返回暂停菜单，在「世界选项」启用局域网。再进入 SakuraFrp 页面，创建 TCP 隧道，或选择已存在、指向 `127.0.0.1` 和本次端口的 TCP 隧道。
4. 点击「启动选中隧道」。Mod 会按需下载并后台运行官方 frpc。显示上线后复制地址，在好友的「多人游戏 → 直接连接」中粘贴。请只向信任的好友分享，不要用于公开服务器。
5. 点击「停止隧道」、退出存档、关闭局域网或正常退出游戏会停止本 Mod 启动的 frpc；不会删除服务端的隧道配置。想复用已有隧道时，可以在世界选项中选用相同的 LAN 端口，或者先在 SakuraFrp 网页修改原隧道。

Mod 从 SakuraFrp 的官方目录读取适合当前系统和架构的下载项，按官方公布的文件大小和 MD5 校验。通过校验的客户端会缓存在 `config/sakura-lan/bin/`，后续启动优先复用。旧版手动放置的 `config/sakura-lan/frpc.exe` 不再使用，可以自行删除。

访问密钥明文保存在当前游戏实例的 `config/sakura-lan/access-key.txt`，不随存档切换；重启游戏自动登录，点击「退出账号」会删除此文件。请勿把该文件随整合包或游戏目录分享。若启动配置用到了访问密钥，Mod 仍仅通过 frpc 子进程的环境传入，不写进临时配置、命令行或日志。临时配置会在子进程退出后删除。已有隧道不会被自动修改；已在其他客户端运行的隧道必须先在该客户端停止。

## 构建

使用 JDK 25，在项目目录运行 `.\gradlew.bat build`。成品在 `build/libs/`。运行 `.\gradlew.bat runClient` 可启动开发客户端。

SakuraFrp 接入依赖 [官方 API v4 规范](https://github.com/natfrp/api) 和 [官方 frpc 文档](https://doc.natfrp.com/frpc/usage.html)。游戏无关的 API、隧道进程和会话逻辑位于 `frp`；Minecraft 界面和生命周期适配位于 `client` 与 `mixin`。
