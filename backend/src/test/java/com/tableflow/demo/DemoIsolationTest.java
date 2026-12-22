package com.tableflow.demo;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DemoIsolationTest {

    @Test
    void confinesDemoModeToDedicatedSchemas() {
        assertThatCode(() -> DemoConfiguration.requireDemoSchema("tableflow_demo")).doesNotThrowAnyException();
        assertThatCode(() -> DemoConfiguration.requireDemoSchema("tableflow_demo_it")).doesNotThrowAnyException();
        assertThatThrownBy(() -> DemoConfiguration.requireDemoSchema("tableflow"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> DemoConfiguration.requireDemoSchema("my_tableflow_demo"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> DemoConfiguration.requireDemoSchema(null))
                .isInstanceOf(IllegalStateException.class);
    }
}
