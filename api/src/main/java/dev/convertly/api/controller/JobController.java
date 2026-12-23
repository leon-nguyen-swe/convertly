package dev.convertly.api.controller;

import dev.convertly.api.broadcast.JobEventBroadcaster;
import dev.convertly.api.dto.request.CreateJobRequest;
import dev.convertly.api.dto.response.CreateJobResponse;
import dev.convertly.api.dto.response.DownloadResponse;
import dev.convertly.api.dto.response.JobResponse;
import dev.convertly.api.service.JobService;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@RequestMapping("/api/v1/jobs")
public class JobController {

  private final JobService jobService;
  private final JobEventBroadcaster broadcaster;

  public JobController(JobService jobService, JobEventBroadcaster broadcaster) {
    this.jobService = jobService;
    this.broadcaster = broadcaster;
  }

  @PostMapping
  public ResponseEntity<CreateJobResponse> createJob(
      @Valid @RequestBody CreateJobRequest createJobRequest) {
    CreateJobResponse response = jobService.create(createJobRequest);

    return ResponseEntity.status(HttpStatus.CREATED).body(response);
  }

  @GetMapping("/{id}")
  public ResponseEntity<JobResponse> getJob(@PathVariable UUID id) {
    JobResponse response = jobService.get(id);

    return ResponseEntity.ok(response);
  }

  @PostMapping("/{id}/start")
  public ResponseEntity<Void> startJob(@PathVariable UUID id) {
    jobService.start(id);
    return ResponseEntity.accepted().build();
  }

  @GetMapping(path = "/{id}/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
  public SseEmitter getEvents(@PathVariable UUID id) {
    jobService.get(id);
    SseEmitter emitter = broadcaster.subscribe(id);
    broadcaster.send(emitter, jobService.get(id));
    return emitter;
  }

  @GetMapping("/{id}/download")
  public DownloadResponse downloadJob(@PathVariable UUID id) {
    return new DownloadResponse(jobService.downloadUrl(id));
  }
}
