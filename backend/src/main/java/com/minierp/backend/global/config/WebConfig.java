package com.minierp.backend.global.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@lombok.RequiredArgsConstructor
@Configuration
public class WebConfig implements WebMvcConfigurer {
    private final com.minierp.backend.global.permission.PermissionInterceptor permissionInterceptor;
    private final com.minierp.backend.domain.demo.service.DemoGuardInterceptor demoGuardInterceptor;
    @Override
    public void addInterceptors(org.springframework.web.servlet.config.annotation.InterceptorRegistry registry) {
        // 시연 사용자의 허용 목록 검사가 권한 검사보다 먼저 일어난다.
        registry.addInterceptor(demoGuardInterceptor).addPathPatterns("/api/v1/**");
        registry.addInterceptor(permissionInterceptor).addPathPatterns("/api/v1/**");
    }

    @org.springframework.beans.factory.annotation.Value("${app.cors.allowed-origins:http://localhost:5173}")
    private String allowedOrigins;
    @Override
    public void addCorsMappings(CorsRegistry registry) {
        String[] origins = java.util.Arrays.stream(allowedOrigins.split(","))
                .map(String::trim)
                .filter(origin -> !origin.isEmpty())
                .toArray(String[]::new);
        if (origins.length == 0) {
            return;
        }
        registry.addMapping("/**")
                .allowedOrigins(origins)
                .allowedMethods("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS")
                .allowedHeaders("*")
                .allowCredentials(true);
    }
}
