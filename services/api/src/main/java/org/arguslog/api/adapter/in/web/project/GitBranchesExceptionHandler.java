package org.arguslog.api.adapter.in.web.project;

import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.server.exceptions.ExceptionHandler;
import jakarta.inject.Singleton;
import org.arguslog.api.problem.ProblemResponses;

@Singleton
class GitBranchesExceptionHandler
    implements ExceptionHandler<GitBranchesException, HttpResponse<?>> {

  @Override
  @SuppressWarnings("rawtypes") // the interface declares a raw request
  public HttpResponse<?> handle(HttpRequest request, GitBranchesException e) {
    return ProblemResponses.problem(
        request, e.status(), e.typeSlug(), e.title(), e.getMessage(), e.properties());
  }
}
