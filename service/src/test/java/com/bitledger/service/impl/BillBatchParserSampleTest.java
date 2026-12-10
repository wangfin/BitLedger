package com.bitledger.service.impl;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 真实样本离线解析（只读；不复制/不落库）。默认跳过，显式 -Dbitledger.sample.dir=... 时执行。
 */
class BillBatchParserSampleTest {

    @Test
    @EnabledIfSystemProperty(named = "bitledger.sample.dir", matches = ".+")
    void parsesSevenRealSamples() throws Exception {
        Path dir = Path.of(System.getProperty("bitledger.sample.dir"));
        List<Path> files;
        try (var stream = Files.list(dir)) {
            files = stream.filter(p -> p.getFileName().toString().toLowerCase().endsWith(".csv"))
                    .sorted().collect(Collectors.toList());
        }
        assertEquals(7, files.size());
        Map<String, Integer> rowsByType = new HashMap<>();
        int total = 0;
        for (Path file : files) {
            BillBatchParser.Result result = BillBatchParser.parse(Files.readAllBytes(file), "sample-alias");
            rowsByType.merge(result.getSourceType(), result.getRows().size(), Integer::sum);
            total += result.getRows().size();
        }
        assertEquals(3886, total);
        assertEquals(351, rowsByType.get("WECHAT_XLSX"));
        assertEquals(2002, rowsByType.get("ALIPAY_DETAIL"));
        assertEquals(1533, rowsByType.get("ALIPAY_FLOW"));
    }
}
