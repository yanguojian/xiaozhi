package cn.xiaozhi.studio.interfaces;

import cn.xiaozhi.studio.application.HostService;
import cn.xiaozhi.studio.application.HuyaChat;
import cn.xiaozhi.studio.infrastructure.StudioGateway;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.http.CacheControl;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

/** 本机工作台的 HTTP 入口，负责校验输入，业务决策由应用层和领域层完成。 */
@RestController
@RequestMapping("/api")
public class StudioController {
    private static final Pattern RTC_CONFIG = Pattern.compile("const config = (\\{[^\\r\\n]*});");
    private final HostService host;
    private final StudioGateway gateway;
    private final ObjectMapper json;
    private final HuyaChat huya;
    private final String actionDirectory;

    public StudioController(HostService host, StudioGateway gateway, ObjectMapper json, HuyaChat huya,
                            @Value("${xiaozhi.action-directory}") String actionDirectory) {
        this.host = host;
        this.gateway = gateway;
        this.json = json;
        this.huya = huya;
        this.actionDirectory = actionDirectory;
    }

    @GetMapping("/agent") HostService.Snapshot status() { return host.snapshot(); }

    @PostMapping("/agent/start") HostService.Snapshot start(HttpServletRequest request) {
        local(request);
        host.start();
        return host.snapshot();
    }

    @PostMapping("/agent/stop") HostService.Snapshot stop(HttpServletRequest request) {
        local(request);
        host.stop();
        return host.snapshot();
    }

    @PostMapping(value="/comments", consumes="application/json")
    Map<String, Boolean> comment(@RequestBody Comment body, HttpServletRequest request) {
        local(request);
        validateComment(body.id(), body.text());
        return Map.of("accepted", host.comment(body.id(), body.text()));
    }

    @GetMapping("/platform/huya")
    HuyaChat.State huyaStatus() { return huya.status(); }

    @PostMapping(value="/platform/huya/heartbeat", consumes="application/json")
    HuyaChat.State huyaHeartbeat(@RequestBody RoomHeartbeat body, HttpServletRequest request) {
        local(request);
        huya.heartbeat(body.room(), body.connected());
        return huya.status();
    }

    @PostMapping(value="/platform/huya/comments", consumes="application/json")
    Map<String, Boolean> huyaComment(@RequestBody RoomComment body, HttpServletRequest request) {
        local(request);
        validateComment(body.id(), body.text());
        return Map.of("accepted", huya.message(body.room(), body.id(), body.text()));
    }

    private void validateComment(String id, String text) {
        if (id == null || !id.matches("[a-zA-Z0-9._:-]{1,100}")
                || text == null || text.isBlank() || text.length() > 180
                || text.contains("<|endofprompt|>")) {
            throw new ResponseStatusException(BAD_REQUEST, "请输入 1～180 字的弹幕和合法消息编号");
        }
    }

    @PostMapping(value="/preview/heartbeat", consumes="application/json")
    void heartbeat(@RequestBody Heartbeat body, HttpServletRequest request) {
        local(request);
        if (body.session() == null || !body.session().matches("[a-zA-Z0-9-]{1,64}"))
            throw new ResponseStatusException(BAD_REQUEST, "无效的预览会话");
        host.heartbeat(body.session());
    }

    /** 读取既有媒体服务的 TURN 配置，避免在代码或配置仓库里重复保存凭据。 */
    @GetMapping("/preview/config")
    ResponseEntity<JsonNode> config(HttpServletRequest request) throws IOException {
        local(request);
        var match = RTC_CONFIG.matcher(gateway.preview());
        if (!match.find()) throw new ResponseStatusException(BAD_GATEWAY, "无法读取现有预览的 TURN 配置");
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(json.readTree(match.group(1)));
    }

    @PostMapping(value="/preview/offer", consumes="application/json")
    JsonNode offer(@RequestBody Offer body, HttpServletRequest request) {
        local(request);
        if (body.sdp() == null || body.sdp().length() > 32000 || !body.sdp().startsWith("v=0"))
            throw new ResponseStatusException(BAD_REQUEST, "无效的 SDP");
        // LiveTalking 在建立会话时加载动作帧和对应静音轨，稍后只需发送动作编号。
        String actions = json.valueToTree(List.of(action(5, "wave"), action(6, "glance"))).toString();
        return gateway.offer(Map.of("type", "offer", "sdp", body.sdp(),
                "avatar", "xiaozhi_pastel_motion_v1", "custom_config", actions));
    }

    private Map<String, Object> action(int id, String name) {
        String base = actionDirectory + "/" + name;
        return Map.of("audiotype", id, "imgpath", base + "/frames", "audiopath", base + "/silence.wav");
    }

    /** 拒绝第三方网页调用本机写接口，也允许本机命令行无 Origin 的请求。 */
    private void local(HttpServletRequest request) {
        String origin = request.getHeader("Origin");
        String expected = "http://127.0.0.1:" + request.getLocalPort();
        if ((origin != null && !expected.equals(origin))
                || "cross-site".equals(request.getHeader("Sec-Fetch-Site"))
                || !("127.0.0.1:" + request.getLocalPort()).equals(request.getHeader("Host"))) {
            throw new ResponseStatusException(FORBIDDEN, "请从本机工作台操作");
        }
    }

    @ExceptionHandler(IllegalStateException.class)
    ResponseEntity<Map<String, String>> conflict(IllegalStateException failure) {
        return ResponseEntity.status(CONFLICT).body(Map.of("message", failure.getMessage()));
    }

    record Comment(String id, String text) {}
    record RoomComment(String room, String id, String text) {}
    record RoomHeartbeat(String room, boolean connected) {}
    record Heartbeat(String session) {}
    record Offer(String sdp) {}
}
