package cn.xiaozhi.studio.application;

import cn.xiaozhi.studio.domain.HostAgent;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Arrays;
import java.util.ArrayDeque;
import java.util.List;
import org.springframework.core.io.ClassPathResource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/** 编排故事、弹幕和播报。只有调度线程合成语音，HTTP 请求只提交命令。 */
@Service
public class HostService {
    private final HostPorts ports;
    private final HostAgent agent;
    private final ArrayDeque<Event> history = new ArrayDeque<>();
    private String session;
    private Instant lease = Instant.EPOCH;
    private HostAgent.Work playing;
    private Instant submitted;
    private boolean heardSpeaking;
    private String context = "电竞椅旁的小熊";
    private String spokenStory = "";
    private String playingText;
    private String status = "待机";
    private final long actionInterval;
    private Instant nextAction = Instant.MAX;
    private Instant actionEnds = Instant.EPOCH;
    private int actionIndex;
    // 动作编号和长度对应媒体服务收到的静音动作配置。
    private static final List<IdleAction> IDLE_ACTIONS = List.of(
            new IdleAction(5, "轻轻挥手", 4550), new IdleAction(6, "眨眼微笑", 2050));

    public HostService(HostPorts ports, @Value("${xiaozhi.story-file:}") String storyFile,
                       @Value("${xiaozhi.action-interval-seconds:45}") long actionInterval) throws IOException {
        this.ports = ports;
        this.actionInterval = Math.max(10, actionInterval);
        try (var input = storyFile.isBlank() ? new ClassPathResource("stories.txt").getInputStream()
                : Files.newInputStream(Path.of(storyFile))) {
            var text = new String(input.readAllBytes(), StandardCharsets.UTF_8).strip();
            var stories = Arrays.stream(text.split("\\R[\\t ]*\\R(?:[\\t ]*\\R)*"))
                    .map(chapter -> chapter.lines().filter(line -> !line.isBlank()).toList())
                    .filter(chapter -> !chapter.isEmpty()).toList();
            agent = HostAgent.withStories(stories);
        }
    }

    /** 活动预览持续续租；关闭浏览器后，下一轮不再向旧媒体会话提交音频。 */
    public synchronized void heartbeat(String id) {
        Instant now = Instant.now();
        if (session != null && !session.equals(id) && now.isBefore(lease))
            throw new IllegalStateException("已有一个采集窗口连接");
        if (!id.equals(session)) {
            agent.stop();
            playing = null;
            spokenStory = "";
            actionEnds = Instant.EPOCH;
            session = id;
            status = "待机";
        }
        lease = now.plusSeconds(15);
    }

    public synchronized void start() {
        if (!connected()) throw new IllegalStateException("请先连接采集窗口");
        if (!agent.running()) nextAction = Instant.now().plusSeconds(actionInterval);
        agent.start();
        if (playing == null) status = "待播";
    }

    /** 与提交播报共用锁，保证停止命令发出后，旧合成任务无法再次入队。 */
    public synchronized void stop() {
        boolean inFlight = playing != null;
        agent.stop();
        playing = null;
        status = "已停止";
        if (inFlight && connected()) ports.interrupt(session);
    }

    public synchronized boolean comment(String id, String text) {
        return agent.comment(id, text, Instant.now());
    }

    private boolean connected() {
        return session != null && Instant.now().isBefore(lease);
    }

    public synchronized Snapshot snapshot() {
        return new Snapshot(connected(), agent.running(), agent.pending(), status, List.copyOf(history));
    }

    /** 固定延迟保证同一时刻只有一个调度任务；模型等待期间允许控制台接收停止命令。 */
    @Scheduled(fixedDelay = 500)
    public void tick() {
        HostAgent.Work work = null;
        try {
            String target;
            String topic;
            synchronized (this) {
                if (!connected()) {
                    if (agent.running()) {
                        agent.stop();
                        playing = null;
                        status = "采集连接已断开";
                    }
                    return;
                }
                if (!agent.running()) return;
                if (playing != null) {
                    checkPlayback();
                    return;
                }
                Instant now = Instant.now();
                if (now.isBefore(actionEnds)) return;
                if (!now.isBefore(nextAction) && agent.pending() == 0) {
                    performIdleAction(now);
                    return;
                }
                work = agent.next(now);
                if (work == null) return;
                target = session;
                topic = work.comment() ? context : work.opening() ? "" : spokenStory;
                status = work.comment() ? "正在生成弹幕回复" : "正在用 AI 续写故事";
            }
            String text = work.comment() ? ports.reply(work.text(), topic) : ports.story(work.text(), topic);
            if (!agent.current(work)) return;
            byte[] wav = ports.synthesize(text);
            synchronized (this) {
                if (!agent.current(work) || !connected() || !target.equals(session)) return;
                ports.play(target, wav);
                playing = work;
                playingText = text;
                submitted = Instant.now();
                heardSpeaking = false;
                status = work.comment() ? "正在回复弹幕" : "正在讲故事";
                remember(status, text);
            }
        } catch (RuntimeException failure) {
            synchronized (this) {
                HostAgent.Work failed = work == null ? playing : work;
                if (failed != null && agent.current(failed)) {
                    agent.fail(failed);
                    playing = null;
                    status = "播报服务出错，已暂停。可检查连接后重新启动。";
                }
            }
            org.slf4j.LoggerFactory.getLogger(HostService.class).warn("控场任务失败", failure);
        }
    }

    /** 动作只在空闲间隙尝试。动作不可用时记录异常，下一个调度周期继续讲故事。 */
    private void performIdleAction(Instant now) {
        IdleAction action = IDLE_ACTIONS.get(actionIndex);
        actionIndex = (actionIndex + 1) % IDLE_ACTIONS.size();
        nextAction = now.plusSeconds(actionInterval);
        try {
            ports.action(session, action.id());
            actionEnds = Instant.now().plusMillis(action.durationMillis());
            status = action.name();
            remember("动作", action.name());
        } catch (RuntimeException failure) {
            org.slf4j.LoggerFactory.getLogger(HostService.class).warn("跳过动作 {}", action.name(), failure);
        }
    }

    private void remember(String kind, String text) {
        history.addFirst(new Event(kind, text));
        if (history.size() > 20) history.removeLast();
    }

    /** 先看到开始说话，再等待结束，避免查询太早把尚未起播的音频判定为播完。 */
    private void checkPlayback() {
        boolean speaking = ports.speaking(session);
        if (speaking) heardSpeaking = true;
        if (heardSpeaking && !speaking) {
            // 只有观众已经听到的文本才用于下一段续写和弹幕回答，避免模型引用尚未播出的内容。
            if (!playing.comment()) {
                context = playingText;
                spokenStory = playingText;
            }
            agent.complete(playing);
            playing = null;
            status = "待播";
        } else if (Instant.now().isAfter(submitted.plusSeconds(heardSpeaking ? 120 : 12))) {
            throw new IllegalStateException("未收到预期的播放状态");
        }
    }

    public record Event(String kind, String text) {}
    private record IdleAction(int id, String name, long durationMillis) {}
    public record Snapshot(boolean connected, boolean running, int queue, String status, List<Event> history) {}
}
