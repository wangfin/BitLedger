package com.bitledger.mapper.resource;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * 测试辅助：从 classpath 加载 mapper XML 源文本（供无 DB 的 SQL 文本断言）。
 * <p>不启动 Spring/MyBatis 容器，仅读取资源文件；XML 由本模块打包进 classpath。
 */
public final class MapperXmlLoader {

    private MapperXmlLoader() {
    }

    /**
     * 加载 mapper XML 中指定 select 语句体（去掉外层标签与空白）。
     *
     * @param resourcePath classpath 资源路径（如 mapper/StatsMapper.xml）
     * @param selectId     select 语句 id
     * @return 语句体文本（不含 <select> 标签），找不到返回 null
     */
    public static String loadSelectBody(String resourcePath, String selectId) {
        String xml = read(resourcePath);
        if (xml == null) {
            return null;
        }
        String openTag = "<select id=\"" + selectId + "\"";
        int start = xml.indexOf(openTag);
        if (start < 0) {
            return null;
        }
        int bodyStart = xml.indexOf('>', start);
        if (bodyStart < 0) {
            return null;
        }
        int end = xml.indexOf("</select>", bodyStart);
        if (end < 0) {
            return null;
        }
        return xml.substring(bodyStart + 1, end);
    }

    private static String read(String resourcePath) {
        try (InputStream in = MapperXmlLoader.class.getClassLoader().getResourceAsStream(resourcePath)) {
            if (in == null) {
                return null;
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("读取 mapper XML 失败: " + resourcePath, e);
        }
    }

}
