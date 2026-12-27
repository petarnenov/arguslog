package org.arguslog.sdk.micronaut;

import io.micronaut.context.annotation.Prototype;
import io.micronaut.context.annotation.Requires;
import io.micronaut.context.event.ApplicationEventPublisher;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.MediaType;
import io.micronaut.http.MutableHttpResponse;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Error;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.Post;
import io.micronaut.http.annotation.QueryValue;
import io.micronaut.http.annotation.RequestFilter;
import io.micronaut.http.annotation.ResponseFilter;
import io.micronaut.http.annotation.ServerFilter;
import io.micronaut.http.exceptions.HttpStatusException;
import io.micronaut.http.server.exceptions.ExceptionHandler;
import io.micronaut.http.server.exceptions.response.ErrorContext;
import io.micronaut.http.server.exceptions.response.ErrorResponseProcessor;
import io.micronaut.runtime.event.annotation.EventListener;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import jakarta.annotation.PostConstruct;
import jakarta.inject.Provider;
import jakarta.inject.Singleton;
import java.io.IOException;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** Routes that fail, and routes whose failure the application handles itself. */
final class RouteTestBeans {

  private RouteTestBeans() {}

  static final class JavaError extends java.lang.Error {
    private static final long serialVersionUID = 1L;

    JavaError(String message) {
      super(message);
    }
  }

  static final class Conflict extends TestFailure {
    private static final long serialVersionUID = 1L;

    Conflict() {
      super("conflict");
    }
  }

  static final class HandledServerError extends TestFailure {
    private static final long serialVersionUID = 1L;

    HandledServerError() {
      super("handled-server-error");
    }
  }

  static final class LocallyHandled extends TestFailure {
    private static final long serialVersionUID = 1L;

    LocallyHandled() {
      super("locally-handled");
    }
  }

  static final class HandledWithProcessor extends TestFailure {
    private static final long serialVersionUID = 1L;

    HandledWithProcessor() {
      super("handled-with-processor");
    }
  }

  record Order(String id) {}

  static final class UnserializableBody {
    public String getValue() {
      throw new TestFailure("serialization");
    }
  }

  @Prototype
  @Requires(property = "test.app", value = "routes")
  static class BrokenBean {
    @PostConstruct
    void init() {
      throw new TestFailure("lazy-bean");
    }

    void use() {}
  }

  @Controller("/routes")
  @Requires(property = "test.app", value = "routes")
  static class FailingController {
    private final Provider<BrokenBean> brokenBean;
    private final ApplicationEventPublisher<Order> orders;

    FailingController(Provider<BrokenBean> brokenBean, ApplicationEventPublisher<Order> orders) {
      this.brokenBean = brokenBean;
      this.orders = orders;
    }

    @Get("/logged-by-framework")
    String loggedByFramework() {
      LoggerFactory.getLogger("io.micronaut.scheduling.DefaultTaskExceptionHandler")
          .error("given up", new TestFailure("logged-during-request"));
      return "answered";
    }

    @Get("/blocking")
    String blocking() {
      throw new TestFailure("blocking");
    }

    @Get("/checked")
    String checked() throws IOException {
      throw new IOException("checked");
    }

    @Get("/error")
    String error() {
      throw new JavaError("java-error");
    }

    @ExecuteOn(TaskExecutors.BLOCKING)
    @Get("/execute-on")
    String executeOn() {
      throw new TestFailure("execute-on");
    }

    @Get("/mono")
    Mono<String> mono() {
      return Mono.error(new TestFailure("mono"));
    }

    @Get("/flux")
    Flux<String> flux() {
      return Flux.error(new TestFailure("flux"));
    }

    @Get("/completion-stage")
    CompletionStage<String> completionStage() {
      return CompletableFuture.supplyAsync(
          () -> {
            throw new TestFailure("completion-stage");
          });
    }

    @Get(value = "/serialization", produces = MediaType.APPLICATION_JSON)
    UnserializableBody serialization() {
      return new UnserializableBody();
    }

    @Get("/request-filter")
    String requestFilter() {
      return "unreached";
    }

    @Get("/response-filter")
    String responseFilter() {
      return "filtered";
    }

    @Get("/lazy-bean")
    String lazyBean() {
      brokenBean.get().use();
      return "unreached";
    }

    @Get("/listener")
    String listener() {
      orders.publishEvent(new Order("1"));
      return "unreached";
    }

    @Get("/users/{id}")
    String user(String id) {
      throw new TestFailure("user-lookup");
    }
  }

  @Singleton
  @Requires(property = "test.app", value = "routes")
  static class FailingListener {
    @EventListener
    void on(Order order) {
      throw new TestFailure("listener");
    }
  }

  @ServerFilter("/routes/request-filter")
  @Requires(property = "test.app", value = "routes")
  static class FailingRequestFilter {
    @RequestFilter
    void filter() {
      throw new TestFailure("request-filter");
    }
  }

  @ServerFilter("/routes/response-filter")
  @Requires(property = "test.app", value = "routes")
  static class FailingResponseFilter {
    @ResponseFilter
    void filter() {
      throw new TestFailure("response-filter");
    }
  }

  @Controller("/handled")
  @Requires(property = "test.app", value = "routes")
  static class HandlingController {
    @Get("/not-found")
    String notFound() {
      throw new HttpStatusException(HttpStatus.NOT_FOUND, "no such order");
    }

    @Get("/unavailable")
    String unavailable() {
      throw new HttpStatusException(HttpStatus.SERVICE_UNAVAILABLE, "try later");
    }

    @Get("/conflict")
    String conflict() {
      throw new Conflict();
    }

    @Get("/server-error")
    String serverError() {
      throw new HandledServerError();
    }

    @Get("/local")
    String local() {
      throw new LocallyHandled();
    }

    @Error(exception = LocallyHandled.class)
    HttpResponse<?> onLocallyHandled() {
      return HttpResponse.badRequest("handled locally");
    }

    @Get("/with-processor")
    String withProcessor() {
      throw new HandledWithProcessor();
    }

    @Get("/query")
    String query(@QueryValue int number) {
      return "number " + number;
    }

    @Post("/body")
    String body(@Body Map<String, String> body) {
      return "ok";
    }
  }

  @Singleton
  @Requires(property = "test.app", value = "routes")
  static class ConflictHandler implements ExceptionHandler<Conflict, HttpResponse<?>> {
    @Override
    @SuppressWarnings("rawtypes")
    public HttpResponse<?> handle(HttpRequest request, Conflict exception) {
      return HttpResponse.status(HttpStatus.CONFLICT);
    }
  }

  @Singleton
  @Requires(property = "test.app", value = "routes")
  static class ServerErrorHandler implements ExceptionHandler<HandledServerError, HttpResponse<?>> {
    @Override
    @SuppressWarnings("rawtypes")
    public HttpResponse<?> handle(HttpRequest request, HandledServerError exception) {
      return HttpResponse.serverError();
    }
  }

  /** Depends on the application's processor by its concrete class, not by the interface. */
  @Singleton
  @Requires(property = "test.error-processor", value = "application")
  static class ProcessorUsingHandler
      implements ExceptionHandler<HandledWithProcessor, HttpResponse<?>> {
    private final ApplicationErrorProcessor processor;

    ProcessorUsingHandler(ApplicationErrorProcessor processor) {
      this.processor = processor;
    }

    @Override
    @SuppressWarnings("rawtypes")
    public HttpResponse<?> handle(HttpRequest request, HandledWithProcessor exception) {
      return processor.processResponse(
          ErrorContext.builder(request).cause(exception).build(), HttpResponse.badRequest());
    }
  }

  @Singleton
  @Requires(property = "test.error-processor", value = "application")
  static class ApplicationErrorProcessor implements ErrorResponseProcessor<String> {
    @Override
    @SuppressWarnings("unchecked")
    public MutableHttpResponse<String> processResponse(
        ErrorContext errorContext, MutableHttpResponse<?> baseResponse) {
      return ((MutableHttpResponse<Object>) baseResponse)
          .contentType(MediaType.TEXT_PLAIN_TYPE)
          .body("the application's own error body");
    }
  }
}
