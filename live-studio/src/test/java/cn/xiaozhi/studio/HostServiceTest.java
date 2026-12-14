package cn.xiaozhi.studio;

import cn.xiaozhi.studio.application.HostPorts;
import cn.xiaozhi.studio.application.HostService;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class HostServiceTest {
    @Test void schedulesStoryReplyAndNextStoryOnOneMediaSession() throws Exception {
        var media = new RecordingPorts();
        var host = new HostService(media, "", 45);
        host.heartbeat("test");
        host.start();
        host.tick();
        assertTrue(host.comment("huya:1", "小熊之后见到谁了？"));
        completeClip(host, media);
        host.tick();
        completeClip(host, media);
        host.tick();
        assertEquals(3, media.clips.size());
        assertTrue(media.clips.get(0).startsWith("今晚说个"));
        assertEquals("小熊见到了邻居。", media.clips.get(1));
        assertTrue(media.clips.get(2).startsWith("有一天"));
        host.stop();
        assertTrue(media.interrupted);
        host.tick();
        assertEquals(3, media.clips.size());
    }

    private void completeClip(HostService host, RecordingPorts media) {
        media.speaking = true;
        host.tick();
        media.speaking = false;
        host.tick();
    }

    /** 用内存适配器验证应用层调用顺序，真实 HTTP 与 WebRTC 由联调验证。 */
    private static class RecordingPorts implements HostPorts {
        final List<String> clips = new ArrayList<>();
        boolean speaking;
        boolean interrupted;
        public String reply(String comment, String context) {
            assertTrue(context.contains("桌边有只熊"));
            return "小熊见到了邻居。";
        }
        public String story(String outline, String previous) {
            if (outline.startsWith("有一天")) assertTrue(previous.contains("桌边有只熊"));
            return outline;
        }
        public byte[] synthesize(String text) { return text.getBytes(StandardCharsets.UTF_8); }
        public void play(String session, byte[] wav) {
            assertEquals("test", session);
            clips.add(new String(wav, StandardCharsets.UTF_8));
        }
        public boolean speaking(String session) { return speaking; }
        public void interrupt(String session) { interrupted = true; }
        public void action(String session, int id) {}
    }
}
