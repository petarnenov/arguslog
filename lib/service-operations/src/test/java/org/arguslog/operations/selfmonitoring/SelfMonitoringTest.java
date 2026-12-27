package org.arguslog.operations.selfmonitoring;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Field;
import org.arguslog.sdk.Arguslog;
import org.arguslog.sdk.ArguslogClient;
import org.arguslog.sdk.ArguslogOptions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class SelfMonitoringTest {

  private static final String DSN = "arguslog://test-public-key@localhost:1/api/7";

  @BeforeEach
  @AfterEach
  void resetSdk() {
    Arguslog.close();
  }

  @Test
  void aMissingDsnLeavesTheSdkUntouched() {
    start(new ArguslogSettings(null, null, null, 1.0, 256, true, false, true));

    assertThat(Arguslog.getClient()).isNull();
  }

  @Test
  void everySettingReachesTheSdkOptions() throws Exception {
    start(new ArguslogSettings(DSN, "staging", "api@1.2.3", 0.25, 17, true, true, false));

    ArguslogOptions options = optionsOfTheRunningClient();
    assertThat(options.dsn()).isEqualTo(DSN);
    assertThat(options.environment()).isEqualTo("staging");
    assertThat(options.release()).isEqualTo("api@1.2.3");
    assertThat(options.sampleRate()).isEqualTo(0.25);
    assertThat(options.maxQueueSize()).isEqualTo(17);
    assertThat(options.debug()).isTrue();
    assertThat(options.scrubbingEnabled()).isFalse();
  }

  private static void start(ArguslogSettings settings) {
    new SelfMonitoring(settings).onApplicationEvent(null);
  }

  // The SDK exposes no accessor for the options it was started with.
  private static ArguslogOptions optionsOfTheRunningClient() throws ReflectiveOperationException {
    Field options = ArguslogClient.class.getDeclaredField("options");
    options.setAccessible(true);
    return (ArguslogOptions) options.get(Arguslog.getClient());
  }
}
