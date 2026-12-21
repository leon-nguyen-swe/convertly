package dev.convertly.api.broadcast;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import dev.convertly.api.dto.response.JobResponse;
import dev.convertly.common.JobStatus;
import java.io.IOException;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedConstruction;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

class JobEventBroadcasterTest {

  private JobEventBroadcaster broadcaster;
  private MockedConstruction<SseEmitter> mockedEmitters;
  private UUID jobId;

  @BeforeEach
  void setUp() {
    broadcaster = new JobEventBroadcaster();
    jobId = UUID.randomUUID();

    mockedEmitters = mockConstruction(SseEmitter.class);
  }

  @AfterEach
  void tearDown() {
    mockedEmitters.close();
  }

  @Test
  void publish_shouldSendEventToAllSubscribers() throws IOException {

    SseEmitter first = broadcaster.subscribe(jobId);
    SseEmitter second = broadcaster.subscribe(jobId);

    JobResponse response = createResponse(jobId, JobStatus.RUNNING);

    broadcaster.publish(response);

    verify(first).send(any(SseEmitter.SseEventBuilder.class));
    verify(second).send(any(SseEmitter.SseEventBuilder.class));
  }

  @Test
  void publish_shouldNotSendEventToOtherJobs() throws IOException {

    UUID otherJobId = UUID.randomUUID();

    SseEmitter first = broadcaster.subscribe(jobId);
    SseEmitter second = broadcaster.subscribe(otherJobId);

    broadcaster.publish(createResponse(jobId, JobStatus.RUNNING));

    verify(first).send(any(SseEmitter.SseEventBuilder.class));

    verify(second, never()).send(any(SseEmitter.SseEventBuilder.class));
  }

  @Test
  void publish_shouldKeepConnectionOpen_whenJobIsRunning() throws IOException {

    SseEmitter emitter = broadcaster.subscribe(jobId);

    broadcaster.publish(createResponse(jobId, JobStatus.RUNNING));

    verify(emitter).send(any(SseEmitter.SseEventBuilder.class));

    verify(emitter, never()).complete();
  }

  @ParameterizedTest
  @EnumSource(
      value = JobStatus.class,
      names = {"DONE", "FAILED"})
  void publish_shouldCompleteAndRemoveEmitter_whenJobIsTerminal(JobStatus status)
      throws IOException {

    SseEmitter emitter = broadcaster.subscribe(jobId);

    JobResponse response = createResponse(jobId, status);

    broadcaster.publish(response);
    broadcaster.publish(response);

    verify(emitter, times(1)).send(any(SseEmitter.SseEventBuilder.class));

    verify(emitter, times(1)).complete();
  }

  @Test
  void publish_shouldDoNothing_whenNoSubscribers() {
    JobResponse response = createResponse(jobId, JobStatus.RUNNING);

    assertDoesNotThrow(() -> broadcaster.publish(response));
  }

  @Test
  void publish_shouldRemoveFailedEmitterAndNotifyOtherSubscribers() throws IOException {

    SseEmitter failedEmitter = broadcaster.subscribe(jobId);

    SseEmitter activeEmitter = broadcaster.subscribe(jobId);

    doThrow(new IOException("Client disconnected"))
        .when(failedEmitter)
        .send(any(SseEmitter.SseEventBuilder.class));

    JobResponse response = createResponse(jobId, JobStatus.RUNNING);

    broadcaster.publish(response);
    broadcaster.publish(response);

    verify(failedEmitter, times(1)).send(any(SseEmitter.SseEventBuilder.class));

    verify(activeEmitter, times(2)).send(any(SseEmitter.SseEventBuilder.class));
  }

  @Test
  void subscribe_shouldRemoveEmitter_whenTimeoutOccurs() throws IOException {

    SseEmitter emitter = broadcaster.subscribe(jobId);

    ArgumentCaptor<Runnable> callback = ArgumentCaptor.forClass(Runnable.class);

    verify(emitter).onTimeout(callback.capture());

    // Simulate an SSE timeout.
    callback.getValue().run();

    broadcaster.publish(createResponse(jobId, JobStatus.RUNNING));

    verify(emitter, never()).send(any(SseEmitter.SseEventBuilder.class));
  }

  @Test
  void subscribe_shouldRemoveEmitter_whenConnectionCompletes() throws IOException {

    SseEmitter emitter = broadcaster.subscribe(jobId);

    ArgumentCaptor<Runnable> callback = ArgumentCaptor.forClass(Runnable.class);

    verify(emitter).onCompletion(callback.capture());

    // Simulate connection completion.
    callback.getValue().run();

    broadcaster.publish(createResponse(jobId, JobStatus.RUNNING));

    verify(emitter, never()).send(any(SseEmitter.SseEventBuilder.class));
  }

  private JobResponse createResponse(UUID jobId, JobStatus status) {

    JobResponse response = mock(JobResponse.class);

    when(response.jobId()).thenReturn(jobId);
    when(response.status()).thenReturn(status);

    return response;
  }
}
