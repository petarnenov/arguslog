package org.arguslog.worker.retention.application;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import org.arguslog.worker.scheduling.application.port.JobLock;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class RetentionPurgeJobTest {

  @Mock RetentionPurgeService service;
  @Mock JobLock lock;

  @Test
  void doesNothingUnlessTheLockRunsIt() {
    new RetentionPurgeJob(service, lock).run();

    verify(lock).runExclusively(eq("retention-purge"), any());
    verifyNoInteractions(service);
  }

  @Test
  void runsThePassUnderTheLock() {
    doAnswer(
            call -> {
              call.<Runnable>getArgument(1).run();
              return null;
            })
        .when(lock)
        .runExclusively(eq("retention-purge"), any());

    new RetentionPurgeJob(service, lock).run();

    verify(service).runOnce();
  }
}
