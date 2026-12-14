package dev.convertly.worker.listener;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import dev.convertly.common.ConversionMessage;
import dev.convertly.common.Format;
import dev.convertly.common.JobEvent;
import dev.convertly.common.JobStatus;
import dev.convertly.common.Queues;
import dev.convertly.worker.converter.ConverterRegistry;
import dev.convertly.worker.converter.ImageToPdfConverter;
import dev.convertly.worker.storage.WorkerStorage;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

class JobListenerTest {

  private final RabbitTemplate rabbitTemplate = mock(RabbitTemplate.class);

  private final WorkerStorage storage = mock(WorkerStorage.class);

  private final ConverterRegistry registry =
      new ConverterRegistry(List.of(new ImageToPdfConverter()));

  private final JobListener listener = new JobListener(rabbitTemplate, storage, registry);

  @Test
  void processJob_shouldSendRunningThenDone_whenConversionSucceeds() {

    // Arrange
    ConversionMessage msg = createMessage();

    when(storage.download(eq(msg.inputKey()), any(Path.class)))
        .thenAnswer(
            invocation -> {
              Path tmpDir = invocation.getArgument(1);
              Path input = tmpDir.resolve("input");

              try (InputStream sample = getClass().getResourceAsStream("/samples/sample.png")) {

                assertNotNull(sample, "Sample image not found");

                Files.copy(sample, input);
              }

              return input;
            });

    doAnswer(
            invocation -> {
              Path output = invocation.getArgument(0);

              assertTrue(Files.isRegularFile(output));

              try (PDDocument pdf = Loader.loadPDF(output.toFile())) {
                assertEquals(1, pdf.getNumberOfPages());
              }

              return null;
            })
        .when(storage)
        .upload(any(Path.class), eq(msg.outputKey()));

    // Act
    assertDoesNotThrow(() -> listener.processJob(msg));

    // Assert
    ArgumentCaptor<Path> tmpDirCaptor = ArgumentCaptor.forClass(Path.class);

    InOrder order = inOrder(rabbitTemplate, storage);

    order
        .verify(rabbitTemplate)
        .convertAndSend(Queues.EVENTS, new JobEvent(msg.jobId(), JobStatus.RUNNING, null));

    order.verify(storage).download(eq(msg.inputKey()), tmpDirCaptor.capture());

    Path tmpDir = tmpDirCaptor.getValue();

    order.verify(storage).upload(eq(tmpDir.resolve("input.pdf")), eq(msg.outputKey()));

    order
        .verify(rabbitTemplate)
        .convertAndSend(Queues.EVENTS, new JobEvent(msg.jobId(), JobStatus.DONE, null));

    verifyNoMoreInteractions(rabbitTemplate, storage);

    assertFalse(Files.exists(tmpDir), "Temporary directory should be deleted");
  }

  @Test
  void processJob_shouldSendRunningThenFailed_whenInputIsInvalid() {

    // Arrange
    ConversionMessage msg = createMessage();

    when(storage.download(eq(msg.inputKey()), any(Path.class)))
        .thenAnswer(
            invocation -> {
              Path tmpDir = invocation.getArgument(1);
              Path input = tmpDir.resolve("fake.png");

              Files.writeString(input, "This is not a real image");

              return input;
            });

    // Act
    assertDoesNotThrow(() -> listener.processJob(msg));

    // Assert
    ArgumentCaptor<Path> tmpDirCaptor = ArgumentCaptor.forClass(Path.class);

    ArgumentCaptor<JobEvent> eventCaptor = ArgumentCaptor.forClass(JobEvent.class);

    InOrder order = inOrder(rabbitTemplate, storage);

    order
        .verify(rabbitTemplate)
        .convertAndSend(Queues.EVENTS, new JobEvent(msg.jobId(), JobStatus.RUNNING, null));

    order.verify(storage).download(eq(msg.inputKey()), tmpDirCaptor.capture());

    order.verify(rabbitTemplate).convertAndSend(eq(Queues.EVENTS), eventCaptor.capture());

    JobEvent failedEvent = eventCaptor.getValue();

    assertEquals(msg.jobId(), failedEvent.jobId());
    assertEquals(JobStatus.FAILED, failedEvent.status());

    assertNotNull(failedEvent.errorMessage());
    assertFalse(failedEvent.errorMessage().isBlank());

    verify(storage, never()).upload(any(Path.class), any(String.class));

    verifyNoMoreInteractions(rabbitTemplate, storage);

    assertFalse(
        Files.exists(tmpDirCaptor.getValue()),
        "Temporary directory should be deleted even on failure");
  }

  @Test
  void processJob_shouldSendFailed_whenConversionRunsOutOfMemory() {
    // Arrange
    ConversionMessage msg = createMessage();
    when(storage.download(eq(msg.inputKey()), any(Path.class)))
        .thenThrow(new OutOfMemoryError("Java heap space"));

    // Act
    assertDoesNotThrow(() -> listener.processJob(msg));

    // Assert
    verify(rabbitTemplate)
        .convertAndSend(
            Queues.EVENTS, new JobEvent(msg.jobId(), JobStatus.FAILED, "Java heap space"));
  }

  private ConversionMessage createMessage() {

    UUID jobId = UUID.randomUUID();

    return new ConversionMessage(
        jobId, "jobs/" + jobId + "/input", "jobs/" + jobId + "/output.pdf", Format.PNG, Format.PDF);
  }
}
