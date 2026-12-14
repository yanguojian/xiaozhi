# 小栀直播工作台

Spring Boot 编排故事和弹幕。模型仍由现有提词台提供，音视频仍由 LiveTalking 和 TURN 提供。工作台只监听 Windows 本机。

## 启动与彩排

需要 Java 21、Maven，以及当前 Windows 中继提供的 18010 和 18013 端口。

```powershell
mvn clean package
java -jar target/live-studio-0.1.0.jar
```

打开 [工作台](http://127.0.0.1:18020/)，再打开「采集窗口」并连接小栀。用工作台启动自动主持。可以在故事播报期间提交测试弹幕，在播报记录检查先讲故事、插播一条回复、然后续讲。停止时当前播报会被打断，未播放弹幕会被清空。

采集页提供独立竖屏视频和 AI 标识。采集时可以只选该窗口。它通过 WebRTC 接收媒体，项目中的 Java 服务负责信令和播报指令。

Windows 工作台默认通过 PowerShell 7 使用本机的 Microsoft Yaoyao 普通话女声，并按句式调整语速和音高。可用 `XIAOZHI_POWERSHELL` 指定 PowerShell 7 可执行文件，用 `XIAOZHI_WINDOWS_VOICE` 更换已安装语音，或将后者传空值以使用已有语音服务。

本机 Kokoro 语音服务在线时，工作台优先使用它。当前的 `xiaozhi_soft` 将两个普通话女声预设混合，语调偏轻柔。可在项目上级目录运行以下命令启动语音服务。

```powershell
deploy-xiaozhi/voice-env/Scripts/python.exe deploy-xiaozhi/runtime/kokoro_voice.py --model-dir deploy-xiaozhi/voice-model --voice xiaozhi_soft
```

## DDD 代码导航

| 层 | 位置 | 职责 |
| --- | --- | --- |
| 领域层 | `domain/HostAgent.java` | 场次聚合、听众消息去重、过期清理、故事和回复优先级、故事断点 |
| 应用层 | `application/HostService.java` | 用领域决策驱动合成与播放，管理预览心跳、停止和失败状态 |
| 应用端口 | `application/HostPorts.java` | 定义提词、合成、播放、播放状态和打断 |
| 基础设施层 | `infrastructure/StudioGateway.java` | 将应用端口映射到现有模型和媒体服务 |
| 接口层 | `interfaces/StudioController.java` | 校验请求，提供本机控制台、弹幕入口和预览信令 |

彩排版使用一个内存场次，故事、队列和播报记录的运行进度在重启后重置。样例故事位于 `src/main/resources/stories.txt`。每个非空行作为一个段落，部署后可通过 `XIAOZHI_STORY_FILE` 指定另一份 UTF-8 故事文件。

## 弹幕接入

工作台和经授权的本机弹幕适配器均可提交统一命令。消息 ID 用于去重，同一内容也会去重。

```http
POST /api/comments
Content-Type: application/json

{"id":"local-demo-1","text":"小熊后来去哪里了？"}
```

虎牙房间默认配置为 `12345678`。工作台的虎牙状态会显示网页聊天区连接和录入数量。适配器读取网页上新增的普通聊天行，本地提交消息正文。平台改版时需要重新检查网页结构。

在 `tools/huya-chat` 中运行 `npm ci`，再运行 `npm start -- 12345678`。更换房间时，工作台和适配器应同时使用新的房间号。工作台通过 `XIAOZHI_HUYA_ROOM` 配置房间。

故事文件提供分段提纲，一行是一段，空行另起一篇。工作台在播放每段前通过提词服务的 `/api/story` 生成口语稿，并把同篇实际播出的上一段送入下一次生成。换篇会开启新的上下文。弹幕走独立的回复接口。

默认约每 45 秒安排一次短动作，在当前播报结束并且没有待回复弹幕时触发。工作台的播报记录会显示挥手和眨眼微笑。间隔可用 `XIAOZHI_ACTION_INTERVAL_SECONDS` 调整。部署新的媒体服务器时，在该服务器的 `deploy-xiaozhi` 目录运行 `bash runtime/prepare_studio_actions.sh` 生成动作素材。
