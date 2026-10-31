package com.voicedeal.common;

import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class HealthController {
    // HTTP 애플리케이션 생존 확인. DB를 포함한 준비 상태는 /actuator/health로 확인한다.
    @GetMapping("/api/health")
    public Map<String, String> health() {
        return Map.of("status", "UP", "service", "voicedeal");
    }
}
