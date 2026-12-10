package com.bitledger.pojo.vo;

import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 可信设备建立 出参对象（register/trust verify 成功后返回）
 * <p>仅返回需要写入 Cookie 的明文 secret 与过期时间，不暴露其他设备信息。
 */
@Data
public class DeviceTrustResultVO {

    /**
     * 可信设备 Cookie 明文 secret（>=256bit 随机，仅本次响应下发，服务端只存 SHA-256）
     */
    @JsonIgnore
    private String cookieValue;

    /**
     * 会话绝对过期时间（30 天，不滑动）
     */
    private LocalDateTime expiresTime;

    /** logout 用途的可信设备撤销 proof。 */
    private String deviceRevokeProof;

}
