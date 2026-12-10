package com.reviewflow;

public final class ReviewerScoringService {
  private ReviewerScoringService() {}

  public static int score(int skillMatch, int remainingCapacity, int expertise, int performance) {
    return (int)
        Math.round(
            clamp(skillMatch) * .40
                + clamp(remainingCapacity) * .25
                + clamp(expertise) * .20
                + clamp(performance) * .15);
  }

  private static int clamp(int value) {
    return Math.max(0, Math.min(100, value));
  }
}
