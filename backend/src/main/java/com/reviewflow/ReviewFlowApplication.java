package com.reviewflow;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class ReviewFlowApplication {
  public static void main(String[] args) {
    SpringApplication.run(ReviewFlowApplication.class, args);
  }
}
