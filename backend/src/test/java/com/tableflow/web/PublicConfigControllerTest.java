package com.tableflow.web;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import java.net.InetAddress;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PublicConfigControllerTest {

    @Test
    void usesSocketAddressAndPortForLanRequests() throws Exception {
        PublicConfigController controller = controller("0.0.0.0", "");
        MockHttpServletRequest request = request("192.168.50.11");
        request.addHeader("Host", "forged.example");
        request.addHeader("X-Forwarded-Host", "another.example");
        assertThat(controller.publicConfig(request).customerUrl())
                .isEqualTo("http://192.168.50.11:48080/customer");
    }

    @Test
    void explicitOriginTakesPriorityAndAddsTheCustomerPath() throws Exception {
        PublicConfigController controller = controller("0.0.0.0", "https://dining.example:8443/");
        assertThat(controller.publicConfig(request("127.0.0.1")).customerUrl())
                .isEqualTo("https://dining.example:8443/customer");
    }

    @Test
    void loopbackOnlyDoesNotOfferAnUnreachableLanQr() throws Exception {
        PublicConfigController controller = controller("127.0.0.1", "");
        assertThat(controller.publicConfig(request("127.0.0.1")).customerUrl()).isNull();
    }

    @Test
    void rejectsOverrideWithPathOrLoopbackAddress() {
        assertThatThrownBy(() -> controller("0.0.0.0", "http://dining.example/api"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> controller("0.0.0.0", "http://[::1]:8080"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private PublicConfigController controller(String bindAddress, String origin) throws Exception {
        return new PublicConfigController(null, InetAddress.getByName(bindAddress), origin);
    }

    private MockHttpServletRequest request(String localAddress) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setLocalAddr(localAddress);
        request.setLocalPort(48080);
        return request;
    }
}
