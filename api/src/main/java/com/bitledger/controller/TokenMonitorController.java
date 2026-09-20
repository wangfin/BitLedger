package com.bitledger.controller;

import com.bitledger.pojo.vo.TokenMonitorSnapshotVO;
import com.bitledger.service.LoginUserContext;
import com.bitledger.service.TokenMonitorService;
import com.bitledger.utils.CommonResult;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import static com.bitledger.utils.CommonResult.success;

/**
 * Token Monitor Controller（仅浏览器 H5 使用；上游由服务端代理读取，浏览器只带 BitLedger JWT）
 */
@Tag(name = "Token Monitor 监控")
@RestController
@RequestMapping("/token-monitor")
public class TokenMonitorController {

    @Resource
    private TokenMonitorService tokenMonitorService;

    @GetMapping("/access")
    @Operation(summary = "当前用户是否有权访问 Token Monitor")
    public CommonResult<Boolean> access() {
        return success(tokenMonitorService.hasAccess(LoginUserContext.getUsername()));
    }

    @GetMapping("/snapshot")
    @Operation(summary = "获取 Token Monitor 用量/额度快照")
    public ResponseEntity<CommonResult<TokenMonitorSnapshotVO>> snapshot() {
        // 快照含授权用户专属聚合数据：禁止浏览器/代理缓存（SW 也排除 /api），
        // 保持统一 CommonResult 响应结构
        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store, private")
                .header(HttpHeaders.PRAGMA, "no-cache")
                .body(success(tokenMonitorService.getSnapshot()));
    }

}
