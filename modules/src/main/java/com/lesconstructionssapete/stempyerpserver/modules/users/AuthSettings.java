package com.lesconstructionssapete.stempyerpserver.modules.users;

import java.time.Duration;
import java.util.Objects;

import com.lesconstructionssapete.stempyerpserver.platform.config.Settings;

/**
 * Session and login policy, read from the auth.* settings
 * (application.properties).
 *
 * @param idleTimeout     a session unused for this long ends
 * @param maxLifetime     a session ends this long after login, used or not
 * @param maxFailedLogins failed logins (per user + client IP) before lockout
 * @param lockout         how long the lockout window lasts
 * @param permissionCacheTtl how long a user's permissions in a company are
 *                        kept in memory; changes made through the server
 *                        apply at once, this only bounds changes made outside
 *                        it (SQL, CLI commands). Zero = no caching.
 * @param posIdleTimeout  a POS session unused for this long ends
 *                        (docs/ARCHITECTURE.md §37.6); at most idleTimeout,
 *                        so it ends no later than its account session
 * @param tillLifetime    how long a store account's session lasts from the
 *                        first employee's sign-in with it on a till (§37.8),
 *                        used or not: it has no idle timeout
 */
public record AuthSettings(Duration idleTimeout, Duration maxLifetime, int maxFailedLogins, Duration lockout,
    Duration permissionCacheTtl, Duration posIdleTimeout, Duration tillLifetime) {

  public static final Duration DEFAULT_TILL_LIFETIME = Duration.ofDays(90);

  /** The POS idle timeout: 30 minutes, or the account's if that is shorter. */
  public static final Duration DEFAULT_POS_IDLE_TIMEOUT = Duration.ofMinutes(30);

  /** With the default POS idle timeout. */
  public AuthSettings(Duration idleTimeout, Duration maxLifetime, int maxFailedLogins, Duration lockout,
      Duration permissionCacheTtl) {
    this(idleTimeout, maxLifetime, maxFailedLogins, lockout, permissionCacheTtl,
        idleTimeout == null || idleTimeout.compareTo(DEFAULT_POS_IDLE_TIMEOUT) >= 0 ? DEFAULT_POS_IDLE_TIMEOUT
            : idleTimeout, DEFAULT_TILL_LIFETIME);
  }

  public AuthSettings {
    Objects.requireNonNull(idleTimeout, "idleTimeout");
    Objects.requireNonNull(maxLifetime, "maxLifetime");
    Objects.requireNonNull(lockout, "lockout");
    Objects.requireNonNull(permissionCacheTtl, "permissionCacheTtl");
    if (permissionCacheTtl.isNegative()) {
      throw new IllegalArgumentException("permissionCacheTtl must be >= 0");
    }
    if (idleTimeout.isNegative() || idleTimeout.isZero() || maxLifetime.compareTo(idleTimeout) < 0) {
      throw new IllegalArgumentException("need 0 < idleTimeout <= maxLifetime");
    }
    Objects.requireNonNull(posIdleTimeout, "posIdleTimeout");
    if (posIdleTimeout.isNegative() || posIdleTimeout.isZero() || posIdleTimeout.compareTo(idleTimeout) > 0) {
      throw new IllegalArgumentException("need 0 < posIdleTimeout <= idleTimeout");
    }
    Objects.requireNonNull(tillLifetime, "tillLifetime");
    if (tillLifetime.isNegative() || tillLifetime.isZero()) {
      throw new IllegalArgumentException("tillLifetime must be > 0");
    }
    if (maxFailedLogins < 1) {
      throw new IllegalArgumentException("maxFailedLogins must be >= 1");
    }
  }

  /** auth.* settings; anything absent keeps its {@link #defaults()} value. */
  public static AuthSettings from(Settings s) {
    AuthSettings d = defaults();
    Duration idle = s.getDuration("auth.session.idleTimeout", d.idleTimeout());
    return new AuthSettings(idle,
        s.getDuration("auth.session.maxLifetime", d.maxLifetime()),
        s.getInt("auth.login.maxFailures", d.maxFailedLogins()),
        s.getDuration("auth.login.lockout", d.lockout()),
        s.getDuration("auth.permissions.cacheTtl", d.permissionCacheTtl()),
        s.getDuration("auth.posSession.idleTimeout",
            idle.compareTo(DEFAULT_POS_IDLE_TIMEOUT) >= 0 ? DEFAULT_POS_IDLE_TIMEOUT : idle),
        s.getDuration("auth.tillSession.maxLifetime", d.tillLifetime()));
  }

  /**
   * A workday of inactivity, a week at most, 5 failures per 15 minutes,
   * permissions cached 5 minutes, a POS session idle for 30 minutes.
   */
  public static AuthSettings defaults() {
    return new AuthSettings(Duration.ofHours(8), Duration.ofDays(7), 5, Duration.ofMinutes(15),
        Duration.ofMinutes(5));
  }
}
