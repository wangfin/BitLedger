package com.bitledger.config;

import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.databind.JsonSerializer;
import com.fasterxml.jackson.databind.SerializerProvider;
import org.springframework.boot.autoconfigure.jackson.Jackson2ObjectMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.io.IOException;

/**
 * Jackson 全局配置
 * <p>仅当 Long/long 超出 JavaScript 安全整数区间 [-9007199254740991, 9007199254740991]
 * （JS Number.MAX_SAFE_INTEGER）时序列化为 JSON 字符串，安全范围内保持 JSON number。
 * <p>真实失败样本：/api/ledger/list 返回四个不同账本，Snowflake 主键超过 JS 安全整数，
 * 修复前 Jackson 输出数字，浏览器侧四个 id 均被截断为同一个 2092527586858619000，
 * 携带该 id 请求返回「账本不存在」。安全范围内的哨兵/计数（parentId=0、ledgerId=0、
 * PageResult.total 等）保持数字，避免前端严格比较回归。
 */
@Configuration
public class JacksonConfig {

    /** JavaScript Number.MAX_SAFE_INTEGER */
    private static final long MAX_SAFE_LONG = 9007199254740991L;

    /**
     * 全局 Long/long 序列化定制器（仅序列化方向，反序列化仍按 Long 接收，兼容 GET query / JSON body 传 id）
     */
    @Bean
    public Jackson2ObjectMapperBuilderCustomizer longToStringCustomizer() {
        return builder -> builder
                .serializerByType(Long.class, safeLongSerializer())
                .serializerByType(Long.TYPE, safeLongSerializer());
    }

    /**
     * 仅当 Long/long 超出 JS 安全整数区间 [-2^53+1, 2^53-1] 时输出 JSON 字符串，
     * 安全范围内保持 JSON number。
     * <p>使用大小比较而非 abs，避免 Long.MIN_VALUE 取绝对值溢出（-9223372036854775808
     * 超出安全区间下限，须输出精确字符串）。
     */
    private static JsonSerializer<Long> safeLongSerializer() {
        return new JsonSerializer<Long>() {
            @Override
            public void serialize(Long value, JsonGenerator gen, SerializerProvider serializers)
                    throws IOException {
                if (value > MAX_SAFE_LONG || value < -MAX_SAFE_LONG) {
                    gen.writeString(value.toString());
                } else {
                    gen.writeNumber(value);
                }
            }
        };
    }
}
