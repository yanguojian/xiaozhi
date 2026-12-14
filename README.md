# 小栀 · AI 数字人直播工作台

小栀是一套实验性的数字人直播系统。她可以自己讲故事，从虎牙房间读取新弹幕，用普通话语音回应，再接着讲刚才的故事。直播时，主播端采集独立的竖屏画面，工作台负责控场。

目前处于初步开发阶段，我的目标是让她跟真人直播一样

项目用 **Java 21 + Spring Boot** 编排故事、弹幕、语音和动作。文字生成、语音合成和数字人渲染分别运行。这个版本适合本地彩排、研究直播工作流和替换单个模型组件。

## 参考视频

以下是小栀在开发阶段生成的样片和本地联调录制。点视频名称可打开对应的 MP4 文件。

| 视频 | 时长 | 可以看到什么 |
| --- | --- | --- |
| [挥手问好 · WebRTC 实录](deploy-xiaozhi/xiaozhi-continuous-greeting-live.mp4) | 6.8 秒 | 小栀抬手、挥手、放下，动作中同步说欢迎语。 |
| [坐姿说话与实时口型](deploy-xiaozhi/xiaozhi-motion-talking.mp4) | 6.4 秒 | 说话时的嘴型、眨眼和轻微头部动作。 |
| [待机动作底片](deploy-xiaozhi/xiaozhi-wan22-idle-v2.mp4) | 3.4 秒 | Wan2.2 生成的竖屏坐姿和微表情，静音。 |
| [AI 回答测试弹幕](deploy-xiaozhi/huya-comment-dry-run.mp4) | 11.5 秒 | AI 根据模拟弹幕拟回复，再由小栀用语音和口型播报。 |

公开仓库需要随 README 一同包含上述四个 MP4 文件，保留相对路径。音色会随开发阶段的语音配置而变化。

## 目前能做什么

- **自动讲故事。** 工作台按篇轮换剧情提纲。每一段由 Qwen 生成口语稿，续写时参考上一段实际播出的内容。
- **弹幕插播。** 虎牙适配器读取配置房间网页中新出现的普通聊天。工作台对消息去重和限流，在播报间隙让小栀用语音回答，然后回到故事。
- **定时动作。** 默认约每 45 秒安排一次挥手或眨眼微笑。有待回复弹幕时顺延。
- **独立采集。** 浏览器采集页使用 WebRTC 显示竖屏画面和声音，可作为直播伴侣或 OBS 的窗口来源。故事、弹幕和操作按钮在另一个工作台页面。
- **本地测试。** 可以手动注入弹幕，验证故事、回复、动作和停止逻辑。彩排版以一个活动采集窗口为单位管理播放。

## 架构

```mermaid
flowchart LR
    Room["虎牙直播间"]

    subgraph Windows["Windows 工作站"]
        Chat["Node.js + Playwright<br/>读取网页聊天区"]
        Studio["Spring Boot 控场<br/>故事、弹幕、动作排播"]
        Voice["Kokoro 中文 TTS<br/>普通话 WAV"]
        Capture["浏览器竖屏采集页<br/>WebRTC 画面与声音"]
        Client["虎牙主播端或 OBS"]
    end

    subgraph Linux["Linux GPU 服务器"]
        Text["提词接口 + vLLM / Qwen<br/>续写故事及生成回复"]
        Media["LiveTalking + MuseTalk 1.5<br/>实时口型和音视频"]
        Assets["Wan2.2 预生成动作"]
        Turn["TURN 中继"]
    end

    Room -->|"新增弹幕"| Chat
    Chat -->|"消息正文"| Studio
    Studio <-->|"故事提纲或弹幕 / 台词"| Text
    Studio <-->|"台词 / WAV"| Voice
    Studio -->|"音频与动作命令"| Media
    Assets --> Media
    Media --> Turn
    Turn -->|"WebRTC，经 SSH 转发"| Capture
    Capture -->|"窗口与声音采集"| Client
    Client -->|"推流"| Room
```

| 组件 | 参考配置 |
| --- | --- |
| 文本生成 | Qwen 27B，使用 vLLM 提供 OpenAI 兼容的 Chat Completions 接口 |
| 中文语音 | Kokoro-82M-v1.1-zh。内置 `xiaozhi_soft` 是两个普通话女声预设的混合，可替换音色 |
| Windows 备用语音 | PowerShell 7 调用系统普通话女声。安装的音色由操作系统决定 |
| 实时口型 | MuseTalk 1.5，通过 LiveTalking 接收 WAV 并输出 WebRTC |
| 身体动作 | Wan2.2-TI2V-5B 离线生成视频，转换成 LiveTalking 动作帧和对应时长的静音轨 |
| 虎牙接入 | 读取网页聊天区的新增可见消息。客户端的推流、账号认证和开播权限由主播配置 |

## 目录与代码入口

```text
live-studio/
  pom.xml
  src/main/java/cn/xiaozhi/studio/
    domain/           # 场次聚合、故事游标、弹幕去重与顺序
    application/      # 播放、续写、弹幕接入和采集窗口心跳
    infrastructure/   # 模型、语音与媒体服务适配
    interfaces/       # 工作台、本机 HTTP 接口和 WebRTC 信令
  src/main/resources/
    stories.txt       # 一行一段，空行隔开不同故事
    static/           # 工作台和独立竖屏采集页
  tools/huya-chat/     # 网页弹幕适配器及消息解析测试
deploy-xiaozhi/
  runtime/
    studio_server.py              # 提词和故事生成接口
    kokoro_voice.py               # 本机普通话 WAV 服务
    prepare_studio_actions.sh      # 生成挥手、眨眼动作帧
  windows_preview_tunnel.py       # Windows 到服务器的 SSH 转发
```

核心流程从 [HostAgent](live-studio/src/main/java/cn/xiaozhi/studio/domain/HostAgent.java) 和 [HostService](live-studio/src/main/java/cn/xiaozhi/studio/application/HostService.java) 开始读。领域层决定先播什么和何时推进故事，应用层再调用媒体和模型。替换服务时，可以从 [HostPorts](live-studio/src/main/java/cn/xiaozhi/studio/application/HostPorts.java) 和 [StudioGateway](live-studio/src/main/java/cn/xiaozhi/studio/infrastructure/StudioGateway.java) 入手。

## 从代码开始

### 1. 先跑测试

要求 Java 21、Maven、Node.js 和 npm。以下命令在仓库根目录执行，单元测试可在未启动模型或直播间的情况下运行。

```powershell
mvn -f live-studio/pom.xml clean package

Push-Location live-studio/tools/huya-chat
npm ci
npm test
Pop-Location
```

Java 测试覆盖故事轮换、弹幕插播、停止后舍弃过期任务等控场规则。Node.js 测试覆盖聊天行正文提取和系统通知过滤。

### 2. 准备文本模型与数字人媒体服务

完整演示需要一套可用的 Linux GPU 环境、Java 工作站和直播平台账户。部署脚本里的路径和 GPU 分配来自原型环境，新机器应按自己的目录、运行时版本和显存改动。下面是现有工作台需要的接口与资源。

1. **vLLM / Qwen。** 准备可用的 Qwen 权重和 OpenAI 兼容接口。提词服务的 vLLM 模式默认访问服务器本机 `18014/v1/chat/completions`。将 `XIAOZHI_LLM_BACKEND` 设为 `vllm`，并用 `XIAOZHI_OLLAMA_MODEL` 对齐 vLLM 的服务名。后者是现有代码保留的变量名，在 vLLM 模式也会读取。
2. **提词服务。** 在服务器运行 `python3 deploy-xiaozhi/runtime/studio_server.py`。它默认监听 `127.0.0.1:18013`。`GET /api/info` 返回配置，`POST /api/story` 生成故事，`POST /api/reply` 生成弹幕回复。两个 POST 接口提交 `{"text":"…"}`，成功返回 `{"text":"…"}`。
3. **LiveTalking / MuseTalk。** 准备自己的获授权角色素材并生成 avatar。当前工作台发起会话时使用的 avatar ID 在 [StudioController](live-studio/src/main/java/cn/xiaozhi/studio/interfaces/StudioController.java) 配置。媒体服务需提供 `/offer`、`/humanaudio`、`/is_speaking`、`/interrupt_talk` 和 `/set_audiotype`。现有工作台从 `/motion.html` 里的 `const config = {...};` 读取浏览器 WebRTC 设置；更换媒体服务时可在适配层替换。
4. **动作。** 准备挥手和眨眼的竖屏短片。参考 `prepare_studio_actions.sh` 生成动作帧和与帧数对齐的静音轨。工作台通过 `XIAOZHI_ACTION_DIRECTORY` 指向媒体服务器的动作目录，子目录采用 `wave/`、`glance/`，各自包含 `frames/` 和 `silence.wav`。
5. **TURN 和转发。** 在服务器本机准备 TURN。工作站浏览器需要能访问 WebRTC 配置中的 TURN 地址。通过 SSH 转发时，浏览器配置指向本机的 TURN TCP 转发端口，媒体信令和提词接口也监听本机回环地址。

在工作站执行以下命令，把账号和域名换成自己的。

```powershell
ssh -N -o ExitOnForwardFailure=yes -o ServerAliveInterval=20 `
  -L 127.0.0.1:18010:127.0.0.1:18010 `
  -L 127.0.0.1:18013:127.0.0.1:18013 `
  -L 127.0.0.1:18016:127.0.0.1:18016 `
  your-user@server.example.com
```

### 3. 启动 Windows 本机语音

准备支持 PyTorch 的 Python 虚拟环境，安装 `kokoro`、`misaki[zh]` 和 PyTorch。将 Kokoro 中文权重、配置及 `zf_001.pt`、`zf_008.pt`、`zf_017.pt` 放进同一模型目录。预设音色文件放在模型目录的 `voices/` 下。

```powershell
python deploy-xiaozhi/runtime/kokoro_voice.py --model-dir 'C:/models/Kokoro-82M-v1.1-zh' --voice xiaozhi_soft
```

语音服务默认监听 `127.0.0.1:18022`，可通过 `/health` 确认当前音色。工作台也支持已安装的 Windows 普通话女声，使用对应的 PowerShell 7 路径和系统语音名配置即可。

### 4. 启动工作台，先做本地彩排

```powershell
$env:XIAOZHI_HUYA_ROOM = '12345678'
$env:XIAOZHI_ACTION_DIRECTORY = '/srv/xiaozhi/studio-actions'
java -jar live-studio/target/live-studio-0.1.0.jar
```

1. 在运行工作台的电脑打开 [http://127.0.0.1:18020/](http://127.0.0.1:18020/)。
2. 点击「打开采集窗口」和「连接小栀」，看到竖屏画面后回到工作台。
3. 点击「开始自动主持」。在故事播报期间提交一条测试弹幕，检查她是否在当前播报结束后回答，再续讲故事。
4. 在播报记录里检查动作是否按时触发。点击「停止播报」验证当前语音被打断，待办弹幕清空。

### 5. 接入自己的虎牙房间

在另一个 PowerShell 窗口启动适配器。房间号要和工作台的环境变量一致。适配器默认使用 Windows 标准路径下的 Chrome，也可以用 `XIAOZHI_CHROME` 指定可执行文件。

```powershell
Set-Location live-studio/tools/huya-chat
npm ci
npm start -- 12345678
```

工作台会显示房间号、网页聊天区连接状态和已接收条数。浏览器打开房间后，适配器只收新出现的聊天。虎牙主播端选择竖屏采集窗口和系统声音，新账号按平台流程开通直播权限。开播测试时，用观众设备确认画面和声音，再发一条弹幕并核对工作台播报记录。

## 常用配置

| 环境变量 | 用途 |
| --- | --- |
| `XIAOZHI_AGENT_PORT` | Spring Boot 端口，默认 `18020` |
| `XIAOZHI_STUDIO_URL` | 提词服务地址，默认 `http://127.0.0.1:18013` |
| `XIAOZHI_MEDIA_URL` | LiveTalking 地址，默认 `http://127.0.0.1:18010` |
| `XIAOZHI_KOKORO_URL` | Kokoro 地址，默认 `http://127.0.0.1:18022` |
| `XIAOZHI_WINDOWS_VOICE` | 已安装的 Windows 备用普通话语音名称 |
| `XIAOZHI_POWERSHELL` | Windows 备用语音使用的 PowerShell 7 可执行文件 |
| `XIAOZHI_HUYA_ROOM` | 自己的虎牙房间号 |
| `XIAOZHI_CHROME` | 虎牙适配器使用的 Chrome 可执行文件 |
| `XIAOZHI_STORY_FILE` | UTF-8 剧情提纲文件。每行一段，空行另起一篇 |
| `XIAOZHI_ACTION_DIRECTORY` | 媒体服务器上的绝对动作目录 |
| `XIAOZHI_ACTION_INTERVAL_SECONDS` | 定时动作间隔，默认 45 秒，应用层最短为 10 秒 |

## 已验证的范围

- WebRTC 本地采集已收到 576×1024 的画面和音频。
- 本地测试弹幕已验证「AI 讲故事 → 插播回复 → 恢复故事」，两种动作也完成了本地预览测试。
- 原型曾从真实虎牙房间读取一条测试弹幕并生成本地预览回复。工作台集成版本确认了网页聊天区在线。真实公播效果仍需在自己的账号、房间和分区验收。
- 当前排播进度在内存中，重启会从头开始。文字与语音生成以整段为单位，弹幕播放延迟受当前段落时长影响。
- 转发断线时，本地工作台和平台弹幕仍可能在线。先确认 18010、18013 和 18016 的 SSH 转发是否还在，再检查采集窗口。恢复连接后可以重新启动主持。
- 虎牙适配器依赖网页结构，适合作为原型入口。可在获得平台授权后替换为稳定的消息来源。

## 发布仓库前

建议从新目录按文件挑选可公开的源码和示例。当前开发工作区包含原型环境产物，有些运行手册和默认值带有实际部署信息。推送前把硬编码的房间号、服务器地址、账号名、绝对路径和任何 TURN 凭据换成示例值或环境变量。GitHub 公开仓库应只包含自己有权公开的代码与素材。

| 可选入仓库的内容 | 应留在本地或私有环境 |
| --- | --- |
| `live-studio/src/`、`pom.xml`、清理后的 README | `target/`、`node_modules/`、浏览器运行目录 |
| 虎牙适配器源码与依赖锁文件 | 服务器 IP、真实房间号、SSH 密钥、密码、推流码、浏览器会话数据 |
| 去除环境值后的部署脚本与示例配置 | 内部交接文档、运行日志、PID、测试回包和截图 |
| 有公开授权的最小示例素材 | 模型权重、私人录屏、参考音频及未经授权的头像、声音或动作资产 |

