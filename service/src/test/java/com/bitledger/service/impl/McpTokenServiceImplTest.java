package com.bitledger.service.impl;

import com.bitledger.config.McpProperties;
import com.bitledger.config.McpWriteProperties;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.mapper.McpTokenMapper;
import com.bitledger.pojo.McpToken;
import com.bitledger.pojo.bo.McpTokenBO;
import com.bitledger.pojo.vo.McpTokenCreateVO;
import com.bitledger.pojo.vo.UserVO;
import com.bitledger.service.LedgerService;
import com.bitledger.service.LoginUserContext;
import com.bitledger.service.McpAuthResult;
import com.bitledger.service.UserService;
import com.bitledger.utils.ServiceException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * MCP 授权 Token Service 单元测试
 * <p>覆盖：功能开关拒绝创建、作用域校验、账本归属校验、Token 高熵且只存摘要、列表/撤销 CAS、
 * 校验（未知/已撤销/已过期/账号禁用拒绝、正常返回授权边界）。
 * Mockito mock Mapper/Service，不启动 Spring 容器、不连库。
 */
class McpTokenServiceImplTest {

    private McpTokenServiceImpl mcpTokenService;
    private McpTokenMapper mcpTokenMapper;
    private LedgerService ledgerService;
    private UserService userService;
    private McpProperties mcpProperties;
    private McpWriteProperties mcpWriteProperties;

    @BeforeEach
    void setUp() {
        mcpTokenService = new McpTokenServiceImpl();
        mcpTokenMapper = Mockito.mock(McpTokenMapper.class);
        ledgerService = Mockito.mock(LedgerService.class);
        userService = Mockito.mock(UserService.class);
        mcpProperties = new McpProperties();
        mcpProperties.setEnabled(true);
        mcpProperties.setEndpointPath("/mcp");
        mcpProperties.setPageSizeMax(50);
        mcpWriteProperties = new McpWriteProperties();
        inject(mcpTokenService, "mcpTokenMapper", mcpTokenMapper);
        inject(mcpTokenService, "ledgerService", ledgerService);
        inject(mcpTokenService, "userService", userService);
        inject(mcpTokenService, "mcpProperties", mcpProperties);
        inject(mcpTokenService, "mcpWriteProperties", mcpWriteProperties);
        // 默认登录用户
        LoginUserContext.set(new LoginUserContext.LoginUser(1L, "tester"));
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

    private McpTokenBO validBO() {
        McpTokenBO bo = new McpTokenBO();
        bo.setName("OpenCode 资产规划");
        bo.setLedgerIds(List.of(1L, 2L));
        bo.setScope(McpAuthResult.SCOPE_READ);
        bo.setIncludeRemark(false);
        bo.setExpiresDays(30);
        return bo;
    }

    // ==================== 创建 ====================

    @Test
    void createToken_rejectsWhenDisabled() {
        mcpProperties.setEnabled(false);
        ServiceException ex = assertThrows(ServiceException.class, () -> mcpTokenService.createToken(validBO()));
        assertEquals(ErrorCodeConstants.MCP_NOT_ENABLED.getCode(), ex.getCode());
        verify(mcpTokenMapper, never()).insert(any(McpToken.class));
    }

    @Test
    void createToken_rejectsUnknownScope() {
        McpTokenBO bo = validBO();
        bo.setScope("admin");
        ServiceException ex = assertThrows(ServiceException.class, () -> mcpTokenService.createToken(bo));
        assertEquals(ErrorCodeConstants.MCP_SCOPE_INVALID.getCode(), ex.getCode());
        verify(mcpTokenMapper, never()).insert(any(McpToken.class));
    }

    @Test
    void createToken_rejectsLegacyScopesAtIssuance() {
        // 2026-11-26 两档精简：旧 9 种 scope 停止新签（既有 Token 仍按各自执行谓词可用）
        for (String scope : new String[]{McpAuthResult.SCOPE_READ_WITH_REMARK, McpAuthResult.SCOPE_BILL_DRAFT,
                McpAuthResult.SCOPE_BILL_IMPORT, McpAuthResult.SCOPE_BILL_APPLY,
                McpAuthResult.SCOPE_BILL_APPLY_EXCEPTION, McpAuthResult.SCOPE_BILL_STRUCTURED,
                McpAuthResult.SCOPE_BILL_STRUCTURED_EXCEPTION, McpAuthResult.SCOPE_BILL_REMARK_REPAIR}) {
            McpTokenBO bo = validBO();
            bo.setScope(scope);
            bo.setRiskConsent(true);
            assertEquals(ErrorCodeConstants.MCP_SCOPE_INVALID.getCode(),
                    assertThrows(ServiceException.class, () -> mcpTokenService.createToken(bo)).getCode(), scope);
        }
        verify(mcpTokenMapper, never()).insert(any(McpToken.class));
    }

    @Test
    void createToken_requiresExplicitIncludeRemark() {
        // 缓存旧前端只传 read、不带 includeRemark：必须失败关闭，而不是静默签发
        McpTokenBO bo = validBO();
        bo.setIncludeRemark(null);
        assertEquals(ErrorCodeConstants.MCP_INCLUDE_REMARK_REQUIRED.getCode(),
                assertThrows(ServiceException.class, () -> mcpTokenService.createToken(bo)).getCode());

        mcpWriteProperties.setEnabled(true);
        McpTokenBO write = validBO();
        write.setScope(McpAuthResult.SCOPE_WRITE);
        write.setRiskConsent(true);
        write.setIncludeRemark(null);
        assertEquals(ErrorCodeConstants.MCP_INCLUDE_REMARK_REQUIRED.getCode(),
                assertThrows(ServiceException.class, () -> mcpTokenService.createToken(write)).getCode());
        verify(mcpTokenMapper, never()).insert(any(McpToken.class));
    }

    @Test
    void createToken_readTierStoresTwoTierEncodingWithoutConsent() {
        // 只读档不需要风险同意；备注勾选只落内部编码，不影响风险门禁
        McpTokenCreateVO plain = mcpTokenService.createToken(validBO());
        assertEquals(McpAuthResult.SCOPE_READ, plain.getScope());
        assertEquals(Boolean.FALSE, plain.getIncludeRemark());

        McpTokenBO withRemark = validBO();
        withRemark.setIncludeRemark(true);
        McpTokenCreateVO remark = mcpTokenService.createToken(withRemark);
        assertEquals(McpAuthResult.SCOPE_READ, remark.getScope());
        assertEquals(Boolean.TRUE, remark.getIncludeRemark());

        ArgumentCaptor<McpToken> captor = ArgumentCaptor.forClass(McpToken.class);
        verify(mcpTokenMapper, times(2)).insert(captor.capture());
        assertEquals(List.of(McpAuthResult.SCOPE_READ_V2, McpAuthResult.SCOPE_READ_V2_REMARK),
                captor.getAllValues().stream().map(McpToken::getScope).toList());
    }

    @Test
    void createToken_writeTierRequiresGateAndConsent() {
        McpTokenBO bo = validBO();
        bo.setScope(McpAuthResult.SCOPE_WRITE);
        bo.setRiskConsent(true);
        // 总闸关闭：拒绝签发
        assertEquals(ErrorCodeConstants.MCP_WRITE_DISABLED.getCode(),
                assertThrows(ServiceException.class, () -> mcpTokenService.createToken(bo)).getCode());

        // 总闸开启但未显式同意：拒绝
        mcpWriteProperties.setEnabled(true);
        bo.setRiskConsent(false);
        assertEquals(ErrorCodeConstants.MCP_SCOPE_CONSENT_REQUIRED.getCode(),
                assertThrows(ServiceException.class, () -> mcpTokenService.createToken(bo)).getCode());
        verify(mcpTokenMapper, never()).insert(any(McpToken.class));
    }

    @Test
    void createToken_writeTierStoresEncodingByRemarkAndIgnoresLegacySwitches() {
        // 旧 7 开关全关仍允许签发 write：它们继续只管各自旧路径的执行准入
        mcpWriteProperties.setEnabled(true);
        McpTokenBO bo = validBO();
        bo.setScope(McpAuthResult.SCOPE_WRITE);
        bo.setRiskConsent(true);
        assertEquals(McpAuthResult.SCOPE_WRITE, mcpTokenService.createToken(bo).getScope());

        bo.setIncludeRemark(true);
        assertEquals(McpAuthResult.SCOPE_WRITE, mcpTokenService.createToken(bo).getScope());

        ArgumentCaptor<McpToken> captor = ArgumentCaptor.forClass(McpToken.class);
        verify(mcpTokenMapper, times(2)).insert(captor.capture());
        assertEquals(List.of(McpAuthResult.SCOPE_WRITE, McpAuthResult.SCOPE_WRITE_REMARK),
                captor.getAllValues().stream().map(McpToken::getScope).toList());
    }

    @Test
    void createToken_readTierUnaffectedByWriteGate() {
        mcpWriteProperties.setEnabled(false);
        McpTokenCreateVO vo = mcpTokenService.createToken(validBO());
        assertEquals(McpAuthResult.SCOPE_READ, vo.getScope());
    }
    @Test
    void createToken_rejectsUnboundLedger() {
        Mockito.doThrow(new ServiceException(ErrorCodeConstants.LEDGER_NOT_EXISTS))
                .when(ledgerService).validateLedgerOwner(2L);
        assertThrows(ServiceException.class, () -> mcpTokenService.createToken(validBO()));
        verify(mcpTokenMapper, never()).insert(any(McpToken.class));
    }

    @Test
    void createToken_storesHashNotPlaintext() {
        McpTokenCreateVO vo = mcpTokenService.createToken(validBO());
        // Token 明文仅返回一次
        assertNotNull(vo.getToken());
        assertTrue(vo.getToken().startsWith("bmcp_"));
        assertTrue(vo.getToken().length() >= 30);
        assertNotNull(vo.getTokenPrefix());
        // 落库字段只存 SHA-256 摘要（64 位十六进制）+ 前缀，不存明文
        ArgumentCaptor<McpToken> captor = ArgumentCaptor.forClass(McpToken.class);
        verify(mcpTokenMapper).insert(captor.capture());
        McpToken stored = captor.getValue();
        assertEquals(1L, stored.getUserId());
        assertEquals(64, stored.getTokenHash().length());
        assertTrue(stored.getTokenHash().matches("^[0-9a-f]{64}$"));
        assertEquals(stored.getTokenPrefix(), vo.getTokenPrefix());
        assertTrue(!stored.getTokenHash().contains(vo.getToken()));
        assertTrue(stored.getLedgerIds().contains("1"));
        assertTrue(stored.getLedgerIds().contains("2"));
        assertEquals(McpAuthResult.SCOPE_READ_V2, stored.getScope());
        assertNotNull(stored.getExpiresTime());
        // 逐一校验账本归属
        verify(ledgerService).validateLedgerOwner(1L);
        verify(ledgerService).validateLedgerOwner(2L);
    }

    // ==================== 校验 ====================

    @Test
    void validateToken_returnsNullForUnknown() {
        when(mcpTokenMapper.selectOne(any())).thenReturn(null);
        assertNull(mcpTokenService.validateToken("bmcp_unknown"));
    }

    @Test
    void validateToken_returnsNullForRevoked() {
        McpToken token = token(1L, 1, LocalDateTime.now().plusDays(30), "[1,2]");
        when(mcpTokenMapper.selectOne(any())).thenReturn(token);
        assertNull(mcpTokenService.validateToken("bmcp_abc"));
    }

    @Test
    void validateToken_returnsNullForExpired() {
        McpToken token = token(1L, 0, LocalDateTime.now().minusDays(1), "[1,2]");
        when(mcpTokenMapper.selectOne(any())).thenReturn(token);
        assertNull(mcpTokenService.validateToken("bmcp_abc"));
    }

    @Test
    void validateToken_returnsNullWhenUserDisabled() {
        McpToken token = token(1L, 0, LocalDateTime.now().plusDays(30), "[1,2]");
        when(mcpTokenMapper.selectOne(any())).thenReturn(token);
        when(userService.isUserEnabled(1L)).thenReturn(false);
        assertNull(mcpTokenService.validateToken("bmcp_abc"));
    }

    @Test
    void validateToken_returnsAuthResult() {
        McpToken token = token(1L, 0, LocalDateTime.now().plusDays(30), "[1,2]");
        when(mcpTokenMapper.selectOne(any())).thenReturn(token);
        when(userService.isUserEnabled(1L)).thenReturn(true);
        UserVO userVO = new UserVO();
        userVO.setId(1L);
        userVO.setUsername("tester");
        when(userService.getUserById(1L)).thenReturn(userVO);
        McpAuthResult auth = mcpTokenService.validateToken("bmcp_abc");
        assertNotNull(auth);
        assertEquals(9L, auth.getTokenId());
        assertEquals(1L, auth.getUserId());
        assertEquals("tester", auth.getUsername());
        assertEquals(Set.of(1L, 2L), auth.getLedgerIds());
        assertEquals(McpAuthResult.SCOPE_READ, auth.getScope());
        assertTrue(auth.isLedgerAuthorized(1L));
        assertTrue(!auth.isLedgerAuthorized(3L));
        assertTrue(!auth.isRemarkAllowed());
    }

    // ==================== 复核（每次工具调用入口/出站前） ====================

    @Test
    void revalidateToken_returnsNullForUnknown() {
        when(mcpTokenMapper.selectById(999L)).thenReturn(null);
        assertNull(mcpTokenService.revalidateToken(999L));
    }

    @Test
    void revalidateToken_returnsNullForRevoked() {
        when(mcpTokenMapper.selectById(9L)).thenReturn(token(1L, 1, LocalDateTime.now().plusDays(30), "[1,2]"));
        assertNull(mcpTokenService.revalidateToken(9L));
    }

    @Test
    void revalidateToken_returnsNullForExpired() {
        when(mcpTokenMapper.selectById(9L)).thenReturn(token(1L, 0, LocalDateTime.now().minusDays(1), "[1,2]"));
        assertNull(mcpTokenService.revalidateToken(9L));
    }

    @Test
    void revalidateToken_returnsNullWhenUserDisabled() {
        when(mcpTokenMapper.selectById(9L)).thenReturn(token(1L, 0, LocalDateTime.now().plusDays(30), "[1,2]"));
        when(userService.isUserEnabled(1L)).thenReturn(false);
        assertNull(mcpTokenService.revalidateToken(9L));
    }

    @Test
    void revalidateToken_returnsFreshAuth() {
        when(mcpTokenMapper.selectById(9L)).thenReturn(token(1L, 0, LocalDateTime.now().plusDays(30), "[1,2]"));
        when(userService.isUserEnabled(1L)).thenReturn(true);
        UserVO userVO = new UserVO();
        userVO.setId(1L);
        userVO.setUsername("tester");
        when(userService.getUserById(1L)).thenReturn(userVO);
        McpAuthResult auth = mcpTokenService.revalidateToken(9L);
        assertNotNull(auth);
        assertEquals(9L, auth.getTokenId());
        assertEquals(Set.of(1L, 2L), auth.getLedgerIds());
    }

    @Test
    void lockAndValidateToken_usesRowLockAndRechecks() {
        when(mcpTokenMapper.selectByIdForUpdate(9L)).thenReturn(token(1L, 0, LocalDateTime.now().plusDays(30), "[1,2]"));
        when(userService.isUserEnabled(1L)).thenReturn(true);
        UserVO userVO = new UserVO();
        userVO.setId(1L);
        userVO.setUsername("tester");
        when(userService.getUserById(1L)).thenReturn(userVO);
        McpAuthResult auth = mcpTokenService.lockAndValidateToken(9L);
        assertNotNull(auth);
        assertEquals(Set.of(1L, 2L), auth.getLedgerIds());
        assertTrue(!auth.isBillCommitAllowed());
        assertTrue(!auth.isBillDraftAllowed());
        verify(mcpTokenMapper).selectByIdForUpdate(9L);
    }

    @Test
    void lockAndValidateToken_returnsNullForRevokedOrExpired() {
        when(mcpTokenMapper.selectByIdForUpdate(9L))
                .thenReturn(token(1L, 1, LocalDateTime.now().plusDays(30), "[1,2]"))
                .thenReturn(token(1L, 0, LocalDateTime.now().minusDays(1), "[1,2]"));
        assertNull(mcpTokenService.lockAndValidateToken(9L));
        assertNull(mcpTokenService.lockAndValidateToken(9L));
    }

    // ==================== 撤销 ====================

    @Test
    void revokeToken_rejectsNonOwnerOrAlreadyRevoked() {
        when(mcpTokenMapper.revokeById(9L, 1L)).thenReturn(0);
        ServiceException ex = assertThrows(ServiceException.class, () -> mcpTokenService.revokeToken(9L));
        assertEquals(ErrorCodeConstants.MCP_TOKEN_NOT_EXISTS.getCode(), ex.getCode());
    }

    @Test
    void revokeToken_success() {
        when(mcpTokenMapper.revokeById(9L, 1L)).thenReturn(1);
        mcpTokenService.revokeToken(9L);
        verify(mcpTokenMapper).revokeById(9L, 1L);
    }

    private McpToken token(Long userId, Integer status, LocalDateTime expiresTime, String ledgerIds) {
        McpToken token = new McpToken();
        token.setId(9L);
        token.setUserId(userId);
        token.setName("测试授权");
        token.setTokenHash("a".repeat(64));
        token.setTokenPrefix("bmcp_ab12");
        token.setLedgerIds(ledgerIds);
        token.setScope(McpAuthResult.SCOPE_READ);
        token.setExpiresTime(expiresTime);
        token.setStatus(status);
        return token;
    }

}
