package dev.convertly.worker.storage;

import dev.convertly.worker.config.StorageProperties;
import java.nio.file.Path;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

@Component
public class WorkerStorage {

  private final StorageProperties storageProperties;
  private final S3Client s3Client;

  public WorkerStorage(StorageProperties storageProperties, S3Client s3Client) {
    this.storageProperties = storageProperties;
    this.s3Client = s3Client;
  }

  public Path download(String key, Path directory) {
    GetObjectRequest getObjectRequest =
        GetObjectRequest.builder().bucket(storageProperties.bucket()).key(key).build();
    Path destination = directory.resolve("input");
    s3Client.getObject(getObjectRequest, destination);
    return destination;
  }

  public void upload(Path file, String key) {
    PutObjectRequest putObjectRequest =
        PutObjectRequest.builder().bucket(storageProperties.bucket()).key(key).build();
    s3Client.putObject(putObjectRequest, RequestBody.fromFile(file));
  }
}
