package org.arguslog.api.adapter.in.web.issue;

import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.server.exceptions.ExceptionHandler;
import jakarta.inject.Singleton;
import org.arguslog.api.application.IssueTriageUseCase.InvalidAiAnalysisException;
import org.arguslog.api.problem.ProblemResponses;

@Singleton
class InvalidAiAnalysisExceptionHandler
    implements ExceptionHandler<InvalidAiAnalysisException, HttpResponse<?>> {

  @Override
  @SuppressWarnings("rawtypes") // the interface declares a raw request
  public HttpResponse<?> handle(HttpRequest request, InvalidAiAnalysisException e) {
    return ProblemResponses.problem(
        request,
        HttpStatus.BAD_REQUEST,
        "invalid-ai-analysis",
        "Invalid AI analysis",
        e.getMessage());
  }
}
