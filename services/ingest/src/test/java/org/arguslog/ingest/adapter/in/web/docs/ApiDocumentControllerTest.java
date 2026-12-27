package org.arguslog.ingest.adapter.in.web.docs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.micronaut.core.io.ResourceResolver;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class ApiDocumentControllerTest {

  @Test
  void thereIsNoDocumentWhenTheBuildGeneratedNone() {
    ResourceResolver resources = mock(ResourceResolver.class);
    when(resources.getResourceAsStream("classpath:META-INF/swagger/openapi.json"))
        .thenReturn(Optional.empty());

    assertThat(new ApiDocumentController(resources).document()).isEmpty();
  }
}
