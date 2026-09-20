package com.bitledger.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.bitledger.pojo.DashboardCard;
import org.apache.ibatis.annotations.Mapper;

/**
 * 首页数据小卡片配置 Mapper
 */
@Mapper
public interface DashboardCardMapper extends BaseMapper<DashboardCard> {
}
