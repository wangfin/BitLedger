package com.bitledger.mapper;

import com.bitledger.pojo.McpToken;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * MCP 只读授权 Token Mapper
 */
@Mapper
public interface McpTokenMapper extends BaseMapperX<McpToken> {

    /**
     * 撤销授权（CAS：仅当授权仍启用、未删除且属于当前用户时撤销；影响行数 0 表示不存在/已撤销/非本人）
     *
     * @param id     授权编号
     * @param userId 当前用户编号
     * @return 影响行数，1 表示撤销成功，0 表示条件不满足
     */
    @Update("UPDATE system_mcp_token SET status = 1, revoked_time = now(), update_time = now() "
            + "WHERE id = #{id} AND user_id = #{userId} AND status = 0 AND deleted = 0")
    int revokeById(@Param("id") Long id, @Param("userId") Long userId);

    /**
     * 更新最近使用时间（请求鉴权成功后调用；时间列非余额类数值，无需并发算术）
     *
     * @param id 授权编号
     * @return 影响行数
     */
    @Update("UPDATE system_mcp_token SET last_used_time = now(), update_time = now() "
            + "WHERE id = #{id} AND status = 0 AND deleted = 0")
    int updateLastUsedTime(@Param("id") Long id);

    /**
     * 锁定授权行（仅金融写准入使用：撤销 UPDATE 会在此行锁上等待，形成「撤销先完成→不准入 / 已准入→撤销等待」线性边界）
     *
     * @param id 授权编号
     * @return 授权记录；不存在/已删除返回 null
     */
    @Select("SELECT * FROM system_mcp_token WHERE id = #{id} AND deleted = 0 FOR UPDATE")
    McpToken selectByIdForUpdate(@Param("id") Long id);

}
