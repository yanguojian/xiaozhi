package cn.xiaozhi.studio.application;

import java.time.Instant;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/** 固定到自己的虎牙房间。只把通过本机适配器校验的新消息交给排播领域。 */
@Service
public final class HuyaChat {
    private final HostService host;
    private final String room;
    private Instant seen = Instant.EPOCH;
    private Instant lastComment;
    private long accepted;

    public HuyaChat(HostService host, @Value("${xiaozhi.huya-room}") String room) {
        this.host = host;
        this.room = room;
    }

    public synchronized void heartbeat(String sourceRoom, boolean connected) {
        checkRoom(sourceRoom);
        seen = connected ? Instant.now() : Instant.EPOCH;
    }

    public synchronized boolean message(String sourceRoom, String id, String text) {
        checkRoom(sourceRoom);
        boolean admitted = host.comment("huya:" + id, text);
        if (admitted) {
            accepted++;
            lastComment = Instant.now();
        }
        return admitted;
    }

    private void checkRoom(String sourceRoom) {
        if (!room.equals(sourceRoom)) throw new IllegalStateException("弹幕来源和工作台配置的房间号不一致");
    }

    public synchronized State status() {
        return new State(room, seen.isAfter(Instant.now().minusSeconds(15)), accepted, lastComment);
    }

    public record State(String room, boolean connected, long accepted, Instant lastComment) {}
}
