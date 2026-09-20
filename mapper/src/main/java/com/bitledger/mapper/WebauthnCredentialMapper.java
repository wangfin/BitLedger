package com.bitledger.mapper;

import com.bitledger.pojo.WebauthnCredential;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

/**
 * WebAuthn 平台认证凭据 Mapper
 */
@Mapper
public interface WebauthnCredentialMapper extends BaseMapperX<WebauthnCredential> {

    /**
     * 原子更新凭据签名计数器（CAS：仅当 newCount 严格大于当前 signature_count 时才更新）
     *
     * @param id       凭据编号
     * @param newCount 新的签名计数器值
     * @return 影响行数，1 表示更新成功，0 表示不存在 / 已撤销 / 计数器未增大（回退或持平）
     */
    @Update("UPDATE system_webauthn_credential SET signature_count = #{newCount}, last_used_time = now(), update_time = now() "
            + "WHERE id = #{id} AND deleted = 0 AND status = 0 AND signature_count < #{newCount}")
    int updateSignatureCountIfGreater(@Param("id") Long id, @Param("newCount") long newCount);

    /**
     * 逻辑撤销凭据及其所有关联会话（关闭设备验证）
     *
     * @param id 凭据编号
     * @return 影响行数
     */
    @Update("UPDATE system_webauthn_credential SET status = 1, revoked_time = now(), update_time = now() "
            + "WHERE id = #{id} AND deleted = 0")
    int revoke(@Param("id") Long id);

}
