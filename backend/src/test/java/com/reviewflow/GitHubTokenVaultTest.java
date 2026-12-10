package com.reviewflow;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class GitHubTokenVaultTest {
  private final GitHubTokenVault vault =
      new GitHubTokenVault("test-only signing material long enough to initialize the vault");

  @Test
  void encryptsWithFreshNonceAndRoundTrips() {
    String token = "github_pat_example-secret";
    String first = vault.encrypt(token);
    String second = vault.encrypt(token);

    assertNotEquals(first, second);
    assertEquals(token, vault.decrypt(first));
    assertEquals(token, vault.decrypt(second));
  }

  @Test
  void rejectsTamperedCiphertext() {
    String encrypted = vault.encrypt("github_pat_example-secret");
    char replacement = encrypted.charAt(encrypted.length() - 1) == 'A' ? 'B' : 'A';
    String tampered = encrypted.substring(0, encrypted.length() - 1) + replacement;

    assertThrows(IllegalStateException.class, () -> vault.decrypt(tampered));
  }
}
