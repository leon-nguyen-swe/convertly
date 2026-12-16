package dev.convertly.api.listener;

import dev.convertly.api.service.JobService;
import dev.convertly.common.JobEvent;
import dev.convertly.common.Queues;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

@Component
public class JobEventListener {

  private final JobService jobService;

  public JobEventListener(JobService jobService) {
    this.jobService = jobService;
  }

  @RabbitListener(queues = Queues.EVENTS)
  public void handleEvent(JobEvent event) {
    jobService.applyEvent(event);
  }
}
