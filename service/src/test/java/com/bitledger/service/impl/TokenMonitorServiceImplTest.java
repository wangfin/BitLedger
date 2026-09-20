package com.bitledger.service.impl;

import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.pojo.vo.TokenMonitorSnapshotVO;
import com.bitledger.service.LoginUserContext;
import com.bitledger.service.LoginUserContext.LoginUser;
import com.bitledger.utils.GlobalErrorCodeConstants;
import com.bitledger.utils.ServiceException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Token Monitor Service 单元测试（不真实访问网络、不含真实凭据）
 * <p>通过可替换的 package-private transport 边界注入桩响应，覆盖：白名单允许/拒绝、
 * 大小写不匹配、非白名单不发上游、disabled/缺配置 fail-closed、上游 401/超时/非法 JSON、
 * 字段过滤/null 不伪造、响应上限；0.54 完整 fixture、tools/models 排序、provider 白名单/
 * 多账户、history 截断去重、超界值、设备裁剪、禁止字段绝不序列化。
 */
class TokenMonitorServiceImplTest {

    private TokenMonitorServiceImpl service;
    private FakeTransport transport;

    @BeforeEach
    void setUp() {
        service = new TokenMonitorServiceImpl();
        transport = new FakeTransport();
        inject(service, "enabled", true);
        inject(service, "baseUrl", "https://monitor.example.com");
        inject(service, "basicUsername", "wb");
        inject(service, "basicPassword", "dummy-password");
        inject(service, "allowedUsernames", "admin");
        inject(service, "allowedHosts", "monitor.example.com");
        inject(service, "connectTimeoutMs", 5000L);
        inject(service, "requestTimeoutMs", 10000L);
        service.setTransport(transport);
        // 默认解析器：monitor.example.com → 公网地址（93.184.216.34），避免真实 DNS
        service.setResolver((host) -> {
            if ("monitor.example.com".equalsIgnoreCase(host)) {
                return List.of(java.net.InetAddress.getByName("93.184.216.34"));
            }
            throw new java.net.UnknownHostException(host);
        });
    }

    @AfterEach
    void tearDown() {
        LoginUserContext.clear();
    }

    private static void inject(Object target, String field, Object value) {
        try {
            java.lang.reflect.Field f = target.getClass().getDeclaredField(field);
            f.setAccessible(true);
            f.set(target, value);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private void loginAs(String username) {
        LoginUserContext.set(new LoginUser(1L, username));
    }

    private TokenMonitorSnapshotVO fetch(String body) {
        loginAs("admin");
        transport.status = 200;
        transport.body = body.getBytes(StandardCharsets.UTF_8);
        return service.getSnapshot();
    }

    /* ------------------------------------------------------------------ *
     * hasAccess 白名单
     * ------------------------------------------------------------------ */

    @Test
    void hasAccess_adminAllowed_whenEnabled() {
        assertTrue(service.hasAccess("admin"));
    }

    @Test
    void hasAccess_configuredExtraUser_allowed() {
        inject(service, "allowedUsernames", "admin, wb ");
        assertTrue(service.hasAccess("wb"));
    }

    @Test
    void hasAccess_caseSensitiveMismatch_rejected() {
        // 精确区分大小写：Admin / ADMIN 均不在白名单
        assertFalse(service.hasAccess("Admin"));
        assertFalse(service.hasAccess("ADMIN"));
    }

    @Test
    void hasAccess_notInList_rejected() {
        assertFalse(service.hasAccess("other"));
    }

    @Test
    void hasAccess_blankUsername_rejected() {
        assertFalse(service.hasAccess(""));
        assertFalse(service.hasAccess(null));
    }

    @Test
    void hasAccess_disabled_failClosed() {
        inject(service, "enabled", false);
        assertFalse(service.hasAccess("admin"));
    }

    @Test
    void hasAccess_missingConfig_failClosed() {
        // 配置不完整（缺 base-url）：即使启用且在白名单也返回 false
        inject(service, "baseUrl", "");
        assertFalse(service.hasAccess("admin"));
    }

    /* ------------------------------------------------------------------ *
     * getSnapshot 授权
     * ------------------------------------------------------------------ */

    @Test
    void getSnapshot_notAllowedUser_forbiddenBeforeUpstream() {
        loginAs("notadmin");
        ServiceException e = assertThrows(ServiceException.class, () -> service.getSnapshot());
        assertEquals(GlobalErrorCodeConstants.FORBIDDEN.getCode(), e.getCode());
        assertFalse(transport.called, "非白名单必须不发上游请求");
    }

    @Test
    void getSnapshot_caseMismatch_forbiddenBeforeUpstream() {
        loginAs("Admin");
        ServiceException e = assertThrows(ServiceException.class, () -> service.getSnapshot());
        assertEquals(GlobalErrorCodeConstants.FORBIDDEN.getCode(), e.getCode());
        assertFalse(transport.called, "大小写不匹配必须不发上游请求");
    }

    @Test
    void getSnapshot_noLogin_forbiddenBeforeUpstream() {
        ServiceException e = assertThrows(ServiceException.class, () -> service.getSnapshot());
        assertEquals(GlobalErrorCodeConstants.FORBIDDEN.getCode(), e.getCode());
        assertFalse(transport.called);
    }

    /* ------------------------------------------------------------------ *
     * getSnapshot 启用/配置 fail-closed
     * ------------------------------------------------------------------ */

    @Test
    void getSnapshot_disabled_failClosed() {
        inject(service, "enabled", false);
        loginAs("admin");
        ServiceException e = assertThrows(ServiceException.class, () -> service.getSnapshot());
        assertEquals(ErrorCodeConstants.TOKEN_MONITOR_NOT_ENABLED.getCode(), e.getCode());
        assertFalse(transport.called, "disabled 不得发上游请求");
    }

    @Test
    void getSnapshot_missingBaseUrl_failClosed() {
        inject(service, "baseUrl", "");
        loginAs("admin");
        ServiceException e = assertThrows(ServiceException.class, () -> service.getSnapshot());
        assertEquals(ErrorCodeConstants.TOKEN_MONITOR_NOT_CONFIGURED.getCode(), e.getCode());
        assertFalse(transport.called, "缺配置不得发上游请求");
    }

    @Test
    void getSnapshot_nonHttpsBaseUrl_failClosed() {
        inject(service, "baseUrl", "http://monitor.example.com");
        loginAs("admin");
        ServiceException e = assertThrows(ServiceException.class, () -> service.getSnapshot());
        assertEquals(ErrorCodeConstants.TOKEN_MONITOR_NOT_CONFIGURED.getCode(), e.getCode());
        assertFalse(transport.called, "非 HTTPS 必须拒绝");
    }

    @Test
    void getSnapshot_missingBasicCredentials_failClosed() {
        inject(service, "basicPassword", "");
        loginAs("admin");
        ServiceException e = assertThrows(ServiceException.class, () -> service.getSnapshot());
        assertEquals(ErrorCodeConstants.TOKEN_MONITOR_NOT_CONFIGURED.getCode(), e.getCode());
        assertFalse(transport.called);
    }

    /* ------------------------------------------------------------------ *
     * SSRF/DNS 防护：host 白名单 + 公网地址校验（不发请求）
     * ------------------------------------------------------------------ */

    @Test
    void getSnapshot_emptyAllowedHosts_failClosed_noRequest() {
        // allowed-hosts 默认空 → 配置不完整（fail-closed），不发请求
        inject(service, "allowedHosts", "");
        loginAs("admin");
        ServiceException e = assertThrows(ServiceException.class, () -> service.getSnapshot());
        assertEquals(ErrorCodeConstants.TOKEN_MONITOR_NOT_CONFIGURED.getCode(), e.getCode());
        assertFalse(transport.called, "allowed-hosts 为空必须不发上游请求");
    }

    @Test
    void getSnapshot_allowedHostMismatch_failClosed_noRequest() {
        // base URL host 不在 allowed-hosts 白名单 → 拒绝，不发请求
        inject(service, "allowedHosts", "other.example.com");
        loginAs("admin");
        ServiceException e = assertThrows(ServiceException.class, () -> service.getSnapshot());
        assertEquals(ErrorCodeConstants.TOKEN_MONITOR_NOT_CONFIGURED.getCode(), e.getCode());
        assertFalse(transport.called, "host 白名单不匹配必须不发上游请求");
    }

    @Test
    void getSnapshot_allowedHostCaseInsensitive_matches() {
        // host 白名单不区分域名大小写
        inject(service, "baseUrl", "https://MONITOR.EXAMPLE.COM");
        loginAs("admin");
        transport.status = 200;
        transport.body = "{\"periods\":{}}".getBytes(StandardCharsets.UTF_8);
        TokenMonitorSnapshotVO vo = service.getSnapshot();
        assertNotNull(vo);
        assertTrue(transport.called, "大小写不敏感的 host 白名单应放行并发请求");
    }

    @Test
    void getSnapshot_loopbackHost_rejected_noRequest() {
        // base URL 指向 localhost：host 白名单命中但地址为回环 → 拒绝，不发请求
        inject(service, "baseUrl", "https://localhost");
        inject(service, "allowedHosts", "localhost");
        service.setResolver((host) -> List.of(java.net.InetAddress.getByName("127.0.0.1")));
        loginAs("admin");
        ServiceException e = assertThrows(ServiceException.class, () -> service.getSnapshot());
        assertEquals(ErrorCodeConstants.TOKEN_MONITOR_NOT_CONFIGURED.getCode(), e.getCode());
        assertFalse(transport.called, "回环地址必须不发上游请求");
    }

    @Test
    void getSnapshot_ipv6Loopback_rejected_noRequest() {
        inject(service, "baseUrl", "https://[::1]");
        inject(service, "allowedHosts", "::1");
        service.setResolver((host) -> List.of(java.net.InetAddress.getByName("::1")));
        loginAs("admin");
        ServiceException e = assertThrows(ServiceException.class, () -> service.getSnapshot());
        assertEquals(ErrorCodeConstants.TOKEN_MONITOR_NOT_CONFIGURED.getCode(), e.getCode());
        assertFalse(transport.called, "IPv6 回环必须不发上游请求");
    }

    @Test
    void getSnapshot_rfc1918_rejected_noRequest() {
        // 10.x / 172.16.x / 192.168.x 内网全部拒绝
        loginAs("admin");
        for (String hostAndIp : new String[]{"10.0.0.1|10.0.0.1", "172.16.0.1|172.16.0.1", "192.168.1.1|192.168.1.1"}) {
            String[] parts = hostAndIp.split("\\|");
            inject(service, "baseUrl", "https://" + parts[0]);
            inject(service, "allowedHosts", parts[0]);
            service.setResolver((host) -> List.of(java.net.InetAddress.getByName(parts[1])));
            ServiceException e = assertThrows(ServiceException.class, () -> service.getSnapshot());
            assertEquals(ErrorCodeConstants.TOKEN_MONITOR_NOT_CONFIGURED.getCode(), e.getCode());
            assertFalse(transport.called, parts[0] + " 内网地址必须不发上游请求");
        }
    }

    @Test
    void getSnapshot_metadata169254_rejected_noRequest() {
        // 云元数据地址 169.254.169.254 必须拒绝
        inject(service, "baseUrl", "https://169.254.169.254");
        inject(service, "allowedHosts", "169.254.169.254");
        service.setResolver((host) -> List.of(java.net.InetAddress.getByName("169.254.169.254")));
        loginAs("admin");
        ServiceException e = assertThrows(ServiceException.class, () -> service.getSnapshot());
        assertEquals(ErrorCodeConstants.TOKEN_MONITOR_NOT_CONFIGURED.getCode(), e.getCode());
        assertFalse(transport.called, "metadata 地址必须不发上游请求");
    }

    @Test
    void getSnapshot_ipv6Ula_rejected_noRequest() {
        inject(service, "baseUrl", "https://[fc00::1]");
        inject(service, "allowedHosts", "fc00::1");
        service.setResolver((host) -> List.of(java.net.InetAddress.getByName("fc00::1")));
        loginAs("admin");
        ServiceException e = assertThrows(ServiceException.class, () -> service.getSnapshot());
        assertEquals(ErrorCodeConstants.TOKEN_MONITOR_NOT_CONFIGURED.getCode(), e.getCode());
        assertFalse(transport.called, "IPv6 ULA 必须不发上游请求");
    }

    @Test
    void getSnapshot_resolveException_failClosed_noRequest() {
        // 解析异常（UnknownHostException）→ fail-closed，不发请求
        service.setResolver((host) -> {
            throw new java.net.UnknownHostException(host);
        });
        loginAs("admin");
        ServiceException e = assertThrows(ServiceException.class, () -> service.getSnapshot());
        assertEquals(ErrorCodeConstants.TOKEN_MONITOR_NOT_CONFIGURED.getCode(), e.getCode());
        assertFalse(transport.called, "解析异常必须不发上游请求");
    }

    @Test
    void getSnapshot_publicAddressAndAllowedHost_passes() {
        // 合法白名单 + 公网地址：放行并请求上游
        loginAs("admin");
        transport.status = 200;
        transport.body = "{\"periods\":{}}".getBytes(StandardCharsets.UTF_8);
        TokenMonitorSnapshotVO vo = service.getSnapshot();
        assertNotNull(vo);
        assertTrue(transport.called, "合法白名单 + 公网地址应放行");
    }

    @Test
    void getSnapshot_linkLocalSiteLocal_rejected_noRequest() {
        // link-local (169.254.x) 与 site-local (IPv6 fec0::) 拒绝
        inject(service, "baseUrl", "https://169.254.5.5");
        inject(service, "allowedHosts", "169.254.5.5");
        service.setResolver((host) -> List.of(java.net.InetAddress.getByName("169.254.5.5")));
        loginAs("admin");
        ServiceException e = assertThrows(ServiceException.class, () -> service.getSnapshot());
        assertEquals(ErrorCodeConstants.TOKEN_MONITOR_NOT_CONFIGURED.getCode(), e.getCode());
        assertFalse(transport.called, "link-local 必须不发上游请求");
    }

    @Test
    void getSnapshot_multicast_rejected_noRequest() {
        inject(service, "baseUrl", "https://224.0.0.1");
        inject(service, "allowedHosts", "224.0.0.1");
        service.setResolver((host) -> List.of(java.net.InetAddress.getByName("224.0.0.1")));
        loginAs("admin");
        ServiceException e = assertThrows(ServiceException.class, () -> service.getSnapshot());
        assertEquals(ErrorCodeConstants.TOKEN_MONITOR_NOT_CONFIGURED.getCode(), e.getCode());
        assertFalse(transport.called, "组播地址必须不发上游请求");
    }

    /* ------------------------------------------------------------------ *
     * getSnapshot 上游错误映射
     * ------------------------------------------------------------------ */

    @Test
    void getSnapshot_upstream401_mapsToNotConfigured_notTo401() {
        loginAs("admin");
        transport.status = 401;
        transport.body = "{\"error\":\"unauthorized\"}".getBytes(StandardCharsets.UTF_8);
        ServiceException e = assertThrows(ServiceException.class, () -> service.getSnapshot());
        // 上游 401 必须映射为「配置/上游错误」，绝不返回 401（前端清 JWT）
        assertEquals(ErrorCodeConstants.TOKEN_MONITOR_NOT_CONFIGURED.getCode(), e.getCode());
        assertTrue(transport.called);
    }

    @Test
    void getSnapshot_upstream500_mapsToUnavailable() {
        loginAs("admin");
        transport.status = 500;
        transport.body = "boom".getBytes(StandardCharsets.UTF_8);
        ServiceException e = assertThrows(ServiceException.class, () -> service.getSnapshot());
        assertEquals(ErrorCodeConstants.TOKEN_MONITOR_UPSTREAM_UNAVAILABLE.getCode(), e.getCode());
    }

    @Test
    void getSnapshot_timeout_mapsToUnavailable() {
        loginAs("admin");
        transport.throwException = new java.net.ConnectException("connect timeout");
        ServiceException e = assertThrows(ServiceException.class, () -> service.getSnapshot());
        assertEquals(ErrorCodeConstants.TOKEN_MONITOR_UPSTREAM_UNAVAILABLE.getCode(), e.getCode());
    }

    @Test
    void getSnapshot_invalidJson_mapsToResponseInvalid() {
        loginAs("admin");
        transport.status = 200;
        transport.body = "not json".getBytes(StandardCharsets.UTF_8);
        ServiceException e = assertThrows(ServiceException.class, () -> service.getSnapshot());
        assertEquals(ErrorCodeConstants.TOKEN_MONITOR_RESPONSE_INVALID.getCode(), e.getCode());
    }

    @Test
    void getSnapshot_rootNotObject_mapsToResponseInvalid() {
        loginAs("admin");
        transport.status = 200;
        transport.body = "[1,2,3]".getBytes(StandardCharsets.UTF_8);
        ServiceException e = assertThrows(ServiceException.class, () -> service.getSnapshot());
        assertEquals(ErrorCodeConstants.TOKEN_MONITOR_RESPONSE_INVALID.getCode(), e.getCode());
    }

    @Test
    void getSnapshot_emptyBody_mapsToResponseInvalid() {
        loginAs("admin");
        transport.status = 200;
        transport.body = new byte[0];
        ServiceException e = assertThrows(ServiceException.class, () -> service.getSnapshot());
        assertEquals(ErrorCodeConstants.TOKEN_MONITOR_RESPONSE_INVALID.getCode(), e.getCode());
    }

    /* ------------------------------------------------------------------ *
     * 0.54 完整 fixture 与字段映射
     * ------------------------------------------------------------------ */

    @Test
    void getSnapshot_mapsFields_filtersIdentityAndFreeFields() {
        TokenMonitorSnapshotVO vo = fetch(complexStatsJson());
        assertNotNull(vo);
        assertEquals("2026-09-06T08:00:00.000Z", vo.getUpdatedAt());
        // periods
        assertEquals(Long.valueOf(1000), vo.getPeriods().getToday().getTotalTokens());
        assertEquals(0, new BigDecimal("0.50").compareTo(vo.getPeriods().getToday().getCostUsd()));
        assertEquals(Long.valueOf(1234), vo.getPeriods().getToday().getOpenCodeTokens());
        assertEquals(Long.valueOf(8901), vo.getPeriods().getAllTime().getTotalTokens());
        // opencode 缺失：today 有 / month 无（保持 null，不伪造 0）
        assertNull(vo.getPeriods().getMonth().getOpenCodeTokens());
        // devices
        assertEquals(1, vo.getDevices().size());
        TokenMonitorSnapshotVO.Device device = vo.getDevices().get(0);
        assertEquals("macbook", device.getDeviceId());
        assertEquals("macbook.local", device.getHostname());
        assertEquals("darwin-arm64", device.getPlatform());
        assertEquals("macOS", device.getOsName());
        assertEquals("26.5.0", device.getOsVersion());
        assertEquals(Long.valueOf(1234), device.getToday().getTotalTokens());
        assertEquals(Long.valueOf(8901), device.getAllTime().getTotalTokens());
        // 设备周期不返回 tools/models（仅 totalTokens）
        assertNull(device.getToday().getTools());
        assertNull(device.getToday().getModels());
        // history
        assertNotNull(vo.getHistory());
        assertEquals(3, vo.getHistory().getDaily().size());
        assertEquals("2026-08-01", vo.getHistory().getDaily().get(0).getKey());
        assertEquals("2026-08-03", vo.getHistory().getDaily().get(2).getKey());
        assertEquals(2, vo.getHistory().getMonthly().size());
        assertEquals("2026-07", vo.getHistory().getMonthly().get(0).getKey());
        assertEquals("2026-08", vo.getHistory().getMonthly().get(1).getKey());
        assertEquals(Long.valueOf(300), vo.getHistory().getDaily().get(0).getActiveTimeMs());
    }

    @Test
    void getSnapshot_providers_whitelist_allProviders_ordered_multiAccount() {
        // 全部 24 个 provider 白名单 + 未知 provider 忽略；同 provider 多账户按输入顺序 accountNo 1..N
        TokenMonitorSnapshotVO vo = fetch(allProvidersJson());
        assertNotNull(vo.getLimits());
        List<TokenMonitorSnapshotVO.Provider> providers = vo.getLimits().getProviders();
        assertEquals(24, providers.size(), "24 个白名单 provider 全保留");
        // 固定白名单顺序
        String[] expectedOrder = {"claude", "codex", "opencode", "cursor", "antigravity", "kimi",
                "grok", "copilot", "zed", "commandcode", "mimo", "zai", "zaiteam", "kiro",
                "workbuddy", "qoder", "deepseek", "openrouter", "minimax", "volcengine", "ollama",
                "trae", "alibaba", "thirdparty"};
        for (int i = 0; i < expectedOrder.length; i++) {
            assertEquals(expectedOrder[i], providers.get(i).getProvider(), "index=" + i);
        }
        // 无 providerName 兜底为原始 id
        assertNotNull(providers.get(0).getProviderName());
        // 未知 provider（notexist）被忽略
        assertFalse(providers.stream().anyMatch(p -> "notexist".equals(p.getProvider())));
    }

    @Test
    void getSnapshot_codexMultiAccount_accountNoAssigned_notCollapsed() {
        // codex 两个账户：accountNo 1/2 按输入顺序（输入先 Pro 后 Plus）
        TokenMonitorSnapshotVO vo = fetch(codexMultiAccountJson());
        List<TokenMonitorSnapshotVO.Provider> codex = vo.getLimits().getProviders().stream()
                .filter(p -> "codex".equals(p.getProvider())).toList();
        assertEquals(2, codex.size());
        assertEquals(Integer.valueOf(1), codex.get(0).getAccountNo());
        assertEquals(Integer.valueOf(2), codex.get(1).getAccountNo());
        assertEquals("Pro", codex.get(0).getPlanLabel(), "第一个输入账户 accountNo=1");
        assertEquals("Plus", codex.get(1).getPlanLabel(), "第二个输入账户 accountNo=2");
        // windows 最多 32/账号
        assertTrue(codex.get(0).getWindows().size() <= 32);
    }

    @Test
    void getSnapshot_windows_kindOrder_metricAndAdditional() {
        TokenMonitorSnapshotVO vo = fetch(complexStatsJson());
        TokenMonitorSnapshotVO.Provider codex = vo.getLimits().getProviders().stream()
                .filter(p -> "codex".equals(p.getProvider())).findFirst().orElse(null);
        assertNotNull(codex, "codex provider 应存在");
        List<TokenMonitorSnapshotVO.Window> windows = codex.getWindows();
        // 按 kind 固定顺序 session/daily/weekly/billing 排序
        assertEquals("session", windows.get(0).getKind());
        assertEquals("billing", windows.get(windows.size() - 1).getKind());
        // metric=credits 无 denominator 时保留 used/remaining 绝对量（balance 语义）
        TokenMonitorSnapshotVO.Window balance = windows.stream()
                .filter(w -> "credits".equals(w.getMetric()) && w.getLabel() != null && w.getLabel().contains("Balance"))
                .findFirst().orElse(null);
        assertNotNull(balance, "credits metric 窗口应保留");
        assertTrue(balance.getRemaining().compareTo(BigDecimal.ZERO) > 0);
        // additional 保留真实 boolean
        TokenMonitorSnapshotVO.Window metered = windows.stream()
                .filter(w -> w.getAdditional() != null && w.getAdditional()).findFirst().orElse(null);
        assertNotNull(metered, "additional=true 计量桶应保留（区别于旧版丢弃）");
        assertTrue(metered.getShowMeter() == Boolean.FALSE);
    }

    @Test
    void getSnapshot_tools_sortByTokensDesc_thenCatalogOrder() {
        // 工具维度按 tokens 降序；同 tokens 按固定 catalog 顺序
        TokenMonitorSnapshotVO vo = fetch(toolsModelsJson());
        List<TokenMonitorSnapshotVO.ToolUsage> tools = vo.getPeriods().getToday().getTools();
        assertNotNull(tools);
        assertEquals(Long.valueOf(5000), tools.get(0).getTokens());
        assertEquals("codex", tools.get(0).getClientId());
        assertEquals("Codex", tools.get(0).getClientName());
        // 同 tokens 的 claude/grok 按 catalog 顺序（claude 在 grok 前）
        assertEquals("claude", tools.get(1).getClientId());
        assertEquals("grok", tools.get(2).getClientId());
        // clientCosts 合并进 costUsd
        assertTrue(tools.get(0).getCostUsd().compareTo(BigDecimal.ZERO) > 0);
        // 未知 client 忽略
        assertFalse(tools.stream().anyMatch(t -> "mystery".equals(t.getClientId())));
    }

    @Test
    void getSnapshot_models_slashAllowed_sorted_dedupByClientModel() {
        // 模型允许合法 provider/model 单斜杠；同 client+model 合并；tokens 降序后 catalog+modelName
        TokenMonitorSnapshotVO vo = fetch(toolsModelsJson());
        List<TokenMonitorSnapshotVO.ModelUsage> models = vo.getPeriods().getToday().getModels();
        assertNotNull(models);
        assertEquals(4, models.size(), "clientModels+clientModelCosts 扁平化去重后数量（非法 model 已丢弃）");
        // 合法单斜杠 provider/model 保留
        assertTrue(models.stream().anyMatch(m -> "anthropic/claude-sonnet".equals(m.getModelName())));
        assertEquals(Long.valueOf(4000), models.get(0).getTokens());
        // 同 client+model 合并：codex 的 gpt-5 出现一次
        assertEquals(1, models.stream().filter(m -> "codex".equals(m.getClientId()) && "gpt-5".equals(m.getModelName())).count());
        assertTrue(models.get(0).getCostUsd().compareTo(BigDecimal.ZERO) > 0);
    }

    @Test
    void getSnapshot_tools_outOfOrderInput_collectAll_sortedByTokensThenCatalog() {
        // 上游乱序输入：clients 顺序与 tokens 无关，必须收集全部合法候选再排序
        //（tokens 降序，同 tokens 按固定 catalog 顺序），不能按上游顺序 break。
        TokenMonitorSnapshotVO vo = fetch("{\"periods\":{\"today\":{"
                + "\"clients\":{\"grok\":50,\"codex\":80,\"claude\":80,\"opencode\":10,\"cursor\":0},"
                + "\"clientCosts\":{\"grok\":0.1,\"codex\":0.2,\"claude\":0.3,\"opencode\":0.4,\"cursor\":0.5}"
                + "}}}");
        List<TokenMonitorSnapshotVO.ToolUsage> tools = vo.getPeriods().getToday().getTools();
        assertEquals(5, tools.size(), "全部合法候选必须收集");
        // tokens 降序；同 80 的 codex/claude 按 catalog 稳定排序（claude 在 codex 前）
        assertEquals(List.of("claude", "codex", "grok", "opencode", "cursor"),
                tools.stream().map(TokenMonitorSnapshotVO.ToolUsage::getClientId).toList());
        // 各行 token/费用正确
        assertEquals(Long.valueOf(80), tools.get(0).getTokens());
        assertEquals(Long.valueOf(80), tools.get(1).getTokens());
        assertEquals(Long.valueOf(50), tools.get(2).getTokens());
        assertEquals(0, new BigDecimal("0.3").compareTo(tools.get(0).getCostUsd()));
    }

    @Test
    void getSnapshot_models_overLimit_outOfOrder_topN_stable() {
        // >200 模型候选且高 token 在最后（乱序）：必须先收集全部合法候选→排序→截 Top200，
        // 不能按上游顺序 break；同 tokens 稳定排序（catalog 顺序 + modelName 升序）。
        StringBuilder body = new StringBuilder();
        body.append("{\"periods\":{\"today\":{\"clientModels\":{\"codex\":{");
        // 220 个 codex 模型 m0..m219，tokens=index（低值在前、高值最后出现）
        for (int i = 0; i < 220; i++) {
            if (i > 0) {
                body.append(',');
            }
            body.append("\"m").append(i).append("\":").append(i);
        }
        // 同 token 300 的稳定排序候选：claude/a、claude/b、opencode/a
        body.append("},\"claude\":{\"b\":300,\"a\":300},\"opencode\":{\"a\":300}}}");
        body.append("}}");
        TokenMonitorSnapshotVO vo = fetch(body.toString());
        List<TokenMonitorSnapshotVO.ModelUsage> models = vo.getPeriods().getToday().getModels();
        assertEquals(200, models.size(), "超过 200 候选必须截取 Top200");
        // 真正 TopN：最高 token 300 在首位、219 紧随其后（乱序高值也必须进入）
        assertEquals(Long.valueOf(300), models.get(0).getTokens(), "最高 token 必须保留");
        assertEquals(Long.valueOf(300), models.get(1).getTokens());
        assertEquals(Long.valueOf(300), models.get(2).getTokens());
        assertEquals(Long.valueOf(219), models.get(3).getTokens(), "高 token 乱序也必须进入 TopN");
        // 低 token 22..0 被真正截掉（按上游顺序 break 会保留它们）
        assertEquals(Long.valueOf(23), models.get(199).getTokens(), "Top200 尾必须是第 23 名");
        assertFalse(models.stream().anyMatch(m -> m.getTokens() != null && m.getTokens() < 23),
                "不能按上游顺序 break 保留低 token");
        // 稳定排序：同 tokens 300 按 catalog 顺序（claude 在 opencode 前）+ modelName 升序（a 在 b 前）
        List<TokenMonitorSnapshotVO.ModelUsage> ties = models.stream()
                .filter(m -> m.getTokens() != null && m.getTokens() == 300L).toList();
        assertEquals(3, ties.size());
        assertEquals("claude", ties.get(0).getClientId());
        assertEquals("a", ties.get(0).getModelName());
        assertEquals("claude", ties.get(1).getClientId());
        assertEquals("b", ties.get(1).getModelName());
        assertEquals("opencode", ties.get(2).getClientId());
        assertEquals("a", ties.get(2).getModelName());
        // 全局严格 tokens 降序
        for (int i = 1; i < models.size(); i++) {
            assertTrue(models.get(i - 1).getTokens() >= models.get(i).getTokens(), "必须严格 tokens 降序");
        }
    }

    @Test
    void getSnapshot_pathTraversalModels_rejected() {
        // 路径/URL/控制符 modelName 拒绝；../、..\\、\\、盘符、://、以 / 开头
        TokenMonitorSnapshotVO vo = fetch(badModelsJson());
        assertNotNull(vo.getPeriods().getToday().getModels());
        List<String> names = vo.getPeriods().getToday().getModels().stream()
                .map(TokenMonitorSnapshotVO.ModelUsage::getModelName).toList();
        assertFalse(names.contains("../secret") , ".. 目录穿越必须拒绝");
        assertFalse(names.contains("..\\secret"), "..\\ 必须拒绝");
        assertFalse(names.contains("C:\\evil"), "Windows 盘符必须拒绝");
        assertFalse(names.contains("https://evil.example/x"), "URL scheme 必须拒绝");
        assertFalse(names.contains("/abs/path"), "以 / 开头必须拒绝");
        assertFalse(names.contains("~/home"), "以 ~/ 开头必须拒绝");
        assertFalse(names.contains("foo\u0000bar"), "控制符必须拒绝");
        assertFalse(names.contains("  "), "空 modelName 必须丢弃");
        // 合法单斜杠仍保留
        assertTrue(names.contains("ok/model"));
    }

    @Test
    void getSnapshot_planLabel_sanitized_accountIdentityNeverReturned() {
        // planLabel 优先、老 accountLabel 兼容；trim<=32 且拒绝 @、URL、控制符
        TokenMonitorSnapshotVO vo = fetch(planLabelJson());
        List<TokenMonitorSnapshotVO.Provider> providers = vo.getLimits().getProviders();
        // 按 provider 查找（排序后 codex 在 claude 后）
        TokenMonitorSnapshotVO.Provider codex = providers.stream()
                .filter(p -> "codex".equals(p.getProvider())).findFirst().orElse(null);
        TokenMonitorSnapshotVO.Provider claude = providers.stream()
                .filter(p -> "claude".equals(p.getProvider())).findFirst().orElse(null);
        TokenMonitorSnapshotVO.Provider grok = providers.stream()
                .filter(p -> "grok".equals(p.getProvider())).findFirst().orElse(null);
        TokenMonitorSnapshotVO.Provider kimi = providers.stream()
                .filter(p -> "kimi".equals(p.getProvider())).findFirst().orElse(null);
        TokenMonitorSnapshotVO.Provider deepseek = providers.stream()
                .filter(p -> "deepseek".equals(p.getProvider())).findFirst().orElse(null);
        assertEquals("Plus", codex.getPlanLabel(), "planLabel 优先");
        assertEquals("Agent Plan", claude.getPlanLabel(), "缺 planLabel 兼容老 accountLabel");
        assertNull(grok.getPlanLabel(), "含 @ 的 planLabel 拒绝");
        assertNull(kimi.getPlanLabel(), "URL 的 planLabel 拒绝");
        assertNull(deepseek.getPlanLabel(), "超 32 的 planLabel 拒绝");
    }

    @Test
    void getSnapshot_statusWhitelist_unknownMapped() {
        // 状态白名单：ok/disabled/notConfigured/unauthorized/rateLimited/sourceRateLimited/unavailable/error；未知输出 unknown
        TokenMonitorSnapshotVO vo = fetch(statusJson());
        List<String> statuses = vo.getLimits().getProviders().stream().map(p -> p.getStatus()).toList();
        assertEquals(List.of("ok", "disabled", "notConfigured", "unauthorized", "rateLimited",
                "sourceRateLimited", "unavailable", "error", "unknown"), statuses);
    }

    @Test
    void getSnapshot_history_dedupOrderTrim() {
        // 重复 key 后者覆盖；严格 yyyy-MM-dd / yyyy-MM；非法 key 丢弃；截取最近 30/12 有效点，升序
        StringBuilder body = new StringBuilder("{\"historyPreview\":{\"daily\":[");
        // 40 个唯一日期（2026-07-01..2026-08-09）超过 30 上限；再补一个重复日期验证后者覆盖
        String[] uniqueDays = new String[40];
        for (int i = 0; i < 40; i++) {
            java.time.LocalDate d = java.time.LocalDate.of(2026, 7, 1).plusDays(i);
            uniqueDays[i] = d.toString();
        }
        for (int i = 0; i < 40; i++) {
            if (i > 0) {
                body.append(',');
            }
            body.append("{\"date\":\"").append(uniqueDays[i]).append("\",\"tokens\":").append(i).append(",\"cost\":0.1,\"activeTimeMs\":").append(i).append('}');
        }
        // 重复 key（2026-08-05）后者覆盖为更大值
        body.append(",{\"date\":\"2026-08-05\",\"tokens\":999,\"cost\":0.2,\"activeTimeMs\":5}");
        // 非法 key 丢弃
        body.append(",{\"date\":\"bad\",\"tokens\":1}");
        body.append(",{\"date\":\"2026-8-5\",\"tokens\":1}");
        body.append("],\"monthly\":[");
        // 14 个唯一月份超过 12 上限
        String[] uniqueMonths = new String[14];
        for (int i = 0; i < 14; i++) {
            uniqueMonths[i] = String.format("2026-%02d", i + 1);
        }
        for (int i = 0; i < 14; i++) {
            if (i > 0) {
                body.append(',');
            }
            body.append("{\"month\":\"").append(uniqueMonths[i]).append("\",\"tokens\":").append(i).append(",\"cost\":0.1,\"activeTimeMs\":").append(i).append('}');
        }
        // 重复 month（2026-08）后者覆盖
        body.append(",{\"month\":\"2026-08\",\"tokens\":999,\"cost\":0.2,\"activeTimeMs\":5}");
        // 非法 month 丢弃
        body.append(",{\"month\":\"2026/07\",\"tokens\":5}");
        body.append("]}}");
        TokenMonitorSnapshotVO vo = fetch(body.toString());
        List<TokenMonitorSnapshotVO.TrendPoint> daily = vo.getHistory().getDaily();
        assertEquals(30, daily.size(), "daily 截取最近 30");
        // 升序
        for (int i = 1; i < daily.size(); i++) {
            assertTrue(daily.get(i).getKey().compareTo(daily.get(i - 1).getKey()) > 0);
        }
        // 去重：重复 date 应被后者覆盖为 999（2026-08-05 在最近 30 内）
        assertTrue(daily.stream().anyMatch(d -> "2026-08-05".equals(d.getKey()) && d.getTokens() == 999L),
                "重复 date 应被后者覆盖");
        List<TokenMonitorSnapshotVO.TrendPoint> monthly = vo.getHistory().getMonthly();
        assertEquals(12, monthly.size(), "monthly 截取最近 12");
        for (int i = 1; i < monthly.size(); i++) {
            assertTrue(monthly.get(i).getKey().compareTo(monthly.get(i - 1).getKey()) > 0);
        }
        assertTrue(monthly.stream().anyMatch(m -> "2026-08".equals(m.getKey()) && m.getTokens() == 999L),
                "重复 month 应被后者覆盖");
    }

    @Test
    void getSnapshot_outOfRange_valuesNulled_notClamped() {
        // 超界 token/金额/percent/date/currency/数组/文本上限
        TokenMonitorSnapshotVO vo = fetch(outOfRangeJson());
        // token 超 MAX_SAFE_INTEGER / 负数 / 非整数 / 字符串 → null
        assertNull(vo.getPeriods().getToday().getTotalTokens(), "超上界 token 应 null");
        assertNull(vo.getPeriods().getToday().getOpenCodeTokens(), "负数 token 应 null");
        // 金额超 1e15 / 负 / 9 位小数 → null
        assertNull(vo.getPeriods().getToday().getCostUsd(), "金额超限应 null");
        assertNull(vo.getPeriods().getMonth().getCostUsd(), "负数金额应 null");
        // percent 超 100 / 负 → null（不钳制）
        TokenMonitorSnapshotVO.Window over = vo.getLimits().getProviders().get(0).getWindows().get(0);
        assertNull(over.getUsedPercent(), "超界 percent 应 null 不钳制");
        assertNull(over.getRemainingPercent(), "负 percent 应 null 不钳制");
        // 非法 ISO 时间 → null
        assertNull(vo.getUpdatedAt(), "非法 updatedAt 应 null");
        assertNull(vo.getLimits().getProviders().get(0).getUpdatedAt(), "非法 ISO 应 null");
        // 非法币种 → null
        assertNull(over.getCurrency(), "非法币种应 null");
        // 数组超 200 截断
        assertTrue(vo.getDevices().size() <= 200);
        // 文本超长截断
        assertTrue(vo.getDevices().get(0).getHostname().length() <= 200);
    }

    @Test
    void getSnapshot_nonFiniteAmounts_nulled_notLogged() {
        // 1e309 等非有限 DoubleNode 在 decimalValue() 抛 NumberFormatException，
        // amountOrNull 必须捕获并返回 null，不抛异常、不记录动态值。
        TokenMonitorSnapshotVO vo = fetch("{\"periods\":{"
                + "\"today\":{\"totalTokens\":1,\"costUsd\":1e309,"
                + "\"clientCosts\":{\"codex\":1e309},\"clientModelCosts\":{\"codex\":{\"m\":1e309}},"
                + "\"clientModels\":{\"codex\":{\"m\":5}}},"
                + "\"month\":{\"totalTokens\":1,\"costUsd\":-1e309}},"
                + "\"limits\":{\"providers\":[{\"provider\":\"codex\",\"windows\":["
                + "{\"kind\":\"session\",\"used\":1e309,\"limit\":1e309,\"remaining\":1e309,"
                + "\"usedPercent\":1e309,\"remainingPercent\":1e309}]}]}}");
        // 各金额入口统一返回 null：costUsd / clientCosts / clientModelCosts / window used/limit/remaining/percent
        assertNull(vo.getPeriods().getToday().getCostUsd(), "1e309 costUsd 应 null");
        assertNull(vo.getPeriods().getMonth().getCostUsd(), "-1e309 costUsd 应 null");
        TokenMonitorSnapshotVO.ToolUsage tool = vo.getPeriods().getToday().getTools().get(0);
        assertNull(tool.getCostUsd(), "1e309 clientCosts 应 null");
        assertNull(vo.getPeriods().getToday().getModels().get(0).getCostUsd(), "1e309 clientModelCosts 应 null");
        // 窗口仍保留（showMeter 缺失默认 true），金额/百分比全部 null
        TokenMonitorSnapshotVO.Window w = vo.getLimits().getProviders().get(0).getWindows().get(0);
        assertNull(w.getUsed());
        assertNull(w.getLimit());
        assertNull(w.getRemaining());
        assertNull(w.getUsedPercent());
        assertNull(w.getRemainingPercent());
        assertEquals(Boolean.TRUE, w.getShowMeter());
    }

    @Test
    void getSnapshot_zeroVsNull_preserved() {
        // 真实 zero 保留，缺失保持 null
        TokenMonitorSnapshotVO vo = fetch("{\"periods\":{\"today\":{\"totalTokens\":0,\"costUsd\":0,\"clients\":{\"opencode\":0}},"
                + "\"month\":{\"totalTokens\":null,\"costUsd\":null}}}");
        assertEquals(Long.valueOf(0), vo.getPeriods().getToday().getTotalTokens());
        assertEquals(Long.valueOf(0), vo.getPeriods().getToday().getOpenCodeTokens());
        assertEquals(0, new BigDecimal("0").compareTo(vo.getPeriods().getToday().getCostUsd()));
        assertNull(vo.getPeriods().getMonth().getTotalTokens());
        assertNull(vo.getPeriods().getMonth().getCostUsd());
    }

    @Test
    void getSnapshot_identityAndSensitiveFields_neverSerialized() {
        // 身份/会话/项目/订阅/clientHealth/balance 自由字段绝不进入 VO（JSON 序列化验证）
        TokenMonitorSnapshotVO vo = fetch(sensitiveFreeFieldsJson());
        assertNotNull(vo.getLimits());
        List<TokenMonitorSnapshotVO.Provider> providers = vo.getLimits().getProviders();
        assertEquals(1, providers.size());
        assertNotNull(providers.get(0).getWindows());
        assertEquals(1, providers.get(0).getWindows().size());
        // 序列化后 JSON 不含任何敏感字段名（accountKey/email/webAccountKey/balance/aliases 等）
        String json;
        try {
            com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
            json = mapper.writeValueAsString(vo);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        String[] forbidden = {"accountKey", "accountEmail", "accountName", "webAccountKey",
                "accountKeyAliases", "workspaceKind", "source", "balance", "usageSummary",
                "resetCredits", "region", "details", "clientHealth", "sessions", "projects", "subscriptions"};
        for (String f : forbidden) {
            assertFalse(json.contains("\"" + f + "\""), "JSON 不得包含字段: " + f);
        }
    }

    @Test
    void getSnapshot_noValidTopLevelSection_rejects() {
        // 顶层 periods/limits/historyPreview/devices 至少一个对应合法结构，否则抛 response invalid
        loginAs("admin");
        transport.status = 200;
        transport.body = "{\"updatedAt\":\"2026-09-06T08:00:00.000Z\",\"foo\":{}}".getBytes(StandardCharsets.UTF_8);
        ServiceException e = assertThrows(ServiceException.class, () -> service.getSnapshot());
        assertEquals(ErrorCodeConstants.TOKEN_MONITOR_RESPONSE_INVALID.getCode(), e.getCode());
    }

    @Test
    void getSnapshot_sectionMissingVsEmptyArray() {
        // section 缺失 null；存在合法空结构给 []
        TokenMonitorSnapshotVO vo = fetch("{\"periods\":{},\"limits\":{\"providers\":[]},\"devices\":[]}");
        assertNotNull(vo.getPeriods());
        assertNull(vo.getPeriods().getToday());
        assertNotNull(vo.getLimits());
        assertTrue(vo.getLimits().getProviders().isEmpty());
        assertTrue(vo.getDevices().isEmpty());
        assertNull(vo.getHistory());
    }

    @Test
    void getSnapshot_arrayAndTextLimits_enforced() {
        // 数组上限 200 与文本上限截断
        StringBuilder devices = new StringBuilder("[");
        for (int i = 0; i < 250; i++) {
            if (i > 0) {
                devices.append(',');
            }
            devices.append("{\"deviceId\":\"d").append(i).append("\",\"hostname\":\"h").append(i).append("\"}");
        }
        devices.append(']');
        TokenMonitorSnapshotVO vo = fetch("{\"devices\":" + devices + "}");
        assertEquals(200, vo.getDevices().size(), "数组必须截断到 200");
    }

    @Test
    void getSnapshot_deviceFields_onlyAllowsWhitelist() {
        // 设备只映射 deviceId/hostname/platform/osName/osVersion/stale/updatedAt/today/month/allTime
        TokenMonitorSnapshotVO vo = fetch(complexStatsJson());
        TokenMonitorSnapshotVO.Device device = vo.getDevices().get(0);
        assertNotNull(device.getDeviceId());
        assertNotNull(device.getHostname());
        assertNotNull(device.getPlatform());
        assertNotNull(device.getOsName());
        assertNotNull(device.getOsVersion());
        assertNotNull(device.getUpdatedAt());
        assertNotNull(device.getStale());
        assertNotNull(device.getToday());
        assertNotNull(device.getMonth());
        assertNotNull(device.getAllTime());
    }

    @Test
    void getSnapshot_missingPeriods_keepsNull_notFaked() {
        loginAs("admin");
        transport.status = 200;
        transport.body = "{\"updatedAt\":\"x\",\"periods\":{},\"limits\":{},\"devices\":[]}".getBytes(StandardCharsets.UTF_8);
        TokenMonitorSnapshotVO vo = service.getSnapshot();
        assertNotNull(vo);
        // periods 存在但为空对象：三周期均为 null（不伪造 0）
        assertNull(vo.getPeriods().getToday());
        assertNull(vo.getPeriods().getMonth());
        assertNull(vo.getPeriods().getAllTime());
        // limits 存在但无 providers 数组：整体保持 null
        assertNull(vo.getLimits());
        assertTrue(vo.getDevices().isEmpty());
    }

    @Test
    void getSnapshot_genuineZero_preserved_notFaked() {
        loginAs("admin");
        transport.status = 200;
        transport.body = ("{\"periods\":{\"today\":{\"totalTokens\":0,\"costUsd\":0,\"clients\":{\"opencode\":0}}}}")
                .getBytes(StandardCharsets.UTF_8);
        TokenMonitorSnapshotVO vo = service.getSnapshot();
        assertEquals(Long.valueOf(0), vo.getPeriods().getToday().getTotalTokens());
        assertEquals(Long.valueOf(0), vo.getPeriods().getToday().getOpenCodeTokens());
        assertEquals(0, new BigDecimal("0").compareTo(vo.getPeriods().getToday().getCostUsd()));
    }

    @Test
    void getSnapshot_providerWhitelistOnly_unknownIgnored() {
        // 未知 provider 忽略
        TokenMonitorSnapshotVO vo = fetch("{\"limits\":{\"providers\":["
                + "{\"provider\":\"codex\",\"status\":\"ok\"},"
                + "{\"provider\":\"claude\",\"status\":\"ok\"},"
                + "{\"provider\":\"notexist\",\"status\":\"ok\"}"
                + "]}}");
        assertEquals(2, vo.getLimits().getProviders().size());
        assertFalse(vo.getLimits().getProviders().stream().anyMatch(p -> "notexist".equals(p.getProvider())));
    }

    @Test
    void getSnapshot_windowKindFiltered_dailyKept_dailyUnknownDropped() {
        // 窗口 kind 白名单 session/daily/weekly/billing；未知 kind 丢弃
        TokenMonitorSnapshotVO vo = fetch("{\"limits\":{\"providers\":[{\"provider\":\"codex\",\"windows\":["
                + "{\"kind\":\"session\",\"usedPercent\":40},"
                + "{\"kind\":\"daily\",\"usedPercent\":10},"
                + "{\"kind\":\"unknown-kind\",\"usedPercent\":10}"
                + "]}]}}");
        List<TokenMonitorSnapshotVO.Window> windows = vo.getLimits().getProviders().get(0).getWindows();
        assertEquals(2, windows.size());
        assertEquals("session", windows.get(0).getKind());
        assertEquals("daily", windows.get(1).getKind());
    }

    @Test
    void getSnapshot_windowKindFixedOrder() {
        // 窗口按 kind 固定顺序排序（session/daily/weekly/billing），乱序输入被重排
        TokenMonitorSnapshotVO vo = fetch("{\"limits\":{\"providers\":[{\"provider\":\"volcengine\",\"windows\":["
                + "{\"kind\":\"billing\"},{\"kind\":\"session\"},{\"kind\":\"weekly\"},{\"kind\":\"daily\"}"
                + "]}]}}");
        List<TokenMonitorSnapshotVO.Window> windows = vo.getLimits().getProviders().get(0).getWindows();
        assertEquals("session", windows.get(0).getKind());
        assertEquals("daily", windows.get(1).getKind());
        assertEquals("weekly", windows.get(2).getKind());
        assertEquals("billing", windows.get(3).getKind());
    }

    @Test
    void getSnapshot_windowAdditionalKept_showMeterMissingDefaultsTrue() {
        // additional 真实 boolean 保留；showMeter 按 0.54 语义：缺失代表 true，显式 false 保留
        TokenMonitorSnapshotVO vo = fetch("{\"limits\":{\"providers\":[{\"provider\":\"codex\",\"windows\":["
                + "{\"kind\":\"session\",\"additional\":true,\"showMeter\":false},"
                + "{\"kind\":\"weekly\",\"showMeter\":true},"
                + "{\"kind\":\"billing\",\"additional\":false}"
                + "]}]}}");
        List<TokenMonitorSnapshotVO.Window> windows = vo.getLimits().getProviders().get(0).getWindows();
        assertEquals(Boolean.TRUE, windows.get(0).getAdditional());
        assertEquals(Boolean.FALSE, windows.get(0).getShowMeter(), "显式 false 必须保留");
        assertNull(windows.get(1).getAdditional(), "缺失 additional 保持 null");
        assertEquals(Boolean.TRUE, windows.get(1).getShowMeter());
        assertEquals(Boolean.FALSE, windows.get(2).getAdditional());
        assertEquals(Boolean.TRUE, windows.get(2).getShowMeter(), "showMeter 缺失代表 true");
    }

    @Test
    void getSnapshot_creditWindow_noDenominator_keepsAbsolute() {
        // metric=credits 且无 denominator 时保留绝对余额
        TokenMonitorSnapshotVO vo = fetch("{\"limits\":{\"providers\":[{\"provider\":\"claude\",\"windows\":["
                + "{\"kind\":\"billing\",\"metric\":\"credits\",\"label\":\"Balance\",\"remaining\":125.5,\"currency\":\"USD\"}"
                + "]}]}}");
        TokenMonitorSnapshotVO.Window window = vo.getLimits().getProviders().get(0).getWindows().get(0);
        assertEquals("credits", window.getMetric());
        assertEquals(0, new BigDecimal("125.5").compareTo(window.getRemaining()));
        assertNull(window.getUsedPercent(), "无 denominator 不虚构百分比");
        assertEquals("USD", window.getCurrency());
    }

    /* ------------------------------------------------------------------ *
     * getSnapshot 上游 1 MiB 上限
     * ------------------------------------------------------------------ */

    @Test
    void getSnapshot_overLargeBody_rejectedAsUpstreamUnavailable() {
        // 响应体超过 1 MiB：transport 桩按上限抛错，映射为上游不可用（fail-closed）
        loginAs("admin");
        transport.throwException = new java.io.IOException("body too large");
        ServiceException e = assertThrows(ServiceException.class, () -> service.getSnapshot());
        assertEquals(ErrorCodeConstants.TOKEN_MONITOR_UPSTREAM_UNAVAILABLE.getCode(), e.getCode());
    }

    @Test
    void limitedSubscriber_exceedsLimit_cancelsSubscriptionAndFails() {
        // 响应体超过上限：订阅被取消（停止消耗连接），getBody 以异常完成
        TokenMonitorServiceImpl.LimitedByteArraySubscriber subscriber =
                new TokenMonitorServiceImpl.LimitedByteArraySubscriber(4);
        java.util.concurrent.atomic.AtomicReference<java.util.concurrent.Flow.Subscription> captured =
                new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.Flow.Subscription sub = new java.util.concurrent.Flow.Subscription() {
            @Override
            public void request(long n) {
            }

            @Override
            public void cancel() {
                captured.set(this);
            }
        };
        subscriber.onSubscribe(sub);
        // 一次推送 10 字节（超过 4 字节上限）
        byte[] payload = "0123456789".getBytes(StandardCharsets.UTF_8);
        java.nio.ByteBuffer bb = java.nio.ByteBuffer.wrap(payload);
        subscriber.onNext(List.of(bb));
        // 断言订阅被取消
        assertNotNull(captured.get(), "超限后必须取消订阅");
        assertTrue(subscriber.getBody().toCompletableFuture().isCompletedExceptionally(), "超限后 body 必须异常完成");
        // 后续 onComplete 不得覆盖结果
        subscriber.onComplete();
        assertTrue(subscriber.getBody().toCompletableFuture().isCompletedExceptionally());
    }

    /* ------------------------------------------------------------------ *
     * 桩实现
     * ------------------------------------------------------------------ */

    private static class FakeTransport implements TokenMonitorServiceImpl.TokenMonitorTransport {

        int status;
        byte[] body;
        Exception throwException;
        boolean called;

        @Override
        public HttpResponse<byte[]> send(HttpRequest request, long connectTimeoutMs) throws Exception {
            called = true;
            if (throwException != null) {
                throw throwException;
            }
            return new HttpResponse<byte[]>() {
                @Override
                public int statusCode() {
                    return status;
                }

                @Override
                public HttpRequest request() {
                    return request;
                }

                @Override
                public java.util.Optional<HttpResponse<byte[]>> previousResponse() {
                    return java.util.Optional.empty();
                }

                @Override
                public java.util.Optional<javax.net.ssl.SSLSession> sslSession() {
                    return java.util.Optional.empty();
                }

                @Override
                public java.net.URI uri() {
                    return request.uri();
                }

                @Override
                public java.net.http.HttpHeaders headers() {
                    return request.headers();
                }

                @Override
                public byte[] body() {
                    return body;
                }

                @Override
                public java.net.http.HttpClient.Version version() {
                    return java.net.http.HttpClient.Version.HTTP_1_1;
                }
            };
        }
    }

    /* ================================================================== *
     * fixture
     * ================================================================== */

    /**
     * 0.54 完整结构 fixture：periods + limits.providers + devices + historyPreview
     */
    private static String complexStatsJson() {
        return "{"
                + "\"updatedAt\":\"2026-09-06T08:00:00.000Z\","
                + "\"periods\":{"
                + "\"today\":{\"totalTokens\":1000,\"costUsd\":0.50,\"clients\":{\"opencode\":1234,\"codex\":1000},"
                + "\"clientCosts\":{\"codex\":0.30},\"clientModels\":{\"codex\":{\"gpt-5\":500}},\"clientModelCosts\":{\"codex\":{\"gpt-5\":0.20}}},"
                + "\"month\":{\"totalTokens\":2000,\"costUsd\":1.00,\"clients\":{\"codex\":2000}},"
                + "\"allTime\":{\"totalTokens\":8901,\"costUsd\":8.00,\"clients\":{\"opencode\":8901}}"
                + "},"
                + "\"limits\":{"
                + "\"providers\":["
                + "{\"provider\":\"codex\",\"accountKey\":\"sha256:codex-a\",\"accountName\":\"Primary\","
                + "\"planLabel\":\"Plus\",\"status\":\"ok\",\"stale\":false,\"updatedAt\":\"2026-09-06T08:00:00.000Z\","
                + "\"windows\":["
                + "{\"kind\":\"session\",\"label\":\"5-hour\",\"usedPercent\":40,\"remainingPercent\":60,\"resetsAt\":\"2026-09-06T12:00:00.000Z\"},"
                + "{\"kind\":\"weekly\",\"label\":\"Weekly\",\"usedPercent\":22,\"remainingPercent\":78,\"resetsAt\":\"2026-09-07T00:00:00.000Z\"},"
                + "{\"kind\":\"billing\",\"label\":\"Monthly\",\"usedPercent\":30,\"remainingPercent\":70,\"resetsAt\":\"2026-09-30T00:00:00.000Z\"},"
                + "{\"kind\":\"billing\",\"metric\":\"credits\",\"label\":\"Metered Balance\",\"remaining\":125.5,\"currency\":\"USD\",\"additional\":true,\"showMeter\":false}"
                + "]},"
                + "{\"provider\":\"volcengine\",\"accountKey\":\"sha256:volc-a\",\"accountLabel\":\"Coding Plan\","
                + "\"status\":\"ok\",\"stale\":false,\"updatedAt\":\"2026-09-06T08:00:00.000Z\","
                + "\"windows\":[{\"kind\":\"session\",\"label\":\"5-hour\",\"usedPercent\":30,\"remainingPercent\":70},"
                + "{\"kind\":\"weekly\",\"label\":\"Weekly\",\"usedPercent\":15,\"remainingPercent\":85},"
                + "{\"kind\":\"billing\",\"label\":\"Monthly\",\"usedPercent\":30.4,\"remainingPercent\":69.6}]},"
                + "{\"provider\":\"claude\",\"accountKey\":\"sha256:claude\",\"status\":\"ok\",\"windows\":[]}"
                + "]},"
                + "\"devices\":["
                + "{\"deviceId\":\"macbook\",\"hostname\":\"macbook.local\",\"platform\":\"darwin-arm64\","
                + "\"osName\":\"macOS\",\"osVersion\":\"26.5.0\","
                + "\"stale\":false,\"updatedAt\":\"2026-09-06T08:00:00.000Z\","
                + "\"periods\":{\"today\":{\"totalTokens\":1234,\"clients\":{\"codex\":10}},\"month\":{\"totalTokens\":4567},"
                + "\"allTime\":{\"totalTokens\":8901}}}"
                + "],"
                + "\"historyPreview\":{"
                + "\"daily\":["
                + "{\"date\":\"2026-08-01\",\"tokens\":300,\"cost\":0.3,\"activeTimeMs\":300},"
                + "{\"date\":\"2026-08-02\",\"tokens\":400,\"cost\":0.4,\"activeTimeMs\":400},"
                + "{\"date\":\"2026-08-03\",\"tokens\":500,\"cost\":0.5,\"activeTimeMs\":500}"
                + "],"
                + "\"monthly\":["
                + "{\"month\":\"2026-07\",\"tokens\":9000,\"cost\":9.0,\"activeTimeMs\":9000},"
                + "{\"month\":\"2026-08\",\"tokens\":1200,\"cost\":1.2,\"activeTimeMs\":1200}"
                + "],"
                + "\"summary\":{\"totalTokens\":10200,\"totalCost\":10.2}"
                + "}"
                + "}";
    }

    private static String allProvidersJson() {
        String[] providers = {"claude", "codex", "opencode", "cursor", "antigravity", "kimi", "grok", "copilot",
                "zed", "commandcode", "mimo", "zai", "zaiteam", "kiro", "workbuddy", "qoder",
                "deepseek", "openrouter", "minimax", "volcengine", "ollama", "trae", "alibaba", "thirdparty"};
        List<String> entries = new ArrayList<>();
        for (String p : providers) {
            entries.add("{\"provider\":\"" + p + "\",\"status\":\"ok\",\"windows\":[]}");
        }
        entries.add("{\"provider\":\"notexist\",\"status\":\"ok\",\"windows\":[]}");
        return "{\"limits\":{\"providers\":[" + String.join(",", entries) + "]}}";
    }

    private static String codexMultiAccountJson() {
        return "{\"limits\":{\"providers\":["
                + "{\"provider\":\"codex\",\"planLabel\":\"Pro\",\"status\":\"ok\",\"windows\":[]},"
                + "{\"provider\":\"claude\",\"status\":\"ok\",\"windows\":[]},"
                + "{\"provider\":\"codex\",\"planLabel\":\"Plus\",\"status\":\"ok\",\"windows\":[]}"
                + "]}}";
    }

    private static String toolsModelsJson() {
        return "{"
                + "\"periods\":{\"today\":{"
                + "\"totalTokens\":10000,\"costUsd\":10,"
                + "\"clients\":{\"codex\":5000,\"grok\":100,\"claude\":100,\"mystery\":999},"
                + "\"clientCosts\":{\"codex\":5.0,\"grok\":0.1,\"claude\":0.2,\"mystery\":1.0},"
                + "\"clientModels\":{"
                + "\"codex\":{\"gpt-5\":4000,\"o3\":500},"
                + "\"claude\":{\"anthropic/claude-sonnet\":3000,\"bad../secret\":10,\"bad..\\\\evil\":10,\"C:\\\\evil\":10},"
                + "\"grok\":{\"grok-4\":2000}"
                + "},"
                + "\"clientModelCosts\":{"
                + "\"codex\":{\"gpt-5\":4.0,\"o3\":0.5},"
                + "\"claude\":{\"anthropic/claude-sonnet\":3.0},"
                + "\"grok\":{\"grok-4\":2.0}"
                + "}"
                + "}}}";
    }

    private static String badModelsJson() {
        return "{"
                + "\"periods\":{\"today\":{"
                + "\"clients\":{\"codex\":100},"
                + "\"clientModels\":{"
                + "\"codex\":{"
                + "\"../secret\":1,\"..\\\\secret\":1,\"C:\\\\evil\":1,\"https://evil.example/x\":1,"
                + "\"/abs/path\":1,\"~/home\":1,\"foo\\u0000bar\":1,\"   \":1,\"ok/model\":10"
                + "}"
                + "}"
                + "}}}";
    }

    private static String planLabelJson() {
        return "{\"limits\":{\"providers\":["
                + "{\"provider\":\"codex\",\"planLabel\":\"Plus\",\"accountLabel\":\"old\",\"status\":\"ok\"},"
                + "{\"provider\":\"claude\",\"accountLabel\":\"Agent Plan\",\"status\":\"ok\"},"
                + "{\"provider\":\"grok\",\"planLabel\":\"user@example.com\",\"status\":\"ok\"},"
                + "{\"provider\":\"kimi\",\"planLabel\":\"https://evil.com/x\",\"status\":\"ok\"},"
                + "{\"provider\":\"deepseek\",\"planLabel\":\"This is a very long plan label exceeding 32 chars!\",\"status\":\"ok\"}"
                + "]}}";
    }

    private static String statusJson() {
        String[] statuses = {"ok", "disabled", "notConfigured", "unauthorized", "rateLimited",
                "sourceRateLimited", "unavailable", "error", "mystery"};
        List<String> entries = new ArrayList<>();
        for (String s : statuses) {
            entries.add("{\"provider\":\"claude\",\"status\":\"" + s + "\",\"windows\":[]}");
        }
        return "{\"limits\":{\"providers\":[" + String.join(",", entries) + "]}}";
    }

    private static String sensitiveFreeFieldsJson() {
        return "{"
                + "\"limits\":{\"providers\":["
                + "{\"provider\":\"codex\","
                + "\"accountKey\":\"sha256:secret-key\",\"webAccountKey\":\"web-secret\","
                + "\"accountName\":\"private@example.com\",\"accountEmail\":\"private@example.com\","
                + "\"accountLabel\":\"secret\",\"accountKeyAliases\":[\"a\",\"b\"],"
                + "\"workspaceKind\":\"personal\",\"source\":\"oauth\",\"sourceDetail\":\"web\","
                + "\"balance\":{\"amount\":999.99,\"currency\":\"USD\"},\"usageSummary\":{\"period\":\"month\"},"
                + "\"resetCredits\":{\"availableCount\":3},\"region\":\"cn\","
                + "\"status\":\"ok\",\"windows\":[{\"kind\":\"session\",\"usedPercent\":10}]}"
                + "]}}";
    }

    private static String outOfRangeJson() {
        return "{"
                + "\"updatedAt\":\"not-a-date\","
                + "\"periods\":{\"today\":{\"totalTokens\":999999999999999999999,\"costUsd\":99999999999999999999,"
                + "\"clients\":{\"opencode\":-5},\"clientModels\":{\"codex\":{\"m\":1000000000000000000000000}}},"
                + "\"month\":{\"totalTokens\":5,\"costUsd\":-1}},"
                + "\"limits\":{\"providers\":["
                + "{\"provider\":\"claude\",\"updatedAt\":\"garbage\",\"status\":\"ok\",\"windows\":["
                + "{\"kind\":\"session\",\"usedPercent\":150,\"remainingPercent\":-20,\"currency\":\"us$d\","
                + "\"used\":\"5\",\"limit\":\"10\"}]}]},"
                + "\"devices\":[{\"deviceId\":\"d\",\"hostname\":\"" + "h".repeat(300) + "\"}]"
                + "}";
    }

}
