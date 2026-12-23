package dev.convertly.api.service;

import dev.convertly.api.broadcast.JobEventBroadcaster;
import dev.convertly.api.dto.request.CreateJobRequest;
import dev.convertly.api.dto.response.CreateJobResponse;
import dev.convertly.api.dto.response.JobResponse;
import dev.convertly.api.entity.ConversionJob;
import dev.convertly.api.exception.FileNotUploadedException;
import dev.convertly.api.exception.FileTooLargeException;
import dev.convertly.api.exception.JobNotFoundException;
import dev.convertly.api.repository.ConversionJobRepository;
import dev.convertly.common.ConversionMessage;
import dev.convertly.common.JobEvent;
import dev.convertly.common.JobStatus;
import dev.convertly.common.Queues;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
public class JobService {

  private static final Logger log = LoggerFactory.getLogger(JobService.class);
  private final ConversionJobRepository repository;
  private final StorageService storageService;
  private final RabbitTemplate rabbitTemplate;
  private final JobEventBroadcaster broadcaster;
  private static final long MAX_FILE_SIZE = 10 * 1024 * 1024;

  public JobService(
      ConversionJobRepository conversionJobRepository,
      StorageService storageService,
      RabbitTemplate rabbitTemplate,
      JobEventBroadcaster broadcaster) {
    this.repository = conversionJobRepository;
    this.storageService = storageService;
    this.rabbitTemplate = rabbitTemplate;
    this.broadcaster = broadcaster;
  }

  @Transactional
  public CreateJobResponse create(CreateJobRequest request) {
    ConversionJob job =
        new ConversionJob(
            request.sourceFormat(), request.targetFormat(), request.fileName(), request.size());

    repository.save(job);

    job.assignInputKey("jobs/" + job.getId() + "/input");

    String uploadUrl = storageService.presignUpload(job.getInputKey());

    return new CreateJobResponse(job.getId(), uploadUrl);
  }

  @Transactional(readOnly = true)
  public JobResponse get(UUID id) {
    ConversionJob job = repository.findById(id).orElseThrow(() -> new JobNotFoundException(id));

    return JobResponse.from(job);
  }

  public void start(UUID id) {
    ConversionJob job = repository.findById(id).orElseThrow(() -> new JobNotFoundException(id));

    Optional<Long> actualFileSize = storageService.sizeOf(job.getInputKey());

    if (actualFileSize.isEmpty()) {
      throw new FileNotUploadedException(id);
    }

    if (actualFileSize.get() > MAX_FILE_SIZE) {
      throw new FileTooLargeException(id);
    }

    job.markUploaded();
    job.markQueued();
    repository.save(job);

    ConversionMessage message =
        new ConversionMessage(
            job.getId(),
            job.getInputKey(),
            outputKey(job),
            job.getSourceFormat(),
            job.getTargetFormat());

    try {
      rabbitTemplate.convertAndSend(Queues.JOBS, message);
    } catch (AmqpException e) {
      job.markFailed("Could not queue the job");
      repository.save(job);
      throw e;
    }
  }

  @Transactional
  public void applyEvent(JobEvent jobEvent) {
    Optional<ConversionJob> optionalJob = repository.findById(jobEvent.jobId());

    if (optionalJob.isEmpty()) {
      log.warn("Job not found for event: {}", jobEvent.jobId());
      return;
    }

    ConversionJob job = optionalJob.get();

    try {
      switch (jobEvent.status()) {
        case RUNNING -> job.markRunning();
        case DONE -> job.markDone(outputKey(job));
        case FAILED -> job.markFailed(jobEvent.errorMessage());
        default -> {
          log.warn("Unexpected event status {} for job {}", jobEvent.status(), jobEvent.jobId());
          return;
        }
      }
    } catch (IllegalStateException e) {
      log.warn(
          "Ignoring invalid transition for job {} from {} to {}: {}",
          job.getId(),
          job.getJobStatus(),
          jobEvent.status(),
          e.getMessage());
      return;
    }
    JobResponse response = JobResponse.from(job);
    TransactionSynchronizationManager.registerSynchronization(
        new TransactionSynchronization() {
          @Override
          public void afterCommit() {
            broadcaster.publish(response);
          }
        });
  }

  @Transactional(readOnly = true)
  public String downloadUrl(UUID id) {
    ConversionJob job = repository.findById(id).orElseThrow(() -> new JobNotFoundException(id));
    if (job.getJobStatus() != JobStatus.DONE) {
      throw new IllegalStateException("Job is not done yet: " + job.getJobStatus());
    }
    return storageService.presignDownload(job.getOutputKey());
  }

  private String outputKey(ConversionJob job) {
    return "jobs/"
        + job.getId()
        + "/output."
        + job.getTargetFormat().name().toLowerCase(Locale.ROOT);
  }
}
