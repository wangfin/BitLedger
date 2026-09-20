package com.bitledger.service.impl;

import com.bitledger.utils.AiJsonUtils;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * AI 日志隐私收敛回归测试（最终 review 阻断）
 * <p>两个层面：
 * <ol>
 *   <li>单元断言 {@link AiJsonUtils#safeRespMetadata} 只输出长度 + 不可逆摘要，绝不输出正文；</li>
 *   <li>静态断言 4 个 AI Service 的解析/失败日志不再把响应正文（StrUtil.trim(aiResponse)）当日志参数，统一走 safeRespMetadata。</li>
 * </ol>
 * <p>限制：源码文本断言属结构级验证，真实日志输出仍属运行时行为，需运行时联调确认。
 */
class AiLogPrivacyTest {

    private static final List<String> AI_SERVICE_SOURCES = List.of(
            "src/main/java/com/bitledger/service/impl/AiQueryServiceImpl.java",
            "src/main/java/com/bitledger/service/impl/AiBillClassifyServiceImpl.java",
            "src/main/java/com/bitledger/service/impl/AiPurifyServiceImpl.java",
            "src/main/java/com/bitledger/service/impl/AiOcrServiceImpl.java"
    );

    @Test
    void safeRespMetadata_onlyLengthAndDigest_neverBody() {
        String body = "{\"remark\":\"用户隐私备注\",\"merchant\":\"隐私商户\"}";
        String meta = AiJsonUtils.safeRespMetadata(body);
        assertNotNull(meta);
        // 只含长度 + 摘要
        assertTrue(meta.startsWith("len=" + body.length() + " sha256="), "必须输出响应长度");
        assertTrue(meta.length() > "len=".length() + " sha256=".length(), "必须含摘要");
        // 绝不包含正文
        assertFalse(meta.contains("用户隐私备注"), "不得输出响应正文");
        assertFalse(meta.contains("隐私商户"), "不得输出响应正文");
        assertFalse(meta.contains("remark"), "不得输出响应正文字段");
        // 摘要为十六进制 64 位
        String digest = meta.substring(meta.indexOf("sha256=") + "sha256=".length());
        assertTrue(digest.matches("[0-9a-f]{64}"), "SHA-256 摘要应为 64 位十六进制小写");
    }

    @Test
    void safeRespMetadata_null_safe() {
        String meta = AiJsonUtils.safeRespMetadata(null);
        assertNotNull(meta);
        assertTrue(meta.startsWith("len=0 sha256="), "null 输入应安全输出 len=0");
    }

    @Test
    void safeRespMetadata_digestIsIrreversibleAndStable() {
        String body = "同一响应正文";
        String m1 = AiJsonUtils.safeRespMetadata(body);
        String m2 = AiJsonUtils.safeRespMetadata(body);
        assertEquals(extractDigest(m1), extractDigest(m2), "同一内容摘要应稳定");
        // 不同内容摘要不同（不可逆散列，无法还原正文）
        String m3 = AiJsonUtils.safeRespMetadata(body + "x");
        assertNotEquals(extractDigest(m1), extractDigest(m3), "内容变化摘要应变化");
    }

    @Test
    void aiServices_parseFailureLog_noResponseBodyArgument() throws Exception {
        // 静态断言：4 个 AI Service 源码中所有含响应正文的日志行不得把响应正文（aiResponse）直接作为日志参数；
        // 解析失败日志必须走 AiJsonUtils.safeRespMetadata 输出安全元数据。
        for (String sourcePath : AI_SERVICE_SOURCES) {
            String source = new String(Files.readAllBytes(Path.of(sourcePath)), StandardCharsets.UTF_8);
            for (String line : source.split("\n")) {
                // 只检查日志行（含 resp= 参数占位且是 log 调用）
                if (line.contains("resp=") && line.contains("log.")) {
                    assertFalse(line.contains("StrUtil.trim(aiResponse)"),
                            sourcePath + " 日志不得把响应正文直接作为参数: " + line.trim());
                    assertTrue(line.contains("AiJsonUtils.safeRespMetadata(aiResponse)"),
                            sourcePath + " 解析失败日志必须走 safeRespMetadata: " + line.trim());
                }
            }
        }
    }

    @Test
    void aiServices_aiDerivedValueLogs_safeRespMetadataOnly() throws Exception {
        // 静态断言：AiQueryServiceImpl 中来自 AI 响应/用户文本派生的值（分类名、type、timeRange）不得原文输出为日志参数，
        // 必须统一走 AiJsonUtils.safeRespMetadata（长度 + 不可逆摘要）。
        String source = new String(Files.readAllBytes(Path.of("src/main/java/com/bitledger/service/impl/AiQueryServiceImpl.java")),
                StandardCharsets.UTF_8);
        // 分类名未匹配日志（可能跨多行）：整条日志语句必须走 safeRespMetadata，不得原文传 rawCategoryName
        int catIdx = source.indexOf("分类名未匹配账本");
        assertTrue(catIdx >= 0, "必须存在分类名未匹配日志");
        String catStmt = statementOf(source, catIdx);
        assertTrue(catStmt.contains("safeRespMetadata(rawCategoryName)"),
                "AI 派生的分类名必须走 safeRespMetadata: " + catStmt.trim());
        assertFalse(catStmt.contains("rawCategoryName,"),
                "不得把 AI 派生的分类名原文作为日志参数: " + catStmt.trim());
        // type 非法日志
        int typeIdx = source.indexOf("type 非法");
        assertTrue(typeIdx >= 0, "必须存在 type 非法日志");
        String typeStmt = statementOf(source, typeIdx);
        assertTrue(typeStmt.contains("safeRespMetadata(str)"),
                "AI 派生的 type 必须走 safeRespMetadata: " + typeStmt.trim());
        assertFalse(typeStmt.contains("ledgerId, str)"),
                "不得把 AI 派生的 type 原文作为日志参数: " + typeStmt.trim());
        // timeRange 非法日志
        int rangeIdx = source.indexOf("timeRange 非法");
        assertTrue(rangeIdx >= 0, "必须存在 timeRange 非法日志");
        String rangeStmt = statementOf(source, rangeIdx);
        assertTrue(rangeStmt.contains("safeRespMetadata(str)"),
                "AI 派生的 timeRange 必须走 safeRespMetadata: " + rangeStmt.trim());
        assertFalse(rangeStmt.contains("ledgerId, str)"),
                "不得把 AI 派生的 timeRange 原文作为日志参数: " + rangeStmt.trim());
    }

    /**
     * 从源文本中截取包含给定索引的整条日志语句（从索引到最近的分号/语句结束），跨行安全。
     */
    private static String statementOf(String source, int from) {
        int end = source.indexOf(");", from);
        return end < 0 ? source.substring(from) : source.substring(from, end + 2);
    }

    private static String extractDigest(String meta) {
        return meta.substring(meta.indexOf("sha256=") + "sha256=".length());
    }
}