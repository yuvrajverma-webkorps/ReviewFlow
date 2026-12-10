package com.reviewflow;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

@Service
public class WorkloadCacheService {
  private static final String PREFIX = "reviewflow:workload:team:";
  private final StringRedisTemplate redis;
  private final ObjectMapper json;

  public WorkloadCacheService(StringRedisTemplate redis, ObjectMapper json) {
    this.redis = redis;
    this.json = json;
  }

  public List<Map<String, Object>> get(Long teamId) {
    if (teamId == null) return null;
    try {
      String raw = redis.opsForValue().get(PREFIX + teamId);
      return raw == null ? null : json.readValue(raw, new TypeReference<>() {});
    } catch (Exception ignored) {
      return null;
    }
  }

  public void put(Long teamId, List<Map<String, Object>> rows) {
    if (teamId == null) return;
    try {
      redis
          .opsForValue()
          .set(PREFIX + teamId, json.writeValueAsString(rows), Duration.ofSeconds(20));
    } catch (Exception ignored) {
      /* Database reads remain available when Redis is down. */
    }
  }

  public void invalidateAll() {
    try {
      var keys = redis.keys(PREFIX + "*");
      if (keys != null && !keys.isEmpty()) redis.delete(keys);
    } catch (Exception ignored) {
      /* Entries expire after 20 seconds. */
    }
  }
}
