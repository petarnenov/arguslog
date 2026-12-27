package org.arguslog.api.application;

import io.micronaut.transaction.annotation.Transactional;
import jakarta.inject.Singleton;
import java.util.Optional;
import org.arguslog.api.application.port.IssueRepository;
import org.arguslog.api.domain.Issue;

@Singleton
public class GetIssueService implements GetIssueUseCase {

  private final IssueRepository repository;

  public GetIssueService(IssueRepository repository) {
    this.repository = repository;
  }

  @Override
  @Transactional(readOnly = true)
  public Optional<Issue> get(long projectId, long issueId) {
    return repository.findByProjectAndId(projectId, issueId);
  }
}
