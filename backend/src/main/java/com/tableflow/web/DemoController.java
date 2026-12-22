package com.tableflow.web;

import com.tableflow.demo.DemoService;
import com.tableflow.demo.DemoService.DemoStatus;
import com.tableflow.service.BusinessException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Clock;

@RestController
@RequestMapping("/api/staff/demo")
public class DemoController {

    private final ObjectProvider<DemoService> demos;
    private final Clock clock;

    DemoController(ObjectProvider<DemoService> demos, Clock clock) {
        this.demos = demos;
        this.clock = clock;
    }

    @GetMapping
    public DemoStatus status() {
        DemoService demo = demos.getIfAvailable();
        return demo == null ? new DemoStatus(false, null, clock.instant(), 1, false) : demo.status();
    }

    @PostMapping("/reset")
    public DemoStatus reset(@RequestHeader("Idempotency-Key") String key, @RequestBody ResetInput input) {
        return requireDemo().reset(key, input.confirm(), input.scenario());
    }

    @PostMapping("/control")
    public DemoStatus control(@RequestHeader("Idempotency-Key") String key, @RequestBody ControlInput input) {
        return requireDemo().control(key, input.running(), input.speed());
    }

    @PostMapping("/advance")
    public DemoStatus advance(@RequestHeader("Idempotency-Key") String key, @RequestBody AdvanceInput input) {
        return requireDemo().advance(key, input.minutes());
    }

    @PostMapping("/arrivals")
    public DemoStatus arrivals(@RequestHeader("Idempotency-Key") String key, @RequestBody ArrivalsInput input) {
        return requireDemo().arrivals(key, input.count());
    }

    private DemoService requireDemo() {
        DemoService demo = demos.getIfAvailable();
        if (demo == null) {
            throw new BusinessException(409, "DEMO_DISABLED", "当前为正常营业模式，请通过独立演示数据库启动模拟。");
        }
        return demo;
    }

    record ResetInput(String confirm, String scenario) {
    }

    record ControlInput(Boolean running, Integer speed) {
    }

    record AdvanceInput(Integer minutes) {
    }

    record ArrivalsInput(Integer count) {
    }
}
