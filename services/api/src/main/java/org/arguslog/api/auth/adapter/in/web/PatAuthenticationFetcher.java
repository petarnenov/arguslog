package org.arguslog.api.auth.adapter.in.web;

import io.micronaut.http.HttpHeaders;
import io.micronaut.http.HttpRequest;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.security.authentication.Authentication;
import io.micronaut.security.filters.AuthenticationFetcher;
import jakarta.inject.Named;
import jakarta.inject.Singleton;
import java.time.Clock;
import java.util.concurrent.ExecutorService;
import org.arguslog.api.auth.application.PatUseCase;
import org.arguslog.api.security.adapter.in.web.AccessTokenAuthentication;
import org.reactivestreams.Publisher;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * Authenticates {@code Authorization: Bearer arglog_pat_…}. An invalid token does not end the
 * request here: it stays anonymous and the access rules answer it.
 */
@Singleton
class PatAuthenticationFetcher implements AuthenticationFetcher<HttpRequest<?>> {

  private static final String BEARER_PREFIX = "Bearer ";

  private final PatUseCase pats;
  private final Clock clock;
  private final ExecutorService executor;

  PatAuthenticationFetcher(
      PatUseCase pats, Clock clock, @Named(TaskExecutors.BLOCKING) ExecutorService executor) {
    this.pats = pats;
    this.clock = clock;
    this.executor = executor;
  }

  @Override
  public Publisher<Authentication> fetchAuthentication(HttpRequest<?> request) {
    String header = request.getHeaders().get(HttpHeaders.AUTHORIZATION);
    if (header == null
        || !header.startsWith(BEARER_PREFIX + AccessTokenAuthentication.TOKEN_PREFIX)) {
      return Mono.empty();
    }
    String wireToken = header.substring(BEARER_PREFIX.length());
    return Mono.fromCallable(() -> pats.verify(wireToken, clock.instant()).orElse(null))
        .subscribeOn(Schedulers.fromExecutorService(executor))
        .map(token -> new AccessTokenAuthentication(token.userId(), token.effectiveScopes()));
  }
}
