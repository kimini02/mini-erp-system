package com.minierp.backend.domain.demo.service;

import lombok.Getter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import java.time.Duration;

/** 시연 설정. 운영에서는 workflow.demo.enabled=true일 때만 켜진다(기본 false). */
@Getter
@Component
public class DemoProperties {
    @Value("${workflow.demo.enabled:false}")
    private boolean enabled;
    @Value("${workflow.demo.max-open-spaces:20}")
    private int maxOpenSpaces;
    @Value("${workflow.demo.max-starts-per-ip:5}")
    private int maxStartsPerIp;
    @Value("${workflow.demo.ip-window:1h}")
    private Duration ipWindow;
    @Value("${workflow.demo.max-writes:50}")
    private int maxWrites;
    @Value("${workflow.demo.ttl:2h}")
    private Duration ttl;
}
