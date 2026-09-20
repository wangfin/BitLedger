package com.bitledger.config;

import com.bitledger.pojo.bo.BillBO;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.exc.InvalidFormatException;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * BillBO.billTime 局部 Jackson 反序列化兼容性回归测试。
 * <p>真实隔离联调证据：前端 DateTimePicker 首次创建提交空格格式
 * {@code yyyy-MM-dd HH:mm:ss}，后端默认仅接受 ISO {@code yyyy-MM-dd'T'HH:mm:ss}，
 * 空格格式 POST /bill/create 返回参数 400；编辑回填为 T 格式。
 * <p>本测试通过真实 ObjectMapper（含 JavaTimeModule）验证两种格式均可解析，
 * 非法/缺秒/结构错误格式仍走 Jackson 失败路径（返回 400 由全局异常处理）。
 * 仅编译期依赖（knife4j provided + jsr310），不新增测试框架。
 */
class BillBOTimeDeserializerTest {

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .findAndRegisterModules();

    private static final LocalDateTime EXPECTED = LocalDateTime.of(2026, 9, 14, 21, 30, 45);

    private static LocalDateTime deserialize(String json) throws Exception {
        BillBO bo = MAPPER.readValue(json, BillBO.class);
        return bo.getBillTime();
    }

    @Test
    void spaceFormat_deserializes() throws Exception {
        // DateTimePicker 首次创建提交的空格格式
        assertEquals(EXPECTED, deserialize("{\"billTime\":\"2026-09-14 21:30:45\"}"));
    }

    @Test
    void isoFormat_deserializes() throws Exception {
        // 编辑回填的 ISO T 格式
        assertEquals(EXPECTED, deserialize("{\"billTime\":\"2026-09-14T21:30:45\"}"));
    }

    @Test
    void jacksonIsoMillisAndNanos_stillAccepted() throws Exception {
        // 兼容 Jackson 自带 ISO 秒/毫秒/纳秒长度变体（不破坏既有能力）
        assertEquals(EXPECTED, deserialize("{\"billTime\":\"2026-09-14T21:30:45.000\"}"));
        assertEquals(EXPECTED, deserialize("{\"billTime\":\"2026-09-14T21:30:45.000000\"}"));
        assertEquals(EXPECTED, deserialize("{\"billTime\":\"2026-09-14T21:30:45.000000000\"}"));
    }

    @Test
    void invalidText_rejected() {
        // 非法文本 / 非秒精度 / 结构错误均不得解析成功
        assertInvalid("{\"billTime\":\"abc\"}");
        assertInvalid("{\"billTime\":\"2026-09-14 21:30\"}");
        assertInvalid("{\"billTime\":\"2026-09-14T21:30\"}");
        assertInvalid("{\"billTime\":\"2026-9-14 21:30:45\"}");
        assertInvalid("{\"billTime\":\"2026-13-14 21:30:45\"}");
        assertInvalid("{\"billTime\":\"2026-09-14 25:30:45\"}");
        assertInvalid("{\"billTime\":\"2026-09-14/21:30:45\"}");
    }

    @Test
    void nonString_rejected() {
        // 非字符串（对象/数组）走 Jackson 失败路径
        assertInvalid("{\"billTime\":{}}");
        assertInvalid("{\"billTime\":[]}");
    }

    private static void assertInvalid(String json) {
        Exception ex = assertThrows(Exception.class, () -> deserialize(json),
                "非法 billTime 必须反序列化失败: " + json);
        assertTrue(ex instanceof InvalidFormatException,
                "非法 billTime 应由 Jackson InvalidFormatException 承载（走现有 400 路径）: " + json);
    }
}
