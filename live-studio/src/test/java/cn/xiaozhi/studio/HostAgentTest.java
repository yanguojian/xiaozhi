package cn.xiaozhi.studio;

import java.time.Instant;
import java.util.List;
import cn.xiaozhi.studio.domain.HostAgent;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class HostAgentTest {
    @Test void rotatesStoriesOnlyAfterTheirFinalSegments() {
        var agent = HostAgent.withStories(List.of(List.of("小熊", "熊的结局"), List.of("便利店", "夜班的结局")));
        agent.start();
        for (String expected : List.of("小熊", "熊的结局", "便利店", "夜班的结局", "小熊")) {
            var work = agent.next(Instant.EPOCH);
            assertEquals(expected, work.text());
            assertEquals(expected.equals("小熊") || expected.equals("便利店"), work.opening());
            agent.complete(work);
        }
    }
    @Test void repliesAfterCurrentSegmentThenResumesStory() {
        var agent = new HostAgent(List.of("开头", "下文"));
        agent.start();
        var story = agent.next(Instant.EPOCH);
        assertEquals("开头", story.text());
        assertTrue(agent.comment("m1", "讲的什么？", Instant.EPOCH));
        assertFalse(agent.comment("m1", "讲的什么？", Instant.EPOCH));
        agent.complete(story);
        var comment = agent.next(Instant.EPOCH);
        assertEquals("讲的什么？", comment.text());
        agent.complete(comment);
        assertEquals("下文", agent.next(Instant.EPOCH).text());
    }

    @Test void retryPreservesStoryAndStopInvalidatesOutstandingWork() {
        var agent = new HostAgent(List.of("开头", "下文"));
        agent.start();
        var first = agent.next(Instant.EPOCH);
        agent.fail(first);
        assertNull(agent.next(Instant.EPOCH));
        agent.start();
        var retry = agent.next(Instant.EPOCH);
        assertEquals(first.text(), retry.text());
        agent.stop();
        agent.complete(retry);
        assertNull(agent.next(Instant.EPOCH));
        agent.start();
        assertEquals("开头", agent.next(Instant.EPOCH).text());
    }

    @Test void aStaleFailureDoesNotStopNewRun() {
        var agent = new HostAgent(List.of("开头"));
        agent.start();
        var old = agent.next(Instant.EPOCH);
        agent.stop();
        agent.start();
        var current = agent.next(Instant.EPOCH);
        agent.fail(old);
        assertTrue(agent.running());
        assertTrue(agent.current(current));
    }

    @Test void limitsConsecutiveRepliesSoStoryCanContinue() {
        var agent = new HostAgent(List.of("故事"));
        agent.start();
        agent.comment("m1", "第一条", Instant.EPOCH);
        agent.comment("m2", "第二条", Instant.EPOCH.plusSeconds(1));
        agent.comment("m3", "第三条", Instant.EPOCH.plusSeconds(2));
        for (int i = 0; i < 2; i++) {
            var reply = agent.next(Instant.EPOCH.plusSeconds(2));
            assertTrue(reply.comment());
            agent.complete(reply);
        }
        assertFalse(agent.next(Instant.EPOCH.plusSeconds(2)).comment());
    }
}
