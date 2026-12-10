package com.bitledger.controller;

import com.bitledger.pojo.bo.McpTokenBO;
import com.bitledger.pojo.vo.McpTokenCreateVO;
import com.bitledger.pojo.vo.McpTokenVO;
import com.bitledger.service.McpTokenService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * MCP 授权 Token 管理 Controller（登录态 JWT 保护；管理授权元数据，不属于 Agent 财务写工具；
 * bill_draft 仅批量草稿建议；bill_structured_exception 为显式风险同意 + 独立开关下的合并型日常账单委托）
 * <p>普通 REST 不接受 MCP Token：本控制器走既有 AuthInterceptor（Hutool JWT），
 * MCP Token 为高熵随机串非 JWT，无法通过 JWT 校验。
 */
@Tag(name = "MCP 授权管理")
@RestController
@RequestMapping("/user/mcp-token")
public class McpTokenController {

    @Resource
    private McpTokenService mcpTokenService;

    @PostMapping("/create")
    @Operation(summary = "创建 MCP 授权 Token（Token 明文仅返回一次，服务端只存摘要；绑定明确账本快照，不自动授权未来账本；"
            + "金融写作用域需对应独立开关启用且显式 riskConsent=true；bill_import 已停止新签）")
    public McpTokenCreateVO create(@Valid @RequestBody McpTokenBO bo) {
        return mcpTokenService.createToken(bo);
    }

    @GetMapping("/list")
    @Operation(summary = "获得当前用户 MCP 只读授权列表（不含 Token 明文，仅摘要前缀）")
    public List<McpTokenVO> list() {
        return mcpTokenService.listTokens();
    }

    @DeleteMapping("/revoke")
    @Operation(summary = "撤销 MCP 只读授权（撤销后 Token 立即失效，无法恢复）")
    public Boolean revoke(@RequestParam("id") Long id) {
        mcpTokenService.revokeToken(id);
        return true;
    }

}
