package org.arguslog.api.alerts.userrouting.adapter.in.web;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.arguslog.api.alerts.userrouting.application.UserAlertRoutingService;
import org.arguslog.api.alerts.userrouting.application.UserAlertRoutingService.UnknownDestinationException;
import org.arguslog.api.alerts.userrouting.application.port.UserAlertRoutingRepository.DuplicateRowException;
import org.arguslog.api.alerts.userrouting.domain.UserAlertRoutingOverride;
import org.arguslog.api.alerts.userrouting.domain.UserAlertRoutingOverride.Mode;
import org.arguslog.api.security.AccessException;
import org.arguslog.api.security.AuthActor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Per-user alert routing overrides. The caller manages only their own rows — every method binds to
 * {@link AuthActor#currentUserId()} so a PAT/JWT identifying user A cannot see or mutate user B's
 * routing, even within the same org.
 *
 * <p>Nested under {@code /api/v1/orgs/{orgId}} so the existing {@code OrgAccessGuard} verifies the
 * caller is a member and primes {@link org.arguslog.api.security.OrgContext} for RLS.
 */
@RestController
@RequestMapping(
    value = "/api/v1/orgs/{orgId}/me/alert-routing",
    produces = MediaType.APPLICATION_JSON_VALUE)
public class UserAlertRoutingController {

  private final UserAlertRoutingService service;

  public UserAlertRoutingController(UserAlertRoutingService service) {
    this.service = service;
  }

  @GetMapping
  public List<UserAlertRoutingResponse> list(@PathVariable long orgId) {
    UUID userId = AuthActor.currentUserId();
    return service.listMine(orgId, userId).stream().map(UserAlertRoutingResponse::from).toList();
  }

  @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
  public ResponseEntity<UserAlertRoutingResponse> create(
      @PathVariable long orgId, @RequestBody UserAlertRoutingRequest body) {
    UUID userId = AuthActor.currentUserId();
    if (body == null || body.destinationId() == null) {
      throw new InvalidRoutingRequestException("destinationId is required");
    }
    Mode mode;
    try {
      mode = Mode.fromString(body.mode());
    } catch (IllegalArgumentException e) {
      throw new InvalidRoutingRequestException("mode must be 'additive' or 'replace'");
    }
    UserAlertRoutingOverride created =
        service.create(orgId, userId, body.projectId(), body.destinationId(), mode);
    return ResponseEntity.created(URI.create(String.valueOf(created.id())))
        .body(UserAlertRoutingResponse.from(created));
  }

  @PatchMapping(value = "/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
  public UserAlertRoutingResponse update(
      @PathVariable long orgId, @PathVariable long id, @RequestBody UserAlertRoutingRequest body) {
    UUID userId = AuthActor.currentUserId();
    if (body == null || body.destinationId() == null) {
      throw new InvalidRoutingRequestException("destinationId is required");
    }
    Mode mode;
    try {
      mode = Mode.fromString(body.mode());
    } catch (IllegalArgumentException e) {
      throw new InvalidRoutingRequestException("mode must be 'additive' or 'replace'");
    }
    return service
        .update(orgId, userId, id, body.projectId(), body.destinationId(), mode)
        .map(UserAlertRoutingResponse::from)
        .orElseThrow(() -> AccessException.notFound(id));
  }

  @DeleteMapping("/{id}")
  public ResponseEntity<Void> delete(@PathVariable long orgId, @PathVariable long id) {
    UUID userId = AuthActor.currentUserId();
    if (!service.delete(orgId, userId, id)) {
      throw AccessException.notFound(id);
    }
    return ResponseEntity.noContent().build();
  }

  @ExceptionHandler(UnknownDestinationException.class)
  ResponseEntity<ProblemDetail> handleUnknownDestination(UnknownDestinationException e) {
    ProblemDetail body = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage());
    body.setTitle("Unknown alert destination");
    body.setType(URI.create("https://arguslog.org/problems/unknown-alert-destination"));
    return ResponseEntity.status(HttpStatus.BAD_REQUEST)
        .contentType(MediaType.APPLICATION_PROBLEM_JSON)
        .body(body);
  }

  @ExceptionHandler(InvalidRoutingRequestException.class)
  ResponseEntity<ProblemDetail> handleInvalid(InvalidRoutingRequestException e) {
    ProblemDetail body = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage());
    body.setTitle("Invalid routing request");
    body.setType(URI.create("https://arguslog.org/problems/invalid-routing-request"));
    return ResponseEntity.status(HttpStatus.BAD_REQUEST)
        .contentType(MediaType.APPLICATION_PROBLEM_JSON)
        .body(body);
  }

  @ExceptionHandler(DuplicateRowException.class)
  ResponseEntity<ProblemDetail> handleDuplicate(DuplicateRowException e) {
    ProblemDetail body = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, e.getMessage());
    body.setTitle("Duplicate alert routing override");
    body.setType(URI.create("https://arguslog.org/problems/duplicate-alert-routing"));
    return ResponseEntity.status(HttpStatus.CONFLICT)
        .contentType(MediaType.APPLICATION_PROBLEM_JSON)
        .body(body);
  }

  public record UserAlertRoutingRequest(
      @JsonProperty("projectId") Long projectId,
      @JsonProperty("destinationId") Long destinationId,
      @JsonProperty("mode") String mode) {}

  public record UserAlertRoutingResponse(
      @JsonProperty("id") long id,
      @JsonProperty("orgId") long orgId,
      @JsonProperty("userId") UUID userId,
      @JsonProperty("projectId") Long projectId,
      @JsonProperty("destinationId") long destinationId,
      @JsonProperty("mode") String mode,
      @JsonProperty("createdAt") Instant createdAt) {

    static UserAlertRoutingResponse from(UserAlertRoutingOverride o) {
      return new UserAlertRoutingResponse(
          o.id(),
          o.orgId(),
          o.userId(),
          o.projectId(),
          o.destinationId(),
          o.mode().dbValue(),
          o.createdAt());
    }
  }

  static class InvalidRoutingRequestException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    InvalidRoutingRequestException(String message) {
      super(message);
    }
  }
}
