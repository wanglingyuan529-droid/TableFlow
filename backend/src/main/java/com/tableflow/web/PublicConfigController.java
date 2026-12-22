package com.tableflow.web;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

@RestController
@RequestMapping("/api")
public class PublicConfigController {

    private final RestaurantEventStream events;
    private final InetAddress bindAddress;
    private final URI configuredOrigin;

    public PublicConfigController(RestaurantEventStream events,
                                  @Value("${server.address}") InetAddress bindAddress,
                                  @Value("${tableflow.public-origin:}") String publicOrigin) {
        this.events = events;
        this.bindAddress = bindAddress;
        this.configuredOrigin = parseOrigin(publicOrigin);
    }

    @GetMapping(value = "/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<SseEmitter> events() {
        return ResponseEntity.ok().header("X-Accel-Buffering", "no").body(events.subscribe());
    }

    @GetMapping("/public-config")
    public PublicConfig publicConfig(HttpServletRequest request) {
        if (configuredOrigin != null) {
            return new PublicConfig(configuredOrigin.resolve("/customer").toASCIIString());
        }
        InetAddress address = bindAddress;
        if (bindAddress.isAnyLocalAddress()) {
            address = localAddress(request.getLocalAddr());
            if (!usable(address)) {
                address = discoverAddress();
            }
        }
        if (!usable(address)) {
            return new PublicConfig(null);
        }
        String host = address.getHostAddress().split("%", 2)[0];
        try {
            URI url = new URI(request.isSecure() ? "https" : "http", null, host, request.getLocalPort(),
                    "/customer", null, null);
            return new PublicConfig(url.toASCIIString());
        } catch (URISyntaxException invalidAddress) {
            return new PublicConfig(null);
        }
    }

    private static URI parseOrigin(String value) {
        if (value.isBlank()) {
            return null;
        }
        URI origin = URI.create(value.strip());
        String scheme = origin.getScheme();
        String host = origin.getHost();
        String path = origin.getRawPath();
        if ((!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme))
                || host == null || origin.getRawUserInfo() != null || origin.getRawQuery() != null
                || origin.getRawFragment() != null || (path != null && !path.isEmpty() && !path.equals("/"))
                || origin.getPort() > 65535 || origin.getPort() == 0 || isLoopbackName(host)
                || ((host.matches("[0-9.]+") || host.startsWith("[")) && !usable(localAddress(host)))) {
            throw new IllegalArgumentException("TABLEFLOW_PUBLIC_ORIGIN 必须是手机可访问的 HTTP 或 HTTPS 站点地址");
        }
        return origin;
    }

    private static boolean isLoopbackName(String host) {
        String normalized = host.toLowerCase(Locale.ROOT);
        if (normalized.endsWith(".")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        return normalized.equals("localhost") || normalized.endsWith(".localhost");
    }

    private static InetAddress discoverAddress() {
        try {
            List<InetAddress> addresses = NetworkInterface.networkInterfaces()
                    .filter(PublicConfigController::active)
                    .flatMap(NetworkInterface::inetAddresses)
                    .filter(PublicConfigController::usable)
                    .toList();
            // UDP 的 connect 仅选择本地网卡。这里没有发送数据。
            try (DatagramSocket route = new DatagramSocket()) {
                route.connect(InetAddress.getByAddress(new byte[] {(byte) 192, 0, 2, 1}), 9);
                InetAddress preferred = route.getLocalAddress();
                if (addresses.contains(preferred)) {
                    return preferred;
                }
            } catch (SocketException | UnknownHostException unavailable) {
                // 没有默认路由时，仍可用已连接的局域网网卡。
            }
            return addresses.stream()
                    .min(Comparator.comparing((InetAddress address) -> !(address instanceof Inet4Address))
                            .thenComparing(address -> !address.isSiteLocalAddress()))
                    .orElse(null);
        } catch (SocketException unavailable) {
            return null;
        }
    }

    private static boolean active(NetworkInterface adapter) {
        try {
            return adapter.isUp() && !adapter.isLoopback() && !adapter.isVirtual();
        } catch (SocketException unavailable) {
            return false;
        }
    }

    private static InetAddress localAddress(String value) {
        try {
            return value == null || value.isBlank() ? null : InetAddress.getByName(value);
        } catch (UnknownHostException unavailable) {
            return null;
        }
    }

    private static boolean usable(InetAddress address) {
        return address != null && !address.isAnyLocalAddress() && !address.isLoopbackAddress()
                && !address.isLinkLocalAddress() && !address.isMulticastAddress()
                && !"255.255.255.255".equals(address.getHostAddress());
    }

    public record PublicConfig(String customerUrl) {
    }
}
