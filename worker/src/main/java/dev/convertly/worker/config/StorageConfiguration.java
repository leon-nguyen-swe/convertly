package dev.convertly.worker.config;

import java.net.URI;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;

@EnableConfigurationProperties(StorageProperties.class)
@Configuration
public class StorageConfiguration {

  private final StorageProperties properties;

  public StorageConfiguration(StorageProperties properties) {
    this.properties = properties;
  }

  @Bean
  public S3Client s3Client() {
    return S3Client.builder()
        .endpointOverride(URI.create(properties.endpoint()))
        .region(Region.US_EAST_1)
        .credentialsProvider(credentialsProvider())
        .forcePathStyle(true)
        .build();
  }

  private StaticCredentialsProvider credentialsProvider() {
    AwsBasicCredentials credentials =
        AwsBasicCredentials.create(properties.accessKey(), properties.secretKey());

    return StaticCredentialsProvider.create(credentials);
  }
}
