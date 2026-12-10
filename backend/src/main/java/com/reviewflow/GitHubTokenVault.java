package com.reviewflow;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Encrypts provider tokens at rest. Uses a dedicated integration key, falling back only for local
 * compatibility.
 */
@Component
public class GitHubTokenVault {
  private static final int NONCE_BYTES = 12;
  private static final int TAG_BITS = 128;
  private final SecretKeySpec key;
  private final SecureRandom random = new SecureRandom();

  public GitHubTokenVault(
      @Value(
              "${application.integrations.github-token-encryption-key:${application.security.jwt.secret-key}}")
          String keyMaterial) {
    try {
      byte[] derived =
          MessageDigest.getInstance("SHA-256")
              .digest(
                  ("reviewflow:github-token:v1:" + keyMaterial).getBytes(StandardCharsets.UTF_8));
      this.key = new SecretKeySpec(derived, "AES");
    } catch (Exception e) {
      throw new IllegalStateException("Unable to initialize GitHub credential encryption", e);
    }
  }

  public String encrypt(String token) {
    try {
      byte[] nonce = new byte[NONCE_BYTES];
      random.nextBytes(nonce);
      Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
      cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, nonce));
      byte[] ciphertext = cipher.doFinal(token.getBytes(StandardCharsets.UTF_8));
      return Base64.getEncoder()
          .encodeToString(
              ByteBuffer.allocate(nonce.length + ciphertext.length)
                  .put(nonce)
                  .put(ciphertext)
                  .array());
    } catch (Exception e) {
      throw new IllegalStateException("Unable to encrypt GitHub credential", e);
    }
  }

  public String decrypt(String value) {
    try {
      byte[] payload = Base64.getDecoder().decode(value);
      if (payload.length <= NONCE_BYTES + 16)
        throw new IllegalArgumentException("Invalid encrypted credential");
      ByteBuffer buffer = ByteBuffer.wrap(payload);
      byte[] nonce = new byte[NONCE_BYTES];
      buffer.get(nonce);
      byte[] ciphertext = new byte[buffer.remaining()];
      buffer.get(ciphertext);
      Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
      cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, nonce));
      return new String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8);
    } catch (Exception e) {
      throw new IllegalStateException(
          "Stored GitHub credential could not be decrypted; reconnect the account", e);
    }
  }
}
