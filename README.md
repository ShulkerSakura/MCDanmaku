# MCDanmaku

MCDanmaku 是一个适用于 Minecraft `26.2-snapshot-7+` 的 Fabric 客户端模组，用于将指定 Bilibili 直播间的实时弹幕显示到游戏聊天栏中。

## 功能

- 将 Bilibili 直播间实时弹幕显示到 Minecraft 聊天栏
- 支持设置直播间 ID
- 支持启动、停止弹幕连接
- 支持查看当前弹幕客户端状态
- 支持 Bilibili 登录，用于获取更完整的弹幕用户昵称信息
- 登录使用本地临时 HTTP 页面显示二维码，避免直接打开 Bilibili 登录链接导致浏览器拉起移动端下载页
- 支持通过 JVM 参数开启调试日志

## 环境要求

- Fabric Loader `>=0.19.2`
- Fabric API `>=0.149.1+26.2`

## 构建

```bash
./gradlew build
```

## 使用方法

### 登录 Bilibili

```text
/danmaku login
```

登录流程：

1. 模组请求 Bilibili 二维码登录信息；
2. 本机启动临时 HTTP 服务；
3. 聊天栏显示一个 `http://127.0.0.1:<端口>/` 链接；
4. 点击链接或手动复制到浏览器打开；
5. 使用手机 Bilibili App 扫描页面中的二维码；
6. 在手机上确认登录；
7. 登录成功后，Cookie 会保存到本地配置目录。

### 查看登录状态

```text
/danmaku loginstatus
```

### 退出 Bilibili 登录

```text
/danmaku logout
```

退出后会删除本地保存的 Bilibili 登录信息。

### 设置直播间

```text
/danmaku set <直播间ID>
```

示例：

```text
/danmaku set 13308358
```

如果弹幕客户端已经启动，新的直播间 ID 不会立即生效，需要先停止再重新启动。

### 开始接收弹幕

```text
/danmaku start
```

启动后，来自当前设置直播间的弹幕会显示到游戏聊天栏。

### 停止接收弹幕

```text
/danmaku stop
```

停止后，当前 WebSocket 连接会关闭，旧连接残留消息会被丢弃。

### 查看状态

```text
/danmaku status
```

显示当前弹幕客户端运行状态和直播间 ID。

## 调试日志

默认情况下，详细弹幕解析、认证响应和统计信息不会输出。

如需启用调试日志，启动 Minecraft 时添加 JVM 参数：

```text
-Dmcdanmaku.debug=true
```

## 本地数据

运行时数据位于 Minecraft 配置目录下的 `mcdanmaku` 子目录，例如开发环境中通常是：

```text
run/config/mcdanmaku/
```

其中可能包含 Bilibili 登录 Cookie 等敏感信息，请不要提交到 Git 仓库。

## 注意事项

- Bilibili 直播弹幕接口和登录流程可能会随官方改动而失效；
- 登录信息仅用于请求 Bilibili 弹幕和用户相关数据；
- 不要公开分享 `bilibili-auth.properties` 或任何包含 Cookie 的文件；
- 如果直播间未开播或 Bilibili WebSocket 节点异常，可能无法收到弹幕。

## 开发命令

```bash
./gradlew build
./gradlew runClient
```

## License

CC0-1.0
