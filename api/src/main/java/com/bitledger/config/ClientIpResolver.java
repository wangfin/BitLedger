package com.bitledger.config;

import jakarta.servlet.http.HttpServletRequest;

import java.util.regex.Pattern;

/**
 * 客户端 IP 解析（认证审计与登录限流使用）
 * <p>信任边界（与当前部署拓扑一致）：
 * <ul>
 *   <li>生产 Nginx 反代到仅监听回环地址的后端（见上线部署文档 {@code server.address: 127.0.0.1}）。</li>
 *   <li><b>只有对端为回环地址（Nginx 同机反代）时才信任代理头</b>；非回环直连一律取 {@code getRemoteAddr()}，
 *       避免后端误暴露时客户端自带头伪造 IP。</li>
 *   <li>{@code X-Real-IP} 由 Nginx 以 {@code $remote_addr} 覆盖写入，客户端自带值不生效，优先采用。</li>
 *   <li>{@code X-Forwarded-For} 使用 {@code $proxy_add_x_forwarded_for} 追加：最左段可能来自客户端伪造，
 *       因此从右向左取第一个合法 IP（最近一层代理写入的地址），不取最左段。</li>
 *   <li>无代理头时回退 {@code getRemoteAddr()}。</li>
 * </ul>
 * 若未来增加 CDN、多级代理或把 Nginx 移到其它主机/容器，需要按实际拓扑重新定义可信对端与跳数，不能沿用本实现。
 */
public final class ClientIpResolver {

    /**
     * 仅接受 IPv6 字面量字符，不接受主机名/zone id，避免触发 DNS 解析与任意日志内容
     */
    private static final Pattern IPV6_LITERAL = Pattern.compile("^[0-9A-Fa-f:.]+$");

    private static final int MAX_IP_LENGTH = 45;

    private ClientIpResolver() {
    }

    /**
     * 解析客户端 IP；无法解析时返回 null（限流跳过 IP 维度，审计记录为 -）
     *
     * @param request 当前请求（可为 null）
     * @return 合法 IP 字面量或 null
     */
    public static String resolve(HttpServletRequest request) {
        if (request == null) {
            return null;
        }
        String remoteAddr = normalize(request.getRemoteAddr());
        // 只信任同机 Nginx 反代写入的头；非回环直连不读取客户端可伪造的头
        if (!isLoopback(remoteAddr)) {
            return remoteAddr;
        }
        String realIp = normalize(request.getHeader("X-Real-IP"));
        if (realIp != null) {
            return realIp;
        }
        String forwardedFor = request.getHeader("X-Forwarded-For");
        if (forwardedFor != null) {
            String[] parts = forwardedFor.split(",");
            for (int i = parts.length - 1; i >= 0; i--) {
                String candidate = normalize(parts[i]);
                if (candidate != null) {
                    return candidate;
                }
            }
        }
        return remoteAddr;
    }

    private static boolean isLoopback(String remoteAddr) {
        return "127.0.0.1".equals(remoteAddr)
                || "::1".equals(remoteAddr)
                || "0:0:0:0:0:0:0:1".equals(remoteAddr);
    }

    private static String normalize(String raw) {
        if (raw == null) {
            return null;
        }
        String value = raw.strip();
        if (value.isEmpty() || value.length() > MAX_IP_LENGTH || !isIpLiteral(value)) {
            return null;
        }
        return value;
    }

    private static boolean isIpLiteral(String value) {
        if (value.indexOf(':') >= 0) {
            // IPv6（含压缩写法和 IPv4 映射）：至少两个冒号，只允许十六进制/点/冒号
            long colons = value.chars().filter(c -> c == ':').count();
            return colons >= 2 && IPV6_LITERAL.matcher(value).matches();
        }
        String[] parts = value.split("\\.", -1);
        if (parts.length != 4) {
            return false;
        }
        for (String part : parts) {
            if (part.isEmpty() || part.length() > 3) {
                return false;
            }
            for (int i = 0; i < part.length(); i++) {
                if (!Character.isDigit(part.charAt(i))) {
                    return false;
                }
            }
            if (Integer.parseInt(part) > 255) {
                return false;
            }
        }
        return true;
    }

}
