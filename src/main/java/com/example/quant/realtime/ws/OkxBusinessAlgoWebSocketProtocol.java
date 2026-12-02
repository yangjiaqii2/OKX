package com.example.quant.realtime.ws;

import com.example.quant.account.OkxAccountBindingService;
import com.example.quant.config.RealtimeProperties;
import com.example.quant.config.TradingMode;
import com.example.quant.config.TradingProperties;
import com.example.quant.crypto.OkxSigner;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Clock;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * P6 OKX Business WebSocket {@code orders-algo} 协议处理器（OKX V5 官方将 {@code orders-algo} 置于 {@code /ws/v5/business} 且需登录）。
 * 用于实时接收止损/止盈条件单触发与成交事件，直接驱动保护单状态更新，消除 30s 轮询空窗。
 */
@Component
public class OkxBusinessAlgoWebSocketProtocol {
    private static final Logger log = LoggerFactory.getLogger(OkxBusinessAlgoWebSocketProtocol.class);

    public record AlgoOrderUpdate(
            String algoId,
            String algoClOrdId,
            String instId,
            String state,
            String ordId
    ) {
    }

    private final ObjectMapper objectMapper;
    private final OkxSigner signer;
    private final Clock clock;
    private final List<Consumer<AlgoOrderUpdate>> listeners = new CopyOnWriteArrayList<>();

    @Autowired
    public OkxBusinessAlgoWebSocketProtocol(ObjectMapper objectMapper, OkxSigner signer) {
        this(objectMapper, signer, Clock.systemUTC());
    }

    OkxBusinessAlgoWebSocketProtocol(ObjectMapper objectMapper, OkxSigner signer, Clock clock) {
        this.objectMapper = objectMapper == null ? new ObjectMapper() : objectMapper;
        this.signer = signer;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    public void addListener(Consumer<AlgoOrderUpdate> listener) {
        if (listener != null) {
            listeners.add(listener);
        }
    }

    public String buildLoginMessage(OkxAccountBindingService.OkxCredentials credentials) throws Exception {
        String ts = Long.toString(clock.instant().getEpochSecond());
        ObjectNode root = objectMapper.createObjectNode();
        root.put("op", "login");
        ObjectNode arg = root.putArray("args").addObject();
        arg.put("apiKey", credentials.apiKey());
        arg.put("passphrase", credentials.passphrase());
        arg.put("timestamp", ts);
        arg.put("sign", signer.sign(ts, "GET", "/users/self/verify", "", credentials.secret()));
        return objectMapper.writeValueAsString(root);
    }

    public String buildSubscribeOrdersAlgoMessage() throws Exception {
        ObjectNode root = objectMapper.createObjectNode();
        root.put("op", "subscribe");
        root.putArray("args").addObject()
                .put("channel", "orders-algo")
                .put("instType", "SWAP");
        return objectMapper.writeValueAsString(root);
    }

    public String resolveBusinessUri(RealtimeProperties props, TradingProperties trading) {
        boolean isDemo = trading == null || trading.mode() == TradingMode.DEMO || trading.mode() == TradingMode.DISABLED;
        return isDemo ? props.ws().demoBusinessUrl() : props.ws().businessUrl();
    }

    public int handleMessage(String raw) {
        if (raw == null || raw.isBlank() || "pong".equals(raw)) {
            return 0;
        }
        try {
            JsonNode root = objectMapper.readTree(raw);
            String channel = root.path("arg").path("channel").asText("");
            if (!"orders-algo".equals(channel) || !root.path("data").isArray()) {
                return 0;
            }
            int count = 0;
            for (JsonNode row : root.path("data")) {
                AlgoOrderUpdate update = new AlgoOrderUpdate(
                        row.path("algoId").asText(""),
                        row.path("algoClOrdId").asText(""),
                        row.path("instId").asText(""),
                        row.path("state").asText(""),
                        row.path("ordId").asText("")
                );
                for (Consumer<AlgoOrderUpdate> listener : listeners) {
                    listener.accept(update);
                }
                count++;
            }
            return count;
        } catch (Exception ex) {
            log.warn("Failed to parse orders-algo WS message: {}", ex.getMessage());
            return 0;
        }
    }
}
