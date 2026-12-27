package org.arguslog.api.security.adapter.in.web.jwt;

import com.nimbusds.jose.util.DefaultResourceRetriever;
import com.nimbusds.jose.util.JSONObjectUtils;
import io.micronaut.context.annotation.Primary;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.security.token.jwt.signature.jwks.JwksClient;
import jakarta.inject.Named;
import jakarta.inject.Singleton;
import java.io.IOException;
import java.net.URI;
import java.text.ParseException;
import java.util.concurrent.ExecutorService;
import org.jspecify.annotations.Nullable;
import org.reactivestreams.Publisher;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/** Follows jwks_uri when the configured address is an OpenID discovery document. */
@Singleton
@Primary
class IssuerKeySetClient implements JwksClient {

  private static final int TIMEOUT_MILLIS = 5_000;

  private final DefaultResourceRetriever http =
      new DefaultResourceRetriever(TIMEOUT_MILLIS, TIMEOUT_MILLIS);
  private final ExecutorService executor;
  private volatile boolean lastLoadFailed;

  IssuerKeySetClient(@Named(TaskExecutors.BLOCKING) ExecutorService executor) {
    this.executor = executor;
  }

  @Override
  public Publisher<String> load(@Nullable String providerName, String url) {
    return Mono.fromCallable(() -> keySet(url))
        .doOnNext(keys -> lastLoadFailed = false)
        .doOnError(failure -> lastLoadFailed = true)
        .subscribeOn(Schedulers.fromExecutorService(executor));
  }

  boolean lastLoadFailed() {
    return lastLoadFailed;
  }

  private String keySet(String url) throws IOException, ParseException {
    String document = get(url);
    String jwksUri = JSONObjectUtils.getString(JSONObjectUtils.parse(document), "jwks_uri");
    return jwksUri == null ? document : get(jwksUri);
  }

  private String get(String url) throws IOException {
    return http.retrieveResource(URI.create(url).toURL()).getContent();
  }
}
