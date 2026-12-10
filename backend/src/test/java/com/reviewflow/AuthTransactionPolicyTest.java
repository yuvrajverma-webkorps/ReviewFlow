package com.reviewflow;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

class AuthTransactionPolicyTest {
  @Test
  void failedLoginTransactionCommitsSecurityAudit() throws Exception {
    var method = AuthService.class.getMethod("login", String.class, String.class, String.class);
    var tx = method.getAnnotation(Transactional.class);
    assertTrue(List.of(tx.noRollbackFor()).contains(ResponseStatusException.class));
  }
}
