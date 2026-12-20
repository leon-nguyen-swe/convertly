package dev.convertly.api.broadcast;

import dev.convertly.api.dto.response.JobResponse;
import dev.convertly.common.JobStatus;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@Component
public class JobEventBroadcaster {

  private static final Logger log = LoggerFactory.getLogger(JobEventBroadcaster.class);
  private final Map<UUID, List<SseEmitter>> subscribers = new ConcurrentHashMap<>();

  public SseEmitter subscribe(UUID jobId) {
    SseEmitter emitter = new SseEmitter(Duration.ofMinutes(5).toMillis());

    emitter.onCompletion(() -> remove(jobId, emitter));
    emitter.onTimeout(() -> remove(jobId, emitter));
    emitter.onError(error -> remove(jobId, emitter));

    subscribers.compute(
        jobId,
        (id, emitters) -> {
          if (emitters == null) {
            emitters = new CopyOnWriteArrayList<>();
          }

          emitters.add(emitter);
          return emitters;
        });

    return emitter;
  }

  public void publish(JobResponse job) {
    List<SseEmitter> emitters = subscribers.get(job.jobId());
    if (emitters == null) {
      return;
    }
    for (SseEmitter emitter : emitters) {
      send(emitter, job);
    }
  }

  public void send(SseEmitter emitter, JobResponse job) {
    try {
      emitter.send(SseEmitter.event().name("status").data(job, MediaType.APPLICATION_JSON));
      if (job.status() == JobStatus.DONE || job.status() == JobStatus.FAILED) {
        emitter.complete();
        remove(job.jobId(), emitter);
      }
    } catch (IOException | IllegalStateException e) {
      log.debug("Removing SSE emitter for job {} after send failure", job.jobId(), e);
      remove(job.jobId(), emitter);
    }
  }

  private void remove(UUID jobId, SseEmitter emitter) {
    subscribers.computeIfPresent(
        jobId,
        (id, emitters) -> {
          emitters.remove(emitter);
          return emitters.isEmpty() ? null : emitters;
        });
  }
}
