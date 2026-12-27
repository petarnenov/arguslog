package org.arguslog.operations.selfmonitoring;

import static org.assertj.core.api.Assertions.assertThat;

import io.micronaut.context.ApplicationContext;
import org.junit.jupiter.api.Test;

class ArguslogSettingsTest {

  @Test
  void unconfiguredSettingsUseTheDefaultsOfTheSdk() {
    try (ApplicationContext context =
        ApplicationContext.builder().environmentPropertySource(false).start()) {
      assertThat(context.getBean(ArguslogSettings.class))
          .isEqualTo(new ArguslogSettings(null, null, null, 1.0, 256, true, false, true));
    }
  }
}
