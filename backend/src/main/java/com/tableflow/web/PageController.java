package com.tableflow.web;

import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class PageController {

    private final Resource index = new ClassPathResource("static/index.html");

    @GetMapping({"/", "/customer", "/progress", "/screen", "/demo", "/statistics", "/index.html"})
    public ResponseEntity<Resource> page() {
        if (!index.exists()) {
            return ResponseEntity.notFound().build();
        }
        // The HTML points to versioned assets. Always fetch the current entry page after a deployment.
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .contentType(MediaType.TEXT_HTML).body(index);
    }
}
