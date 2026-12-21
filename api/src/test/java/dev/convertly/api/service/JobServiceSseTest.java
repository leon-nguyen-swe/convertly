package dev.convertly.api.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import dev.convertly.api.broadcast.JobEventBroadcaster;
import dev.convertly.api.dto.response.JobResponse;
import dev.convertly.api.entity.ConversionJob;
import dev.convertly.api.repository.ConversionJobRepository;
import dev.convertly.common.Format;
import dev.convertly.common.JobEvent;
import dev.convertly.common.JobStatus;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionSynchronizationUtils;

@ExtendWith(MockitoExtension.class)
class JobServiceSseTest {

  @Mock private ConversionJobRepository repository;
  @Mock private StorageService storageService;
  @Mock private RabbitTemplate rabbitTemplate;
  @Mock private JobEventBroadcaster broadcaster;

  @InjectMocks private JobService jobService;

  private UUID jobId;
  private ConversionJob job;

  @BeforeEach
  void setUp() {
    jobId = UUID.randomUUID();

    job = new ConversionJob(Format.PNG, Format.PDF, "sample.png", 957L);

    ReflectionTestUtils.setField(job, "id", jobId);

    job.assignInputKey("jobs/" + jobId + "/input");

    TransactionSynchronizationManager.initSynchronization();
  }

  @AfterEach
  void tearDown() {
    TransactionSynchronizationManager.clearSynchronization();
  }

  @ParameterizedTest
  @EnumSource(
      value = JobStatus.class,
      names = {"RUNNING", "DONE", "FAILED"})
  void applyEvent_shouldPublishOnlyAfterCommit(JobStatus status) {

    job.markUploaded();
    job.markQueued();

    if (status == JobStatus.DONE || status == JobStatus.FAILED) {
      job.markRunning();
    }

    when(repository.findById(jobId)).thenReturn(Optional.of(job));

    JobEvent event =
        new JobEvent(jobId, status, status == JobStatus.FAILED ? "Conversion failed" : null);

    jobService.applyEvent(event);

    assertEquals(status, job.getJobStatus());

    // Before commit: no SSE event is published.
    verifyNoInteractions(broadcaster);

    assertEquals(1, TransactionSynchronizationManager.getSynchronizations().size());

    // Simulate the after-commit callback.
    TransactionSynchronizationUtils.triggerAfterCommit();

    // After commit: publish the updated job.
    verify(broadcaster).publish(JobResponse.from(job));
  }

  @Test
  void applyEvent_shouldNotPublish_whenTransactionRollsBack() {
    job.markUploaded();
    job.markQueued();

    when(repository.findById(jobId)).thenReturn(Optional.of(job));

    JobEvent event = new JobEvent(jobId, JobStatus.RUNNING, null);

    jobService.applyEvent(event);

    assertEquals(1, TransactionSynchronizationManager.getSynchronizations().size());

    TransactionSynchronizationManager.getSynchronizations()
        .forEach(
            synchronization ->
                synchronization.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));

    verifyNoInteractions(broadcaster);
  }

  @Test
  void applyEvent_shouldNotPublish_whenJobNotFound() {
    when(repository.findById(jobId)).thenReturn(Optional.empty());

    JobEvent event = new JobEvent(jobId, JobStatus.RUNNING, null);

    jobService.applyEvent(event);

    assertTrue(TransactionSynchronizationManager.getSynchronizations().isEmpty());

    verifyNoInteractions(broadcaster);
  }

  @Test
  void applyEvent_shouldNotPublish_whenTransitionIsInvalid() {
    when(repository.findById(jobId)).thenReturn(Optional.of(job));

    // Invalid transition: PENDING -> DONE.
    JobEvent event = new JobEvent(jobId, JobStatus.DONE, null);

    jobService.applyEvent(event);

    assertEquals(JobStatus.PENDING, job.getJobStatus());

    assertTrue(TransactionSynchronizationManager.getSynchronizations().isEmpty());

    verifyNoInteractions(broadcaster);
  }

  @Test
  void applyEvent_shouldNotPublish_whenStatusIsUnexpected() {
    when(repository.findById(jobId)).thenReturn(Optional.of(job));

    JobEvent event = new JobEvent(jobId, JobStatus.UPLOADED, null);

    jobService.applyEvent(event);

    assertEquals(JobStatus.PENDING, job.getJobStatus());

    assertTrue(TransactionSynchronizationManager.getSynchronizations().isEmpty());

    verifyNoInteractions(broadcaster);
  }
}
