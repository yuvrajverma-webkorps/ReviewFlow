package com.reviewflow;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class ReviewerScoringServiceTest {
  @Test
  void combinesWeightedSignals() {
    assertEquals(85, ReviewerScoringService.score(100, 60, 80, 90));
  }

  @Test
  void clampsInputs() {
    assertEquals(0, ReviewerScoringService.score(-5, -1, -8, -2));
    assertEquals(100, ReviewerScoringService.score(200, 1000, 150, 100));
  }

  @Test
  void availableCapacityAffectsScore() {
    assertTrue(
        ReviewerScoringService.score(80, 80, 80, 80)
            > ReviewerScoringService.score(80, 20, 80, 80));
  }
}
