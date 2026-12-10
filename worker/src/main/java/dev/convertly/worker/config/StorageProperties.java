package dev.convertly.worker.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("convertly.storage")
public record StorageProperties(
    String endpoint, String bucket, String accessKey, String secretKey) {}
