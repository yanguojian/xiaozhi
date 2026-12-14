package cn.xiaozhi.studio.domain;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;

/**
 * 直播场次聚合。只负责决定下一段说什么，不认识虎牙、HTTP、音频或模型。
 * 故事游标只在播放确认结束后推进，因此合成失败或主动停止后可以从当前段重来。
 */
public final class HostAgent {
    private static final int MAX_PENDING = 20;
    private static final int MAX_SEEN = 256;
    private final List<List<String>> stories;
    private final ArrayDeque<Message> pending = new ArrayDeque<>();
    private final LinkedHashSet<String> seen = new LinkedHashSet<>();
    private int cursor;
    private int storyIndex;
    private int consecutiveReplies;
    private long sequence;
    private long lastAccepted = Long.MIN_VALUE;
    private boolean running;
    private Work active;

    public HostAgent(java.util.Collection<String> story) {
        this(List.of(List.copyOf(story)));
    }

    public static HostAgent withStories(List<List<String>> stories) {
        return new HostAgent(stories);
    }

    private HostAgent(List<List<String>> stories) {
        this.stories = stories.stream().map(List::copyOf).toList();
        if (this.stories.isEmpty() || this.stories.stream().anyMatch(List::isEmpty))
            throw new IllegalArgumentException("故事提纲不能为空");
    }

    /**
     * 同时按平台消息 ID 和规范化文本去重。队列和历史都有上限，避免直播间刷屏占满内存。
     * 连续接收的不同弹幕也有间隔限制，忙时优先保证已经入队的内容能播出。
     */
    public synchronized boolean comment(String id, String text, Instant now) {
        if (pending.size() >= MAX_PENDING || seen.contains(id)) return false;
        String normalized = text.strip().replaceAll("\\s+", " ");
        String key = "text:" + normalized.toLowerCase(Locale.ROOT);
        if (normalized.isEmpty() || seen.contains(key)) return false;
        long timestamp = now.toEpochMilli();
        if (lastAccepted != Long.MIN_VALUE && timestamp - lastAccepted < 900) return false;
        lastAccepted = timestamp;
        seen.add(id);
        seen.add(key);
        while (seen.size() > MAX_SEEN) seen.removeFirst();
        pending.addLast(new Message(normalized, now));
        return true;
    }

    public synchronized void start() { running = true; }
    public synchronized boolean running() { return running; }

    public synchronized Work next(Instant now) {
        if (!running || active != null) return null;
        Instant oldest = now.minusSeconds(90);
        pending.removeIf(m -> m.at().isBefore(oldest));
        // 最多连续回复两条。即使直播间很活跃，故事也能继续。
        boolean reply = !pending.isEmpty() && consecutiveReplies < 2;
        active = new Work(++sequence, reply ? pending.getFirst().text() : stories.get(storyIndex).get(cursor),
                reply, !reply && cursor == 0);
        return active;
    }

    public synchronized boolean current(Work work) { return running && work.equals(active); }

    public synchronized void complete(Work work) {
        if (!current(work)) return;
        if (work.comment()) {
            pending.removeFirst();
            consecutiveReplies++;
        } else {
            // 一篇讲完才切换。插播、失败和停止均不会误跳过段落。
            if (++cursor == stories.get(storyIndex).size()) {
                cursor = 0;
                storyIndex = (storyIndex + 1) % stories.size();
            }
            consecutiveReplies = 0;
        }
        active = null;
    }

    public synchronized void fail(Work work) {
        if (!current(work)) return;
        active = null;
        running = false;
    }

    public synchronized void stop() {
        active = null;
        running = false;
        pending.clear();
        consecutiveReplies = 0;
    }

    public synchronized int pending() { return pending.size(); }

    private record Message(String text, Instant at) {}
    /** 唯一任务编号用来拒绝上一轮晚到的合成或播放结果。 */
    public record Work(long id, String text, boolean comment, boolean opening) {}
}
