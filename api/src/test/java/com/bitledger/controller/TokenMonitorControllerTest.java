package com.bitledger.controller;

import com.bitledger.pojo.vo.TokenMonitorSnapshotVO;
import com.bitledger.service.LoginUserContext;
import com.bitledger.service.TokenMonitorService;
import com.bitledger.utils.CommonResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Token Monitor Controller 契约测试
 * <p>验证：
 * <ul>
 *   <li>snapshot 响应带 `Cache-Control: no-store, private` 与 `Pragma: no-cache`；</li>
 *   <li>snapshot 仍返回统一 CommonResult（success code=0 + data）；</li>
 *   <li>snapshot 调用 service.getSnapshot()，access 调用 hasAccess()。</li>
 * </ul>
 */
class TokenMonitorControllerTest {

    private TokenMonitorController controller;
    private TokenMonitorService tokenMonitorService;

    @BeforeEach
    void setUp() {
        tokenMonitorService = mock(TokenMonitorService.class);
        controller = new TokenMonitorController();
        inject(controller, "tokenMonitorService", tokenMonitorService);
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

    @Test
    void access_returnsServiceHasAccess() {
        LoginUserContext.set(new LoginUserContext.LoginUser(1L, "admin"));
        when(tokenMonitorService.hasAccess("admin")).thenReturn(true);
        CommonResult<Boolean> result = controller.access();
        assertNotNull(result);
        assertEquals(0, result.getCode());
        assertTrue(result.getData());
        verify(tokenMonitorService).hasAccess("admin");
    }

    @Test
    void snapshot_setsNoStoreCacheHeaders_andCommonResultBody() {
        TokenMonitorSnapshotVO vo = new TokenMonitorSnapshotVO();
        vo.setUpdatedAt("2026-09-06T08:00:00.000Z");
        when(tokenMonitorService.getSnapshot()).thenReturn(vo);

        ResponseEntity<CommonResult<TokenMonitorSnapshotVO>> response = controller.snapshot();

        assertNotNull(response);
        // 缓存头
        assertEquals("no-store, private", response.getHeaders().getFirst(HttpHeaders.CACHE_CONTROL));
        assertEquals("no-cache", response.getHeaders().getFirst(HttpHeaders.PRAGMA));
        // 统一 CommonResult 结构
        assertNotNull(response.getBody());
        assertEquals(0, response.getBody().getCode());
        assertSame(vo, response.getBody().getData());
        verify(tokenMonitorService).getSnapshot();
    }

    @Test
    void snapshot_serviceCalledOnce() {
        when(tokenMonitorService.getSnapshot()).thenReturn(new TokenMonitorSnapshotVO());
        controller.snapshot();
        verify(tokenMonitorService).getSnapshot();
    }
}
