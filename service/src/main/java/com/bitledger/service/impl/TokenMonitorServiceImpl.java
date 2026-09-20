package com.bitledger.service.impl;

import cn.hutool.core.util.StrUtil;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.pojo.vo.TokenMonitorSnapshotVO;
import com.bitledger.pojo.vo.TokenMonitorSnapshotVO.Device;
import com.bitledger.pojo.vo.TokenMonitorSnapshotVO.History;
import com.bitledger.pojo.vo.TokenMonitorSnapshotVO.Limits;
import com.bitledger.pojo.vo.TokenMonitorSnapshotVO.ModelUsage;
import com.bitledger.pojo.vo.TokenMonitorSnapshotVO.Period;
import com.bitledger.pojo.vo.TokenMonitorSnapshotVO.Periods;
import com.bitledger.pojo.vo.TokenMonitorSnapshotVO.Provider;
import com.bitledger.pojo.vo.TokenMonitorSnapshotVO.ToolUsage;
import com.bitledger.pojo.vo.TokenMonitorSnapshotVO.TrendPoint;
import com.bitledger.pojo.vo.TokenMonitorSnapshotVO.Window;
import com.bitledger.service.LoginUserContext;
import com.bitledger.service.TokenMonitorService;
import com.bitledger.utils.GlobalErrorCodeConstants;
import com.bitledger.utils.ServiceExceptionUtil;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Flow;

/**
 * Token Monitor（上游额度/用量监控）Service 实现（安全聚合完整版，兼容 0.54 `/api/stats`）
 * <p>外部网络调用不处于事务中；上游认证凭据只存在于服务端配置（环境变量注入），
 * 绝不写入代码/日志/前端。任何动态自由字段名不得写日志；未知 client/provider 忽略，
 * 非法 modelName/planLabel 丢弃且不入日志。
 */
@Service
@Slf4j
public class TokenMonitorServiceImpl implements TokenMonitorService {

    /**
     * 固定上游统计路径（安全加固：仅支持该路径，不做任意 URL 透传）
     */
    private static final String UPSTREAM_STATS_PATH = "/monitor/api/stats";

    /**
     * 上游响应体大小上限（1 MiB）
     */
    private static final int MAX_BODY_BYTES = 1024 * 1024;

    /**
     * 数组长度上限（防恶意超长响应拖垮序列化/渲染）
     */
    private static final int MAX_ARRAY_ITEMS = 200;

    /**
     * 单字段文本长度上限（超长截断，防超长字符串/日志注入）
     */
    private static final int MAX_TEXT_LENGTH = 200;

    /**
     * 工具维度用量条数上限（0.54 契约 tools[0..64]）
     */
    private static final int MAX_TOOLS = 64;

    /**
     * 模型维度用量条数上限（0.54 契约 models[0..200]）
     */
    private static final int MAX_MODELS = 200;

    /**
     * 单账号额度窗口条数上限（最多 32/账号）
     */
    private static final int MAX_WINDOWS_PER_ACCOUNT = 32;

    /**
     * 趋势预览条数上限（daily 最近 30 / monthly 最近 12）
     */
    private static final int MAX_TREND_DAILY = 30;
    private static final int MAX_TREND_MONTHLY = 12;

    /**
     * tokens/activeTimeMs 上界（JavaScript Number.MAX_SAFE_INTEGER，integral 语义）
     */
    private static final long MAX_TOKENS_VALUE = 9_007_199_254_740_991L;

    /**
     * 金额上界（1e15）与最多 8 位小数
     */
    private static final BigDecimal MAX_AMOUNT = new BigDecimal("1000000000000000");
    private static final int MAX_AMOUNT_SCALE = 8;

    /**
     * 工具（client）固定目录顺序 + 白名单（0.54 clientCatalog.js + 兼容 gemini）
     */
    private static final List<String> CLIENT_ORDER = List.of(
            "claude", "codex", "opencode", "hermes", "openclaw", "cursor", "antigravity", "cline",
            "kimi", "qwen", "grok", "copilot", "pi", "zed", "kilocode", "commandcode", "micode",
            "zcode", "kiro", "codebuddy", "workbuddy", "proma", "qodercn", "reasonix", "dsh",
            "cherrystudio", "lmstudio", "unsloth", "gemini");
    private static final Set<String> CLIENT_IDS = new HashSet<>(CLIENT_ORDER);

    /**
     * 工具显示名（品牌字典）
     */
    private static final Map<String, String> CLIENT_LABELS = Map.ofEntries(
            Map.entry("claude", "Claude Code"),
            Map.entry("codex", "Codex"),
            Map.entry("opencode", "OpenCode"),
            Map.entry("hermes", "Hermes Agent"),
            Map.entry("openclaw", "OpenClaw"),
            Map.entry("cursor", "Cursor"),
            Map.entry("antigravity", "Antigravity"),
            Map.entry("cline", "Cline"),
            Map.entry("kimi", "Kimi"),
            Map.entry("qwen", "Qwen"),
            Map.entry("grok", "Grok Build"),
            Map.entry("copilot", "GitHub Copilot"),
            Map.entry("pi", "Pi"),
            Map.entry("zed", "Zed"),
            Map.entry("kilocode", "Kilo Code"),
            Map.entry("commandcode", "Command Code"),
            Map.entry("micode", "MiMo Code"),
            Map.entry("zcode", "ZCode"),
            Map.entry("kiro", "Kiro"),
            Map.entry("codebuddy", "CodeBuddy"),
            Map.entry("workbuddy", "WorkBuddy"),
            Map.entry("proma", "Proma"),
            Map.entry("qodercn", "Qoder CN"),
            Map.entry("reasonix", "Reasonix"),
            Map.entry("dsh", "DeepSeek Harness"),
            Map.entry("cherrystudio", "Cherry Studio"),
            Map.entry("lmstudio", "LM Studio"),
            Map.entry("unsloth", "Unsloth"),
            Map.entry("gemini", "Gemini"));

    /**
     * provider 固定白名单顺序（0.54 limitProviders.js）
     */
    private static final List<String> PROVIDER_ORDER = List.of(
            "claude", "codex", "opencode", "cursor", "antigravity", "kimi", "grok", "copilot",
            "zed", "commandcode", "mimo", "zai", "zaiteam", "kiro", "workbuddy", "qoder",
            "deepseek", "openrouter", "minimax", "volcengine", "ollama", "trae", "alibaba", "thirdparty");
    private static final Set<String> PROVIDER_IDS = new HashSet<>(PROVIDER_ORDER);

    /**
     * provider 显示名（0.54 limitProviders label）
     */
    private static final Map<String, String> PROVIDER_LABELS = Map.ofEntries(
            Map.entry("claude", "Claude"),
            Map.entry("codex", "Codex"),
            Map.entry("opencode", "OpenCode"),
            Map.entry("cursor", "Cursor"),
            Map.entry("antigravity", "Antigravity"),
            Map.entry("kimi", "Kimi"),
            Map.entry("grok", "Grok"),
            Map.entry("copilot", "GitHub Copilot"),
            Map.entry("zed", "Zed"),
            Map.entry("commandcode", "Command Code"),
            Map.entry("mimo", "MiMo"),
            Map.entry("zai", "GLM"),
            Map.entry("zaiteam", "GLM Team"),
            Map.entry("kiro", "Kiro"),
            Map.entry("workbuddy", "WorkBuddy"),
            Map.entry("qoder", "Qoder"),
            Map.entry("deepseek", "DeepSeek"),
            Map.entry("openrouter", "OpenRouter"),
            Map.entry("minimax", "Minimax"),
            Map.entry("volcengine", "Volcengine"),
            Map.entry("ollama", "Ollama"),
            Map.entry("trae", "Trae CN"),
            Map.entry("alibaba", "Alibaba Cloud"),
            Map.entry("thirdparty", "Third-party APIs"));

    /**
     * provider 状态白名单（未知输出 unknown）
     */
    private static final Set<String> STATUS_IDS = Set.of(
            "ok", "disabled", "notConfigured", "unauthorized", "rateLimited",
            "sourceRateLimited", "unavailable", "error");

    /**
     * 窗口 kind 固定顺序与白名单（session/daily/weekly/billing）
     */
    private static final List<String> WINDOW_ORDER = List.of("session", "daily", "weekly", "billing");
    private static final Set<String> WINDOW_KINDS = Set.of("session", "daily", "weekly", "billing");

    /**
     * 窗口 metric 白名单（credits / spend）
     */
    private static final Set<String> WINDOW_METRICS = Set.of("credits", "spend");

    /**
     * 可复用 ObjectMapper（只读解析，无状态）
     */
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Value("${bitledger.token-monitor.enabled:false}")
    private boolean enabled;

    @Value("${bitledger.token-monitor.base-url:}")
    private String baseUrl;

    @Value("${bitledger.token-monitor.basic-username:}")
    private String basicUsername;

    @Value("${bitledger.token-monitor.basic-password:}")
    private String basicPassword;

    @Value("${bitledger.token-monitor.allowed-usernames:admin}")
    private String allowedUsernames;

    @Value("${bitledger.token-monitor.allowed-hosts:}")
    private String allowedHosts;

    @Value("${bitledger.token-monitor.connect-timeout-ms:5000}")
    private long connectTimeoutMs;

    @Value("${bitledger.token-monitor.request-timeout-ms:10000}")
    private long requestTimeoutMs;

    /**
     * 注入的真实客户端（默认为 JDK HttpClient；测试可替换为最小 transport 实现）
     */
    private TokenMonitorTransport transport = new JavaHttpTransport();

    /**
     * 主机名解析器（默认为 JDK {@link InetAddress}；测试可注入桩，避免真实 DNS）
     */
    private HostResolver resolver = new DefaultHostResolver();

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public boolean hasAccess(String username) {
        // fail-closed：未启用 / 配置不完整 / 用户名不在白名单 一律返回 false
        return enabled && isConfigComplete() && isAllowedUsername(username);
    }

    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public TokenMonitorSnapshotVO getSnapshot() {
        // 授权：必须当前用户精确命中白名单，非白名单在上游请求前抛 403（不能只靠前端隐藏）
        String username = LoginUserContext.getUsername();
        if (!isAllowedUsername(username)) {
            throw ServiceExceptionUtil.exception(GlobalErrorCodeConstants.FORBIDDEN);
        }
        // 启用与配置校验（fail-closed：未启用/未配置直接抛业务异常，不做任何上游请求）
        if (!enabled) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.TOKEN_MONITOR_NOT_ENABLED);
        }
        validateConfig();
        // SSRF 防护：请求前解析 base URL host 并校验（host 白名单 + 仅公网地址），
        // 全部校验通过才允许发起上游请求
        if (!validateUpstreamHost()) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.TOKEN_MONITOR_NOT_CONFIGURED);
        }
        // 发起上游请求（固定路径 + HTTPS origin，不跟随重定向）
        HttpResponse<byte[]> httpResponse = doFetch();
        // 只接受 2xx JSON
        if (httpResponse.statusCode() < 200 || httpResponse.statusCode() >= 300) {
            // 401/403 归为「配置/上游错误」，绝不映射为 BitLedger 登录 401（前端清 JWT）
            if (httpResponse.statusCode() == 401 || httpResponse.statusCode() == 403) {
                log.warn("[tokenMonitor] upstream auth failed status={}", httpResponse.statusCode());
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.TOKEN_MONITOR_NOT_CONFIGURED);
            }
            log.warn("[tokenMonitor] upstream non-2xx status={}", httpResponse.statusCode());
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.TOKEN_MONITOR_UPSTREAM_UNAVAILABLE);
        }
        // 解析 JSON 并映射 VO（非法结构抛固定业务错误）
        byte[] body = httpResponse.body();
        if (body == null || body.length == 0) {
            log.warn("[tokenMonitor] upstream empty body len=0");
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.TOKEN_MONITOR_RESPONSE_INVALID);
        }
        JsonNode root;
        try {
            root = MAPPER.readTree(body);
        } catch (IOException e) {
            log.warn("[tokenMonitor] upstream response parse fail len={}", body.length);
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.TOKEN_MONITOR_RESPONSE_INVALID);
        }
        if (root == null || !root.isObject()) {
            log.warn("[tokenMonitor] upstream root not object len={}", body.length);
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.TOKEN_MONITOR_RESPONSE_INVALID);
        }
        return mapSnapshot(root);
    }

    /**
     * 白名单精确匹配（区分大小写，逗号分隔去空项）
     *
     * @param username 当前登录用户名（null 返回 false）
     * @return 命中返回 true
     */
    private boolean isAllowedUsername(String username) {
        if (StrUtil.isBlank(username)) {
            return false;
        }
        // 逗号分隔，trim + 去空项
        for (String item : StrUtil.split(allowedUsernames, ',')) {
            if (StrUtil.isNotBlank(item) && item.trim().equals(username)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 校验上游配置合法（fail-closed：任一缺失即抛未配置，不做上游请求）
     */
    private void validateConfig() {
        if (!isConfigComplete()) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.TOKEN_MONITOR_NOT_CONFIGURED);
        }
    }

    /**
     * 判断配置是否完整合法（仅 HTTPS origin + 允许主机白名单 + Basic 认证凭据齐全）
     *
     * @return 完整返回 true
     */
    private boolean isConfigComplete() {
        if (StrUtil.isBlank(baseUrl) || StrUtil.isBlank(basicUsername) || StrUtil.isBlank(basicPassword)) {
            return false;
        }
        URI uri;
        try {
            uri = URI.create(baseUrl);
        } catch (IllegalArgumentException e) {
            return false;
        }
        // 仅接受 HTTPS
        if (!"https".equalsIgnoreCase(uri.getScheme())) {
            return false;
        }
        if (uri.getHost() == null || uri.getHost().isBlank()) {
            return false;
        }
        // 拒绝 user-info / query / fragment（防注入与信息泄漏）
        if (uri.getUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null) {
            return false;
        }
        String path = uri.getPath();
        // 允许 root 空路径或单斜杠；其余视为不合理 base path 拒绝
        boolean pathOk = path == null || path.isEmpty() || path.equals("/") || path.endsWith("/");
        // allowed-hosts 白名单必须非空（fail-closed，默认空配置直接视为不完整）
        return pathOk && StrUtil.isNotBlank(allowedHosts);
    }

    /**
     * SSRF 防护：校验上游 host（请求发出前调用）
     * <p>1) host 必须精确命中 allowed-hosts 白名单（不区分域名大小写）；
     * 2) 解析 host 得到的所有地址必须均为公网地址（拒绝 any-local/loopback/link-local/
     * site-local/multicast/IPv4 RFC1918/169.254/metadata/IPv6 ULA/link-local 等）。
     *
     * @return 校验通过返回 true；host 不在白名单 / 含非公网地址 / 解析异常均返回 false（fail-closed）
     */
    private boolean validateUpstreamHost() {
        URI uri;
        try {
            uri = URI.create(baseUrl);
        } catch (IllegalArgumentException e) {
            return false;
        }
        String host = uri.getHost();
        if (StrUtil.isBlank(host)) {
            return false;
        }
        // 1) host 白名单精确匹配（不区分大小写）
        if (!isAllowedHost(host)) {
            return false;
        }
        // 2) 解析 host 全部地址并逐一拒绝非公网地址
        List<InetAddress> addresses;
        try {
            addresses = resolver.resolve(host);
        } catch (Exception e) {
            return false;
        }
        if (addresses == null || addresses.isEmpty()) {
            return false;
        }
        for (InetAddress address : addresses) {
            if (!isPublicAddress(address)) {
                return false;
            }
        }
        return true;
    }

    /**
     * 判断 host 是否精确命中 allowed-hosts 白名单（不区分域名大小写，逗号分隔去空项）
     *
     * @param host base URL 的 host
     * @return 命中返回 true
     */
    private boolean isAllowedHost(String host) {
        if (StrUtil.isBlank(host)) {
            return false;
        }
        for (String item : StrUtil.split(allowedHosts, ',')) {
            if (StrUtil.isNotBlank(item) && item.trim().equalsIgnoreCase(host)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 判断地址是否为公网地址（非公网/回环/内网/链路本地/组播/保留均拒绝）
     *
     * @param address 待校验地址
     * @return 公网地址返回 true
     */
    private boolean isPublicAddress(InetAddress address) {
        if (address == null || address.isAnyLocalAddress()
                || address.isLoopbackAddress()
                || address.isLinkLocalAddress()
                || address.isSiteLocalAddress()
                || address.isMulticastAddress()) {
            return false;
        }
        // IPv4：拒绝 RFC1918 内网（10/8、172.16/12、192.168/16）、169.254.169.254 metadata、保留段
        if (address instanceof Inet4Address) {
            byte[] raw = address.getAddress();
            int first = raw[0] & 0xFF;
            int second = raw[1] & 0xFF;
            boolean rfc1918 = first == 10
                    || (first == 172 && (second & 0xF0) == 16)
                    || (first == 192 && second == 168);
            boolean metadata169_254 = first == 169 && second == 254;
            boolean reserved = first == 0 || first == 127 || first >= 224;
            return !rfc1918 && !metadata169_254 && !reserved;
        }
        // IPv6：拒绝 ULA（fc00::/7）、IPv4-mapped 到内网等——isSiteLocalAddress 已覆盖 ULA 的一部分；
        // 额外显式拒绝 fc/fd 开头 ULA，双保险
        byte[] raw6 = address.getAddress();
        if (raw6 != null && raw6.length == 16) {
            int first6 = raw6[0] & 0xFF;
            boolean ula = (first6 & 0xFE) == 0xFC; // fc00::/7
            boolean ipv4Mapped = first6 == 0 && (raw6[1] & 0xFF) == 0 && (raw6[2] & 0xFF) == 0
                    && (raw6[3] & 0xFF) == 0 && (raw6[4] & 0xFF) == 0 && (raw6[5] & 0xFF) == 0
                    && (raw6[6] & 0xFF) == 0 && (raw6[7] & 0xFF) == 0 && (raw6[8] & 0xFF) == 0
                    && (raw6[9] & 0xFF) == 0 && (raw6[10] & 0xFF) == 0xFF && (raw6[11] & 0xFF) == 0xFF;
            if (ula || ipv4Mapped) {
                return false;
            }
            // IPv4-mapped 到内网的地址必须进一步检查内嵌 IPv4
            if (ipv4Mapped) {
                InetAddress embedded = toIpv4(raw6);
                if (embedded != null && !isPublicAddress(embedded)) {
                    return false;
                }
            }
        }
        return true;
    }

    /**
     * 将 IPv4-mapped IPv6 地址还原为 IPv4 地址（仅内嵌 4 字节）
     */
    private InetAddress toIpv4(byte[] raw6) {
        try {
            byte[] ipv4 = new byte[]{raw6[12], raw6[13], raw6[14], raw6[15]};
            return InetAddress.getByAddress(ipv4);
        } catch (UnknownHostException e) {
            return null;
        }
    }

    /**
     * 发起上游 HTTP GET（固定路径，不跟随重定向；连接/请求超时；响应体上限 1 MiB）
     *
     * @return 上游响应（含状态码与字节体）
     */
    private HttpResponse<byte[]> doFetch() {
        String url = buildUpstreamUrl();
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(Duration.ofMillis(requestTimeoutMs))
                .header("Accept", "application/json")
                .header("Authorization", basicAuthHeader())
                .GET()
                .build();
        long start = System.nanoTime();
        try {
            HttpResponse<byte[]> response = transport.send(request, connectTimeoutMs);
            long costMs = (System.nanoTime() - start) / 1_000_000;
            log.info("[tokenMonitor] upstream status={} costMs={} bytes={}", response.statusCode(), costMs, response.body().length);
            return response;
        } catch (Exception e) {
            // 日志只记录固定事件 + 状态类别，不打印 URL/Authorization/正文
            log.warn("[tokenMonitor] upstream request failed timeoutMs={}", requestTimeoutMs);
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.TOKEN_MONITOR_UPSTREAM_UNAVAILABLE);
        }
    }

    /**
     * 组装上游完整 URL：HTTPS origin（去掉尾部斜杠）+ 固定路径
     */
    private String buildUpstreamUrl() {
        String origin = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        return origin + UPSTREAM_STATS_PATH;
    }

    /**
     * 服务端构造 Basic Authorization 头（Base64(username:password)）
     */
    private String basicAuthHeader() {
        String raw = basicUsername + ":" + basicPassword;
        return "Basic " + Base64.getEncoder().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    /* ================================================================== *
     * 0.54 `/api/stats` → VO 映射（裁剪自由字段，严格校验）
     * ================================================================== */

    /**
     * 映射上游根节点到 VO
     * <p>根字段 updatedAt/periods/limits/devices 保留兼容现页，新增 history；
     * 顶层 periods/limits/historyPreview/devices 至少一个是合法结构，否则抛 response invalid；
     * section 缺失返回 null，存在合法空结构给 []。
     */
    private TokenMonitorSnapshotVO mapSnapshot(JsonNode root) {
        boolean hasPeriods = root.has("periods") && root.get("periods").isObject();
        boolean hasLimits = root.has("limits") && root.get("limits").isObject();
        boolean hasHistory = root.has("historyPreview") && root.get("historyPreview").isObject();
        boolean hasDevices = root.has("devices") && root.get("devices").isArray();
        if (!hasPeriods && !hasLimits && !hasHistory && !hasDevices) {
            log.warn("[tokenMonitor] response invalid: no valid top-level section");
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.TOKEN_MONITOR_RESPONSE_INVALID);
        }
        TokenMonitorSnapshotVO vo = new TokenMonitorSnapshotVO();
        vo.setUpdatedAt(isoUtcOrNull(root.get("updatedAt")));
        if (hasPeriods) {
            vo.setPeriods(mapPeriods(root.get("periods")));
        }
        if (hasLimits) {
            vo.setLimits(mapLimits(root.get("limits")));
        }
        if (hasDevices) {
            vo.setDevices(mapDevices(root.get("devices")));
        }
        if (hasHistory) {
            vo.setHistory(mapHistory(root.get("historyPreview")));
        }
        return vo;
    }

    /**
     * 映射三周期（today/month/allTime）
     */
    private Periods mapPeriods(JsonNode node) {
        Periods periods = new Periods();
        periods.setToday(mapPeriod(node.get("today")));
        periods.setMonth(mapPeriod(node.get("month")));
        periods.setAllTime(mapPeriod(node.get("allTime")));
        return periods;
    }

    /**
     * 映射单周期（totalTokens/costUsd/openCodeTokens + tools[0..64] + models[0..200]）
     * <p>clients 仅白名单内；openCodeTokens 取 clients.opencode（缺失 null，不伪造 0）。
     */
    private Period mapPeriod(JsonNode periodNode) {
        if (periodNode == null || !periodNode.isObject()) {
            return null;
        }
        Period period = new Period();
        period.setTotalTokens(tokenOrNull(periodNode.get("totalTokens")));
        period.setCostUsd(amountOrNull(periodNode.get("costUsd")));
        JsonNode clientsNode = periodNode.get("clients");
        if (clientsNode != null && clientsNode.isObject()) {
            period.setOpenCodeTokens(tokenOrNull(clientsNode.get("opencode")));
        }
        period.setTools(mapTools(periodNode));
        period.setModels(mapModels(periodNode));
        return period;
    }

    /**
     * 工具维度：period.clients + clientCosts 扁平化，白名单 client 合并；
     * 先收集全部合法候选，再 tokens 降序 + 固定 catalog 顺序排序，最后截 Top64。
     */
    private List<ToolUsage> mapTools(JsonNode periodNode) {
        Map<String, Long> tokens = new LinkedHashMap<>();
        Map<String, BigDecimal> costs = new HashMap<>();
        JsonNode clients = periodNode.get("clients");
        JsonNode clientCosts = periodNode.get("clientCosts");
        if (clients != null && clients.isObject()) {
            clients.fields().forEachRemaining(e -> {
                String id = normalizeClientId(e.getKey());
                if (id != null) {
                    tokens.putIfAbsent(id, tokenOrNull(e.getValue()));
                }
            });
        }
        if (clientCosts != null && clientCosts.isObject()) {
            clientCosts.fields().forEachRemaining(e -> {
                String id = normalizeClientId(e.getKey());
                if (id != null) {
                    BigDecimal cost = amountOrNull(e.getValue());
                    if (cost != null) {
                        costs.put(id, cost);
                    }
                    tokens.putIfAbsent(id, null);
                }
            });
        }
        List<ToolUsage> tools = new ArrayList<>();
        for (Map.Entry<String, Long> entry : tokens.entrySet()) {
            ToolUsage tool = new ToolUsage();
            tool.setClientId(entry.getKey());
            tool.setClientName(CLIENT_LABELS.getOrDefault(entry.getKey(), entry.getKey()));
            tool.setTokens(entry.getValue());
            tool.setCostUsd(costs.get(entry.getKey()));
            tools.add(tool);
        }
        tools.sort((a, b) -> {
            long ta = a.getTokens() == null ? -1L : a.getTokens();
            long tb = b.getTokens() == null ? -1L : b.getTokens();
            int c = Long.compare(tb, ta);
            if (c != 0) {
                return c;
            }
            return Integer.compare(CLIENT_ORDER.indexOf(a.getClientId()), CLIENT_ORDER.indexOf(b.getClientId()));
        });
        if (tools.size() > MAX_TOOLS) {
            tools = new ArrayList<>(tools.subList(0, MAX_TOOLS));
        }
        return tools;
    }

    /**
     * 模型维度：clientModels + clientModelCosts 扁平化，同 client+model 合并，
     * modelName 必须合法（NFC+trim<=128、无控制符、拒绝 URL/path/盘符/../..\\、
     * 允许合法 provider/model 单斜杠）；先收集全部合法候选，再 tokens 降序 +
     * catalog+modelName 排序，最后截 Top200。
     */
    private List<ModelUsage> mapModels(JsonNode periodNode) {
        Map<String, Long> tokens = new LinkedHashMap<>();
        Map<String, BigDecimal> costs = new HashMap<>();
        JsonNode clientModels = periodNode.get("clientModels");
        JsonNode clientModelCosts = periodNode.get("clientModelCosts");
        if (clientModels != null && clientModels.isObject()) {
            clientModels.fields().forEachRemaining(e -> {
                String id = normalizeClientId(e.getKey());
                if (id == null || !e.getValue().isObject()) {
                    return;
                }
                e.getValue().fields().forEachRemaining(m -> {
                    String model = modelNameOrNull(m.getKey());
                    if (model == null) {
                        return;
                    }
                    String key = id + "\u0000" + model;
                    Long t = tokenOrNull(m.getValue());
                    if (t != null) {
                        tokens.putIfAbsent(key, t);
                    } else {
                        tokens.putIfAbsent(key, null);
                    }
                });
            });
        }
        if (clientModelCosts != null && clientModelCosts.isObject()) {
            clientModelCosts.fields().forEachRemaining(e -> {
                String id = normalizeClientId(e.getKey());
                if (id == null || !e.getValue().isObject()) {
                    return;
                }
                e.getValue().fields().forEachRemaining(m -> {
                    String model = modelNameOrNull(m.getKey());
                    if (model == null) {
                        return;
                    }
                    String key = id + "\u0000" + model;
                    BigDecimal cost = amountOrNull(m.getValue());
                    if (cost != null) {
                        costs.put(key, cost);
                    }
                    tokens.putIfAbsent(key, null);
                });
            });
        }
        List<ModelUsage> models = new ArrayList<>();
        for (Map.Entry<String, Long> entry : tokens.entrySet()) {
            String[] parts = entry.getKey().split("\u0000", 2);
            ModelUsage model = new ModelUsage();
            model.setClientId(parts[0]);
            model.setClientName(CLIENT_LABELS.getOrDefault(parts[0], parts[0]));
            model.setModelName(parts[1]);
            model.setTokens(entry.getValue());
            model.setCostUsd(costs.get(entry.getKey()));
            models.add(model);
        }
        models.sort((a, b) -> {
            long ta = a.getTokens() == null ? -1L : a.getTokens();
            long tb = b.getTokens() == null ? -1L : b.getTokens();
            int c = Long.compare(tb, ta);
            if (c != 0) {
                return c;
            }
            int d = Integer.compare(CLIENT_ORDER.indexOf(a.getClientId()), CLIENT_ORDER.indexOf(b.getClientId()));
            if (d != 0) {
                return d;
            }
            return a.getModelName().compareTo(b.getModelName());
        });
        if (models.size() > MAX_MODELS) {
            models = new ArrayList<>(models.subList(0, MAX_MODELS));
        }
        return models;
    }

    /**
     * 映射 limits.providers（固定 provider 白名单顺序；同 provider 多账户按输入顺序赋 accountNo 1..N）
     * <p>limits 存在但无合法 providers 数组 → 返回 null（保持整体 null 语义）。
     */
    private Limits mapLimits(JsonNode node) {
        Limits limits = new Limits();
        List<Provider> providers = new ArrayList<>();
        JsonNode providersNode = node.get("providers");
        if (providersNode == null || !providersNode.isArray()) {
            return null;
        }
        Map<String, Integer> accountCounter = new HashMap<>();
        int count = 0;
        for (JsonNode item : providersNode) {
            if (count >= MAX_ARRAY_ITEMS) {
                break;
            }
            Provider provider = mapProvider(item, accountCounter);
            if (provider != null) {
                providers.add(provider);
                count++;
            }
        }
        providers.sort((a, b) -> {
            int c = Integer.compare(PROVIDER_ORDER.indexOf(a.getProvider()), PROVIDER_ORDER.indexOf(b.getProvider()));
            if (c != 0) {
                return c;
            }
            return Integer.compare(a.getAccountNo() == null ? 0 : a.getAccountNo(),
                    b.getAccountNo() == null ? 0 : b.getAccountNo());
        });
        limits.setProviders(providers);
        return limits;
    }

    /**
     * 映射单 provider 行（未知 provider 忽略；绝不返回 accountName/email/key/webAccountKey/aliases/
     * workspaceKind/source/balance/details）
     */
    private Provider mapProvider(JsonNode item, Map<String, Integer> accountCounter) {
        if (item == null || !item.isObject()) {
            return null;
        }
        String provider = normalizeProviderId(textValueOf(item.get("provider")));
        if (provider == null) {
            return null;
        }
        Provider providerVO = new Provider();
        providerVO.setProvider(provider);
        providerVO.setProviderName(PROVIDER_LABELS.getOrDefault(provider, provider));
        providerVO.setAccountNo(accountCounter.merge(provider, 1, Integer::sum));
        providerVO.setPlanLabel(planLabelOrNull(item.get("planLabel"), item.get("accountLabel")));
        providerVO.setStatus(statusOrUnknown(item.get("status")));
        providerVO.setStale(boolOrNull(item.get("stale")));
        providerVO.setUpdatedAt(isoUtcOrNull(item.get("updatedAt")));
        JsonNode windowsNode = item.get("windows");
        if (windowsNode != null && windowsNode.isArray()) {
            List<Window> windows = new ArrayList<>();
            int count = 0;
            for (JsonNode w : windowsNode) {
                if (count >= MAX_WINDOWS_PER_ACCOUNT) {
                    break;
                }
                Window window = mapWindow(w);
                if (window != null) {
                    windows.add(window);
                    count++;
                }
            }
            // 按 kind 固定顺序排序，未知 kind 已丢弃
            windows.sort(Comparator.comparingInt((Window w) -> WINDOW_ORDER.indexOf(w.getKind())));
            providerVO.setWindows(windows);
        }
        return providerVO;
    }

    /**
     * 映射窗口（kind 白名单、metric 白名单、字段严格校验）
     * <p>additional 保留真实 boolean；showMeter 按 0.54 语义：缺失代表 true，
     * 显式 false 必须保留（usedPercent/remainingPercent 超界 null 不钳制）。
     */
    private Window mapWindow(JsonNode node) {
        if (node == null || !node.isObject()) {
            return null;
        }
        String kind = normalizeWindowKind(textValueOf(node.get("kind")));
        if (kind == null) {
            return null;
        }
        Window window = new Window();
        window.setKind(kind);
        window.setMetric(normalizeWindowMetric(textValueOf(node.get("metric"))));
        window.setLabel(windowLabelOrNull(node.get("label")));
        window.setUsed(amountOrNull(node.get("used")));
        window.setLimit(amountOrNull(node.get("limit")));
        window.setRemaining(amountOrNull(node.get("remaining")));
        window.setUsedPercent(percentOrNull(node.get("usedPercent")));
        window.setRemainingPercent(percentOrNull(node.get("remainingPercent")));
        window.setResetsAt(isoUtcOrNull(node.get("resetsAt")));
        window.setCurrency(currencyOrNull(node.get("currency")));
        window.setAdditional(boolOrNull(node.get("additional")));
        // 0.54 契约：showMeter 缺失代表 true（`showMeter !== false && meter !== false`），
        // 仅显式 false 才保留 false
        JsonNode showMeterNode = node.get("showMeter");
        window.setShowMeter(showMeterNode != null && showMeterNode.isBoolean()
                ? showMeterNode.asBoolean()
                : Boolean.TRUE);
        return window;
    }

    /**
     * 映射设备列表（不映射 device limits/clientHealth/history/sessions/projects/metadata）
     */
    private List<Device> mapDevices(JsonNode devicesNode) {
        List<Device> devices = new ArrayList<>();
        int count = 0;
        for (JsonNode item : devicesNode) {
            if (count >= MAX_ARRAY_ITEMS) {
                break;
            }
            Device device = mapDevice(item);
            if (device != null) {
                devices.add(device);
                count++;
            }
        }
        return devices;
    }

    /**
     * 映射设备行（deviceId/hostname/platform/osName/osVersion/stale/updatedAt + 三周期 totalTokens）
     */
    private Device mapDevice(JsonNode item) {
        if (item == null || !item.isObject()) {
            return null;
        }
        Device device = new Device();
        device.setDeviceId(textOf(item, "deviceId"));
        device.setHostname(textOf(item, "hostname"));
        device.setPlatform(textOf(item, "platform"));
        device.setOsName(textOf(item, "osName"));
        device.setOsVersion(textOf(item, "osVersion"));
        device.setStale(boolOrNull(item.get("stale")));
        device.setUpdatedAt(isoUtcOrNull(item.get("updatedAt")));
        JsonNode periodsNode = item.get("periods");
        if (periodsNode != null && periodsNode.isObject()) {
            device.setToday(mapDevicePeriod(periodsNode.get("today")));
            device.setMonth(mapDevicePeriod(periodsNode.get("month")));
            device.setAllTime(mapDevicePeriod(periodsNode.get("allTime")));
        }
        return device;
    }

    /**
     * 映射设备单周期（仅取 totalTokens，tools/models 保持 null）
     */
    private Period mapDevicePeriod(JsonNode node) {
        if (node == null || !node.isObject()) {
            return null;
        }
        Period period = new Period();
        period.setTotalTokens(tokenOrNull(node.get("totalTokens")));
        return period;
    }

    /**
     * 趋势预览：仅 historyPreview.daily/monthly，不映射 summary/perClient/perModel；
     * 严格 yyyy-MM-dd / yyyy-MM，重复 key 后者覆盖，截取最近 30/12 有效点，升序。
     */
    private History mapHistory(JsonNode node) {
        History history = new History();
        history.setDaily(mapTrend(node.get("daily"), true));
        history.setMonthly(mapTrend(node.get("monthly"), false));
        return history;
    }

    private List<TrendPoint> mapTrend(JsonNode node, boolean daily) {
        if (node == null || !node.isArray()) {
            return null;
        }
        Map<String, TrendPoint> byKey = new LinkedHashMap<>();
        for (JsonNode item : node) {
            if (item == null || !item.isObject()) {
                continue;
            }
            String rawKey = daily ? textValueOf(item.get("date")) : textValueOf(item.get("month"));
            if (rawKey == null || rawKey.isBlank()) {
                continue;
            }
            String key = rawKey.trim();
            boolean validKey = daily ? key.matches("\\d{4}-\\d{2}-\\d{2}") : key.matches("\\d{4}-\\d{2}");
            if (!validKey) {
                continue;
            }
            TrendPoint point = new TrendPoint();
            point.setKey(key);
            point.setTokens(tokenOrNull(item.get("tokens")));
            point.setCostUsd(amountOrNull(item.get("cost")));
            point.setActiveTimeMs(tokenOrNull(item.get("activeTimeMs")));
            byKey.put(key, point);
        }
        List<TrendPoint> list = new ArrayList<>(byKey.values());
        list.sort(Comparator.comparing(TrendPoint::getKey));
        int max = daily ? MAX_TREND_DAILY : MAX_TREND_MONTHLY;
        if (list.size() > max) {
            list = new ArrayList<>(list.subList(list.size() - max, list.size()));
        }
        return list;
    }

    /* ================================================================== *
     * 校验与取值辅助（数字必须 JSON number，不接受字符串）
     * ================================================================== */

    /**
     * 取文本字段（超长截断；缺失/非文本返回 null）
     */
    private String textOf(JsonNode node, String field) {
        if (node == null || !node.has(field) || !node.get(field).isValueNode()) {
            return null;
        }
        String value = node.get(field).asText();
        if (value == null) {
            return null;
        }
        return value.length() > MAX_TEXT_LENGTH ? value.substring(0, MAX_TEXT_LENGTH) : value;
    }

    /**
     * 取文本节点原始字符串（不做截断；缺失/非文本返回 null）
     */
    private String textValueOf(JsonNode node) {
        if (node == null || node.isNull() || !node.isValueNode()) {
            return null;
        }
        return node.asText();
    }

    /**
     * 取 Long 整数（必须 integral 且 0..MAX_TOKENS_VALUE；缺失/非整数/字符串返回 null）
     */
    private Long tokenOrNull(JsonNode node) {
        if (node == null || node.isNull() || !node.isNumber() || !node.isIntegralNumber() || !node.canConvertToLong()) {
            return null;
        }
        long value = node.asLong();
        if (value < 0 || value > MAX_TOKENS_VALUE) {
            return null;
        }
        return value;
    }

    /**
     * 金额（number、有限、非负、<=1e15、最多 8 位小数；非法返回 null）
     * <p>1e309 等非有限 DoubleNode 在 {@code decimalValue()} 会抛
     * NumberFormatException/ArithmeticException，统一捕获返回 null，不记录动态值。
     */
    private BigDecimal amountOrNull(JsonNode node) {
        if (node == null || node.isNull() || !node.isNumber()) {
            return null;
        }
        BigDecimal value;
        try {
            value = node.decimalValue();
        } catch (NumberFormatException | ArithmeticException e) {
            // 非有限 DoubleNode（如 1e309）：非法金额，返回 null，不记录动态值
            return null;
        }
        if (value == null) {
            return null;
        }
        if (value.signum() < 0 || value.compareTo(MAX_AMOUNT) > 0) {
            return null;
        }
        int scale = value.stripTrailingZeros().scale();
        if (scale < 0) {
            scale = 0;
        }
        if (scale > MAX_AMOUNT_SCALE) {
            return null;
        }
        return value;
    }

    /**
     * 百分比（number 且 0..100；缺失/非法/超界返回 null，禁止钳制）
     */
    private BigDecimal percentOrNull(JsonNode node) {
        BigDecimal value = amountOrNull(node);
        if (value == null) {
            return null;
        }
        if (value.compareTo(BigDecimal.valueOf(100)) > 0) {
            return null;
        }
        return value;
    }

    /**
     * 取布尔字段（缺失/非布尔返回 null）
     */
    private Boolean boolOrNull(JsonNode node) {
        if (node == null || node.isNull() || !node.isBoolean()) {
            return null;
        }
        return node.asBoolean();
    }

    /**
     * ISO-8601 解析为 UTC 字符串（统一毫秒精度；缺失/非法返回 null）
     */
    private String isoUtcOrNull(JsonNode node) {
        if (node == null || node.isNull() || !node.isValueNode()) {
            return null;
        }
        String raw = node.asText();
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Instant.parse(raw.trim())
                    .atZone(java.time.ZoneOffset.UTC)
                    .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'"));
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 币种：`[A-Z][A-Z0-9]{0,7}`（大写，缺失/非法返回 null）
     */
    private String currencyOrNull(JsonNode node) {
        String raw = textValueOf(node);
        if (raw == null) {
            return null;
        }
        String currency = raw.trim().toUpperCase(Locale.ROOT);
        if (currency.isEmpty() || currency.length() > 8 || !currency.matches("[A-Z][A-Z0-9]{0,7}")) {
            return null;
        }
        return currency;
    }

    /**
     * provider 状态（白名单内原样，未知输出 unknown，缺失 null）
     */
    private String statusOrUnknown(JsonNode node) {
        String raw = textValueOf(node);
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String status = raw.trim();
        return STATUS_IDS.contains(status) ? status : "unknown";
    }

    /**
     * planLabel：优先 planLabel，兼容 0.54 老 accountLabel；trim<=32 且拒绝 @、URL、控制符；
     * 非法返回 null（绝不返回身份显示字段）。
     */
    private String planLabelOrNull(JsonNode planNode, JsonNode accountLabelNode) {
        String raw = textValueOf(planNode);
        if (raw == null || raw.isBlank()) {
            raw = textValueOf(accountLabelNode);
        }
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String normalized = Normalizer.normalize(raw, Normalizer.Form.NFC).trim();
        if (normalized.isEmpty() || normalized.length() > 32 || containsControl(normalized)) {
            return null;
        }
        if (normalized.contains("@") || normalized.toLowerCase(Locale.ROOT).contains("://")) {
            return null;
        }
        return normalized;
    }

    /**
     * 窗口 label：<=32，仅保留字母数字/空格/+._/-，折叠空格；非法 null。
     */
    private String windowLabelOrNull(JsonNode node) {
        String raw = textValueOf(node);
        if (raw == null) {
            return null;
        }
        String clean = raw.replaceAll("[^a-zA-Z0-9 +._/-]", "").replaceAll("\\s+", " ").trim();
        if (clean.isEmpty() || clean.length() > 32 || containsControl(clean)) {
            return null;
        }
        return clean;
    }

    private String modelNameOrNull(JsonNode node) {
        String raw = textValueOf(node);
        if (raw == null) {
            return null;
        }
        return modelNameOrNull(raw);
    }

    /**
     * modelName：NFC+trim<=128、无控制符；拒绝 URL scheme、以 /、\\、~/、~\\ 开头、
     * Windows 盘符、`../`、`..\\`；允许合法 provider/model 单斜杠形式。非法丢弃（null）。
     */
    private String modelNameOrNull(String raw) {
        if (raw == null) {
            return null;
        }
        String model = Normalizer.normalize(raw, Normalizer.Form.NFC).trim();
        if (model.isEmpty() || model.length() > 128 || containsControl(model)) {
            return null;
        }
        String lower = model.toLowerCase(Locale.ROOT);
        if (lower.contains("://")) {
            return null;
        }
        if (model.startsWith("/") || model.startsWith("\\") || model.startsWith("~/") || model.startsWith("~\\")) {
            return null;
        }
        if (model.matches("(?i)^[a-z]:[\\\\/].*")) {
            return null;
        }
        if (model.contains("../") || model.contains("..\\")) {
            return null;
        }
        return model;
    }

    private boolean containsControl(String value) {
        for (int i = 0; i < value.length(); i++) {
            if (Character.isISOControl(value.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    /**
     * 规范化 client id（白名单内小写原样，未知返回 null → 忽略）
     */
    private String normalizeClientId(String raw) {
        if (raw == null) {
            return null;
        }
        String id = raw.trim().toLowerCase(Locale.ROOT);
        return CLIENT_IDS.contains(id) ? id : null;
    }

    /**
     * 规范化 provider id（白名单内小写原样，未知返回 null → 忽略）
     */
    private String normalizeProviderId(String raw) {
        if (raw == null) {
            return null;
        }
        String provider = raw.trim().toLowerCase(Locale.ROOT);
        return PROVIDER_IDS.contains(provider) ? provider : null;
    }

    /**
     * 规范化窗口 kind（session/daily/weekly/billing；未知返回 null → 丢弃）
     */
    private String normalizeWindowKind(String raw) {
        if (raw == null) {
            return null;
        }
        String kind = raw.trim().toLowerCase(Locale.ROOT).replaceAll("[_\\s-]+", "");
        if ("session".equals(kind)) {
            return "session";
        }
        if ("daily".equals(kind)) {
            return "daily";
        }
        if ("weekly".equals(kind)) {
            return "weekly";
        }
        if ("billing".equals(kind) || "billingcycle".equals(kind) || "monthly".equals(kind)) {
            return "billing";
        }
        return null;
    }

    /**
     * 规范化窗口 metric（credits/spend；未知返回 null）
     */
    private String normalizeWindowMetric(String raw) {
        if (raw == null) {
            return null;
        }
        String metric = raw.trim().toLowerCase(Locale.ROOT);
        return WINDOW_METRICS.contains(metric) ? metric : null;
    }

    /**
     * 设置测试用 transport（仅测试入口，包私有）
     *
     * @param transport transport 实现
     */
    void setTransport(TokenMonitorTransport transport) {
        this.transport = transport;
    }

    /**
     * 设置测试用 host 解析器（仅测试入口，包私有）
     *
     * @param resolver host 解析器实现
     */
    void setResolver(HostResolver resolver) {
        this.resolver = resolver;
    }

    /**
     * 最小 host 解析边界（包私有，仅测试注入/替换用）
     * <p>生产使用 {@link DefaultHostResolver}（JDK {@link InetAddress}，零依赖）；
     * 单测注入桩解析器，避免真实 DNS。
     */
    interface HostResolver {

        /**
         * 解析主机名的全部 IP 地址
         *
         * @param host 主机名
         * @return 该主机的全部 IP 地址
         * @throws UnknownHostException 解析失败（fail-closed）
         */
        List<InetAddress> resolve(String host) throws UnknownHostException;
    }

    /**
     * 基于 JDK {@link InetAddress#getAllByName} 的默认解析器（零第三方依赖）
     */
    static class DefaultHostResolver implements HostResolver {

        @Override
        public List<InetAddress> resolve(String host) throws UnknownHostException {
            InetAddress[] addresses = InetAddress.getAllByName(host);
            List<InetAddress> result = new ArrayList<>();
            if (addresses != null) {
                for (InetAddress address : addresses) {
                    if (address != null) {
                        result.add(address);
                    }
                }
            }
            return result;
        }
    }

    /**
     * 最小 HTTP transport 边界（包私有，仅测试注入/替换用）
     * <p>生产使用 {@link JavaHttpTransport}（JDK HttpClient，零依赖）。
     */
    interface TokenMonitorTransport {

        /**
         * 发送 HTTP 请求并返回字节体响应
         *
         * @param request         已构建请求（含 Authorization 头）
         * @param connectTimeoutMs 连接超时（毫秒）
         * @return 响应
         * @throws Exception 网络/超时/IO 异常（统一归为上游不可用）
         */
        HttpResponse<byte[]> send(HttpRequest request, long connectTimeoutMs) throws Exception;
    }

    /**
     * 基于 JDK 17 {@link HttpClient} 的最小 transport（零第三方依赖）
     * <p>使用受限字节 body handler，响应体超过 1 MiB 即拒绝（压缩炸弹防护）。
     */
    static class JavaHttpTransport implements TokenMonitorTransport {

        @Override
        public HttpResponse<byte[]> send(HttpRequest request, long connectTimeoutMs) throws Exception {
            HttpClient client = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofMillis(connectTimeoutMs))
                    .followRedirects(HttpClient.Redirect.NEVER)
                    .build();
            return client.send(request, BodyHandlers.ofLimitedByteArray(MAX_BODY_BYTES));
        }
    }

    /**
     * 受限字节 body handler：超过上限抛出异常，避免读入超大响应体
     */
    static final class BodyHandlers {

        private BodyHandlers() {
        }

        static HttpResponse.BodyHandler<byte[]> ofLimitedByteArray(int maxBytes) {
            return responseInfo -> new LimitedByteArraySubscriber(maxBytes);
        }
    }

    /**
     * 受限字节流订阅者：累计超过 maxBytes 立即取消订阅并报错，避免继续消耗连接
     */
    static final class LimitedByteArraySubscriber implements HttpResponse.BodySubscriber<byte[]> {

        private final int maxBytes;
        private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        private final CompletableFuture<byte[]> result = new CompletableFuture<>();
        private Flow.Subscription subscription;
        private boolean limitExceeded;

        LimitedByteArraySubscriber(int maxBytes) {
            this.maxBytes = maxBytes;
        }

        @Override
        public CompletionStage<byte[]> getBody() {
            return result;
        }

        @Override
        public void onSubscribe(Flow.Subscription subscription) {
            this.subscription = subscription;
            subscription.request(Long.MAX_VALUE);
        }

        @Override
        public void onNext(List<ByteBuffer> items) {
            if (limitExceeded) {
                // 已触发上限：不再消费更多数据
                return;
            }
            try {
                for (ByteBuffer item : items) {
                    if (buffer.size() + item.remaining() > maxBytes) {
                        limitExceeded = true;
                        buffer.reset();
                        // 主动取消订阅，停止继续消耗连接/带宽
                        if (subscription != null) {
                            subscription.cancel();
                        }
                        result.completeExceptionally(new IOException("body too large"));
                        return;
                    }
                    byte[] bytes = new byte[item.remaining()];
                    item.get(bytes);
                    buffer.write(bytes);
                }
            } catch (Exception e) {
                if (subscription != null) {
                    subscription.cancel();
                }
                result.completeExceptionally(e);
            }
        }

        @Override
        public void onError(Throwable throwable) {
            result.completeExceptionally(throwable);
        }

        @Override
        public void onComplete() {
            if (!limitExceeded && !result.isDone()) {
                result.complete(buffer.toByteArray());
            }
        }
    }

}
