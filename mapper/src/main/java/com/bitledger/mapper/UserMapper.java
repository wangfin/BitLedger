package com.bitledger.mapper;

import com.bitledger.pojo.User;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

/**
 * 系统用户 Mapper
 */
@Mapper
public interface UserMapper extends BaseMapperX<User> {

    /**
     * 原子更新当前用户的主题（A/B/C/D/E）
     *
     * @param id    用户编号
     * @param theme 主题值（A/B/C/D/E）
     * @return 影响行数，0 表示用户不存在
     */
    @Update("UPDATE system_user SET theme = #{theme}, update_time = now() WHERE id = #{id} AND deleted = 0")
    int updateTheme(@Param("id") Long id, @Param("theme") String theme);

    /**
     * 原子更新当前用户昵称。
     *
     * @param id 用户编号
     * @param nickname 已校验的昵称
     * @return 影响行数，0 表示用户不存在、已禁用或已删除
     */
    @Update("UPDATE system_user SET nickname = #{nickname}, update_time = now() "
            + "WHERE id = #{id} AND status = 0 AND deleted = 0")
    int updateNickname(@Param("id") Long id, @Param("nickname") String nickname);

    /**
     * 并发安全修改密码（CAS）：仅当原密码 hash 仍一致、账号未禁用且未删除时更新为新密码。
     * <p>密码已被他人修改 / 账号被禁用 / 已删除时影响行数为 0，由 Service 抛并发冲突业务错误。
     *
     * @param id              用户编号
     * @param oldPasswordHash 原密码的 BCrypt hash（CAS 比对条件）
     * @param newPasswordHash 新密码的 BCrypt hash
     * @return 影响行数，1 表示更新成功，0 表示条件不满足（并发冲突/禁用/已删除）
     */
    @Update("UPDATE system_user SET password = #{newPasswordHash}, update_time = now() "
            + "WHERE id = #{id} AND password = #{oldPasswordHash} AND status = 0 AND deleted = 0")
    int updatePasswordIfUnchanged(@Param("id") Long id, @Param("oldPasswordHash") String oldPasswordHash,
                                  @Param("newPasswordHash") String newPasswordHash);

}
