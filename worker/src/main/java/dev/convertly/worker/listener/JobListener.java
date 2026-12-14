package dev.convertly.worker.listener;

import dev.convertly.common.ConversionMessage;
import dev.convertly.common.JobEvent;
import dev.convertly.common.JobStatus;
import dev.convertly.common.Queues;
import dev.convertly.worker.converter.Converter;
import dev.convertly.worker.converter.ConverterRegistry;
import dev.convertly.worker.storage.WorkerStorage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;
import org.springframework.util.FileSystemUtils;

@Component
public class JobListener {

  private static final Logger log = LoggerFactory.getLogger(JobListener.class);
  private final RabbitTemplate rabbitTemplate;
  private final WorkerStorage storage;
  private final ConverterRegistry converterRegistry;

  public JobListener(
      RabbitTemplate rabbitTemplate, WorkerStorage storage, ConverterRegistry converterRegistry) {
    this.rabbitTemplate = rabbitTemplate;
    this.storage = storage;
    this.converterRegistry = converterRegistry;
  }

  @RabbitListener(queues = Queues.JOBS)
  public void processJob(ConversionMessage conversionMessage) {

    Path tmpDir = null;
    try {
      log.info("Processing job {}", conversionMessage.jobId());
      sendEvent(conversionMessage, JobStatus.RUNNING, null);
      tmpDir = Files.createTempDirectory("job-" + conversionMessage.jobId());
      Path inputPath = storage.download(conversionMessage.inputKey(), tmpDir);
      Converter converter = converterRegistry.get(conversionMessage.from(), conversionMessage.to());
      Path outputPath = converter.convert(inputPath, tmpDir, Map.of());
      storage.upload(outputPath, conversionMessage.outputKey());
      sendEvent(conversionMessage, JobStatus.DONE, null);
      log.info("Completed job {}", conversionMessage.jobId());
    } catch (Throwable e) {
      // Errors too: an escaped OutOfMemoryError stops the worker and requeues the job
      log.warn("Conversion job {} failed", conversionMessage.jobId(), e);
      sendEvent(conversionMessage, JobStatus.FAILED, e.getMessage());
    } finally {
      if (tmpDir != null) {
        try {
          FileSystemUtils.deleteRecursively(tmpDir);
        } catch (IOException e) {
          log.warn("Failed to delete temp directory: {}", tmpDir, e);
        }
      }
    }
  }

  private void sendEvent(
      ConversionMessage conversionMessage, JobStatus jobStatus, String errorMessage) {
    JobEvent jobEvent = new JobEvent(conversionMessage.jobId(), jobStatus, errorMessage);
    rabbitTemplate.convertAndSend(Queues.EVENTS, jobEvent);
  }
}
