package com.bitledger.pojo.bo;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

/**
 * MCP 只读授权 创建 入参对象
 */
@Data
public class McpTokenBO {

    /**
     * 授权名称（用户自定义备注，用于列表识别）
     */
    @NotBlank(message = "授权名称不能为空")
    @Size(max = 64, message = "授权名称长度不能超过 64 个字符")
    private String name;

    /**
     * 授权账本编号列表（至少 1 个；创建时逐一校验归属当前用户；不自动授权未来新建账本）
     */
    @NotEmpty(message = "至少选择一个授权账本")
    private List<Long> ledgerIds;

    /**
     * 授权作用域（两档签发只接受 read / write；旧 9 种 scope 已停止新签，仅既有 Token 执行兼容）
     */
    @NotBlank(message = "授权作用域不能为空")
    private String scope;

    /**
     * 备注出站开关（两档签发必填；null 明确拒绝，避免缓存旧前端静默签发）。
     * <p>只控制备注原文出站，不解除草稿/来源核对/回执脱敏。
     */
    private Boolean includeRemark;

    /**
     * 风险同意（可选；金融写作用域必须为 true，旧入参不传保持兼容）
     */
    private Boolean riskConsent;

    /**
     * 过期天数（1~3650，可空；空表示永不过期）
     */
    @NotNull(message = "过期天数不能为空")
    @jakarta.validation.constraints.Min(value = 1, message = "过期天数最小值为 1")
    @jakarta.validation.constraints.Max(value = 3650, message = "过期天数最大值为 3650")
    private Integer expiresDays;

}
