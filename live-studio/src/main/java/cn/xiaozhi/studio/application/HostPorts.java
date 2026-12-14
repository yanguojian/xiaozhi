package cn.xiaozhi.studio.application;

/** 应用层依赖业务能力，基础设施层负责把调用翻译成具体服务协议。 */
public interface HostPorts {
    String reply(String comment, String context);
    String story(String outline, String previous);
    byte[] synthesize(String text);
    void play(String session, byte[] wav);
    boolean speaking(String session);
    void interrupt(String session);
    void action(String session, int id);
}
