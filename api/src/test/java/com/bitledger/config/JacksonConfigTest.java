package com.bitledger.config;

import com.bitledger.pojo.vo.LedgerVO;
import com.bitledger.utils.CommonResult;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 全局 Long/long JSON 序列化回归测试（Spring 测试上下文真实装配正式 JacksonConfig）。
 * <p>真实失败样本：Snowflake 主键 2092527586858619001（&gt; JS Number.MAX_SAFE_INTEGER），
 * 修复前 Jackson 输出数字，前端解析时精度丢失（四个不同 id 全部截断为 2092527586858619000），
 * 携带该 id 请求返回「账本不存在」。本测试经 Spring 上下文 @Import 正式 JacksonConfig 并获取
 * ObjectMapper，验证：超出安全整数区间的大 Long（含正负）输出为精确字符串、安全区间内的
 * 哨兵/计数（0 等）保持 JSON number、大 ID 列表不碰撞、CommonResult code/data/msg 结构不变。
 * 仅编译期依赖，不新增测试框架。
 */
@SpringJUnitConfig({JacksonConfig.class, JacksonAutoConfiguration.class})
class JacksonConfigTest {

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void formalConfig_registeredInSpringContext() {
        assertNotNull(objectMapper, "Spring 上下文必须装配正式 JacksonConfig 并提供 ObjectMapper");
    }

    @Test
    void snowflakeLong_serializedAsExactString() throws Exception {
        // 真实失败样本：Snowflake id，超过 JS Number.MAX_SAFE_INTEGER（9007199254740991）
        assertEquals("\"2092527586858619001\"", objectMapper.writeValueAsString(2092527586858619001L),
                "超出安全区间的大 Long 必须输出精确字符串，不得截断");
    }

    @Test
    void unsafeBoundary_serializedAsString() throws Exception {
        // 安全区间上界 +1：9007199254740992（> MAX_SAFE_INTEGER）须转字符串
        assertEquals("\"9007199254740992\"", objectMapper.writeValueAsString(9007199254740992L));
        // 安全区间下界 -1：-9007199254740992（< -MAX_SAFE_INTEGER）须转字符串
        assertEquals("\"-9007199254740992\"", objectMapper.writeValueAsString(-9007199254740992L));
    }

    @Test
    void safeBoundary_remainsNumber() throws Exception {
        // 上界 9007199254740991 与下界 -9007199254740991 均在安全区间内，保持 JSON number
        assertEquals("9007199254740991", objectMapper.writeValueAsString(9007199254740991L));
        assertEquals("-9007199254740991", objectMapper.writeValueAsString(-9007199254740991L));
    }

    @Test
    void zeroSentinel_remainsNumber() throws Exception {
        // 安全 Long 哨兵：0 必须保持 JSON number，避免前端严格比较（parentId=0、ledgerId=0）回归
        assertEquals("0", objectMapper.writeValueAsString(0L));
        assertEquals("0", objectMapper.writeValueAsString(0));
    }

    @Test
    void longMinValue_serializedAsExactString() throws Exception {
        // Long.MIN_VALUE 取绝对值会溢出，必须以大小比较判定：输出精确字符串且不等于数值
        assertEquals("\"-9223372036854775808\"", objectMapper.writeValueAsString(Long.MIN_VALUE));
    }

    @Test
    void voList_bigIdsDoNotCollide() throws Exception {
        LedgerVO a = new LedgerVO();
        a.setId(2092527586858619001L);
        a.setName("账本A");
        LedgerVO b = new LedgerVO();
        b.setId(2092527586858619002L);
        b.setName("账本B");
        String json = objectMapper.writeValueAsString(Arrays.asList(a, b));
        // 两个不同 id 必须保持为不同精确字符串（修复前均被截断为同一 2092527586858619000）
        assertTrue(json.contains("\"id\":\"2092527586858619001\""), json);
        assertTrue(json.contains("\"id\":\"2092527586858619002\""), json);
        assertFalse(json.contains("\"id\":2092527586858619001"), json);
        assertFalse(json.contains("\"id\":2092527586858619000"), json);
    }

    @Test
    void commonResult_structurePreserved() throws Exception {
        // 普通响应结构 code/data/msg 不变，仅 data 内超出安全区间的 Long 变字符串
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("id", 2092527586858619003L);
        payload.put("name", "测试");
        CommonResult<Map<String, Object>> result = CommonResult.success(payload);
        String json = objectMapper.writeValueAsString(result);
        assertTrue(json.contains("\"code\":0"), json);
        assertTrue(json.contains("\"msg\":\"\""), json);
        assertTrue(json.contains("\"id\":\"2092527586858619003\""), json);
    }

    @Test
    void longList_bigIdsAsStrings() throws Exception {
        List<Long> ids = Arrays.asList(2092527586858619004L, 2092527586858619005L);
        assertEquals("[\"2092527586858619004\",\"2092527586858619005\"]",
                objectMapper.writeValueAsString(ids));
    }
}
