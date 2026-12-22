package com.tableflow.demo;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;

@RestControllerAdvice
@ConditionalOnProperty(name = "tableflow.demo-mode", havingValue = "true")
class DemoClockHeaders implements ResponseBodyAdvice<Object> {

    private final DemoClock clock;

    DemoClockHeaders(DemoClock clock) {
        this.clock = clock;
    }

    @Override
    public boolean supports(MethodParameter type, Class<? extends HttpMessageConverter<?>> converter) {
        return true;
    }

    @Override
    public Object beforeBodyWrite(Object body, MethodParameter type, MediaType media,
                                  Class<? extends HttpMessageConverter<?>> converter,
                                  ServerHttpRequest request, ServerHttpResponse response) {
        if (request.getURI().getPath().startsWith("/api/")) {
            DemoClock.State state = clock.state();
            response.getHeaders().set("X-TableFlow-Time", state.at(clock.wallTime()).toString());
            response.getHeaders().set("X-TableFlow-Clock-Rate", Integer.toString(state.running() ? state.speed() : 0));
        }
        return body;
    }
}
