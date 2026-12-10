package com.reviewflow;

import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

class ReviewFlowApiRequestValidationTest {
  private final ReviewFlowApi api = new ReviewFlowApi(null, null, null, null);

  @Test
  void rejectsOversizedPagesBeforeDatabaseAccess() {
    assertThrows(
        ResponseStatusException.class,
        () -> api.prs(null, null, null, null, null, null, 0, 201, null));
  }

  @Test
  void rejectsReversedPullRequestDateFiltersBeforeDatabaseAccess() {
    assertThrows(
        ResponseStatusException.class,
        () ->
            api.prs(
                null,
                null,
                LocalDate.parse("2026-12-10"),
                LocalDate.parse("2026-12-09"),
                null,
                null,
                0,
                50,
                null));
  }

  @Test
  void rejectsUnsupportedRepositoryProviderFilterBeforeDatabaseAccess() {
    assertThrows(
        ResponseStatusException.class,
        () -> api.prs(null, null, null, null, "GITLAB", null, 0, 50, null));
  }
}
