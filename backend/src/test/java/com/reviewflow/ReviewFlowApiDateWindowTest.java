package com.reviewflow;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

class ReviewFlowApiDateWindowTest {
  private Method method() throws Exception {
    Method method =
        ReviewFlowApi.class.getDeclaredMethod("window", LocalDate.class, LocalDate.class);
    method.setAccessible(true);
    return method;
  }

  @Test
  void defaultsToAValidThirtyDayRange() throws Exception {
    var api = new ReviewFlowApi(null, null, null, null);
    assertNotNull(method().invoke(api, null, null));
  }

  @Test
  void rejectsReversedDateRanges() throws Exception {
    var api = new ReviewFlowApi(null, null, null, null);
    var error =
        assertThrows(
            InvocationTargetException.class,
            () ->
                method().invoke(api, LocalDate.parse("2026-12-10"), LocalDate.parse("2026-12-09")));
    assertInstanceOf(ResponseStatusException.class, error.getCause());
  }

  @Test
  void rejectsRangesLongerThan366InclusiveDays() throws Exception {
    var api = new ReviewFlowApi(null, null, null, null);
    var error =
        assertThrows(
            InvocationTargetException.class,
            () ->
                method().invoke(api, LocalDate.parse("2025-01-01"), LocalDate.parse("2026-01-02")));
    assertInstanceOf(ResponseStatusException.class, error.getCause());
  }
}
