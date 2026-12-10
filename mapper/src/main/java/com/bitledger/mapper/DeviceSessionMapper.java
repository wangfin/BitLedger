package com.bitledger.mapper;

import com.bitledger.pojo.DeviceSession;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

/**
 * 可信设备会话 Mapper
 */
@Mapper
public interface DeviceSessionMapper extends BaseMapperX<DeviceSession> {

    /**
     * 并发安全的 secret 轮换（CAS）：
     * 仅当旧 secretHash 仍存在、会话属于指定用户、未撤销（revoked_time IS NULL）且未过期时，
     * 将 secretHash 原子替换为新值并更新使用时间。
     *
     * @param id            会话编号
     * @param userId        用户编号（防越权）
     * @param oldSecretHash 旧 secret 的 SHA-256
     * @param newSecretHash 新 secret 的 SHA-256
     * @return 影响行数，1 表示轮换成功，0 表示条件不满足（并发已轮换/过期/撤销）
     */
    @Update("UPDATE system_device_session SET secret_hash = #{newSecretHash}, last_used_time = now(), update_time = now() "
            + "WHERE id = #{id} AND user_id = #{userId} AND secret_hash = #{oldSecretHash} "
            + "AND deleted = 0 AND expires_time > now() AND revoked_time IS NULL")
    int rotateSecretIfActive(@Param("id") Long id, @Param("userId") Long userId,
                             @Param("oldSecretHash") String oldSecretHash, @Param("newSecretHash") String newSecretHash);

    /**
     * 逻辑撤销会话（登出/关闭设备验证）：写撤销时间
     *
     * @param id     会话编号
     * @param userId 用户编号（防越权）
     * @return 影响行数
     */
    @Update("UPDATE system_device_session SET revoked_time = now(), update_time = now() "
            + "WHERE id = #{id} AND user_id = #{userId} AND deleted = 0")
    int revoke(@Param("id") Long id, @Param("userId") Long userId);

    /**
     * 条件撤销仍指向旧 secretHash 的活动会话，避免旧快照撤销已轮换设备。
     * @param id 设备会话编号
     * @param userId 所属用户
     * @param secretHash 当前 Cookie 派生哈希
     * @return 影响行数；仅当前活动版本匹配时为 1
     */
    @Update("UPDATE system_device_session SET revoked_time = now(), update_time = now() "
            + "WHERE id = #{id} AND user_id = #{userId} AND secret_hash = #{secretHash} "
            + "AND deleted = 0 AND revoked_time IS NULL")
    int revokeIfActiveHash(@Param("id") Long id, @Param("userId") Long userId, @Param("secretHash") String secretHash);

    /**
     * 逻辑撤销某用户全部会话（关闭设备验证）：写撤销时间
     *
     * @param userId 用户编号
     * @return 影响行数
     */
    @Update("UPDATE system_device_session SET revoked_time = now(), update_time = now() "
            + "WHERE user_id = #{userId} AND deleted = 0")
    int revokeAllByUserId(@Param("userId") Long userId);

}
