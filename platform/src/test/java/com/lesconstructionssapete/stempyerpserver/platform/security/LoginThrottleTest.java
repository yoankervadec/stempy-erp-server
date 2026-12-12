package com.lesconstructionssapete.stempyerpserver.platform.security;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import com.lesconstructionssapete.stempyerpserver.platform.error.RateLimitedException;

class LoginThrottleTest {

  /** A clock the test moves by hand. */
  private static final class TestClock extends Clock {
    Instant now = Instant.parse("2026-01-01T08:00:00Z");

    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return now;
    }
  }

  private final TestClock clock = new TestClock();
  private final LoginThrottle throttle = new LoginThrottle(3, Duration.ofMinutes(15), clock);

  private void fail(String key, int times) {
    for (int i = 0; i < times; i++) {
      throttle.checkAllowed(key);
      throttle.recordFailure(key);
    }
  }

  @Test
  void locksAfterMaxFailures() {
    fail("u1|ip", 3);
    assertThrows(RateLimitedException.class, () -> throttle.checkAllowed("u1|ip"));
  }

  @Test
  void otherKeysAreUnaffected() {
    fail("u1|ip", 3);
    assertDoesNotThrow(() -> throttle.checkAllowed("u1|other-ip"));
    assertDoesNotThrow(() -> throttle.checkAllowed("u2|ip"));
  }

  @Test
  void unlocksWhenTheWindowPasses() {
    fail("u1|ip", 3);
    clock.now = clock.now.plus(Duration.ofMinutes(15));
    assertDoesNotThrow(() -> throttle.checkAllowed("u1|ip"));
  }

  @Test
  void successResetsTheCount() {
    fail("u1|ip", 2);
    throttle.recordSuccess("u1|ip");
    fail("u1|ip", 2);
    assertDoesNotThrow(() -> throttle.checkAllowed("u1|ip"));
  }

  @Test
  void aReservedAttemptCountsUntilItSucceeds() {
    throttle.reserve("u1|ip");
    throttle.reserve("u1|ip");
    throttle.reserve("u1|ip"); // three attempts in flight or failed: the limit
    assertThrows(RateLimitedException.class, () -> throttle.reserve("u1|ip"));
    throttle.recordSuccess("u1|ip");
    assertDoesNotThrow(() -> throttle.reserve("u1|ip"));
  }

  @Test
  void aReleasedAttemptLeavesTheOthersCounted() {
    throttle.reserve("till");
    throttle.reserve("till"); // succeeded
    throttle.release("till");
    throttle.reserve("till");
    throttle.reserve("till"); // the limit: two failures and this one in flight
    assertThrows(RateLimitedException.class, () -> throttle.reserve("till"));
    throttle.release("till");
    throttle.release("till");
    throttle.release("till"); // back to none: the key is gone
    throttle.release("till"); // harmless
    fail("till", 2);
    assertDoesNotThrow(() -> throttle.checkAllowed("till"));
  }

  @Test
  void parallelAttemptsStopAtTheLimit() throws Exception {
    int threads = 32;
    ExecutorService pool = Executors.newFixedThreadPool(threads);
    try {
      CountDownLatch start = new CountDownLatch(1);
      List<Future<Boolean>> attempts = new ArrayList<>();
      for (int i = 0; i < threads; i++) {
        attempts.add(pool.submit(() -> {
          start.await();
          try {
            throttle.reserve("u1|ip"); // each attempt then fails: nothing clears the key
            return true;
          } catch (RateLimitedException e) {
            return false;
          }
        }));
      }
      start.countDown();
      int through = 0;
      for (Future<Boolean> a : attempts) {
        through += a.get(10, TimeUnit.SECONDS) ? 1 : 0;
      }
      assertEquals(3, through);
    } finally {
      pool.shutdownNow();
    }
  }
}
