package com.lesconstructionssapete.stempyerpserver.modules.devices.operations;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.devices.WorkstationRepository;
import com.lesconstructionssapete.stempyerpserver.modules.devices.WorkstationRepository.KeyMatch;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.security.SessionTokens;

/**
 * The company's live workstation a device key is paired to, and records that
 * it was seen: last_seen_at is written at most every {@link #TOUCH_INTERVAL},
 * not on every check. A missing, malformed or unknown key finds nothing.
 */
public class FindWorkstationByKeyOperation implements Operation<FindWorkstationByKeyOperation.Input,
    Optional<KeyMatch>> {

  public static final Duration TOUCH_INTERVAL = Duration.ofMinutes(5);
  /** A key is 43 characters (SessionTokens.newToken); anything much longer isn't one. */
  private static final int MAX_KEY_LENGTH = 100;

  public record Input(long companyId, String deviceKey, Instant now) {
    @Override
    public String toString() {
      return "Input[companyId=" + companyId + ", now=" + now + "]";
    }
  }

  private final WorkstationRepository repository;

  public FindWorkstationByKeyOperation(WorkstationRepository repository) {
    this.repository = repository;
  }

  @Override
  public Optional<KeyMatch> execute(UnitOfWork uow, Input in) {
    String key = in.deviceKey() == null ? "" : in.deviceKey().strip();
    if (key.isEmpty() || key.length() > MAX_KEY_LENGTH) {
      return Optional.empty();
    }
    Optional<KeyMatch> found = repository.findByKey(uow, in.companyId(), SessionTokens.hash(key));
    found.filter(w -> w.lastSeenAt() == null || w.lastSeenAt().isBefore(in.now().minus(TOUCH_INTERVAL)))
        .ifPresent(w -> repository.touch(uow, in.companyId(), w.id(), in.now()));
    return found;
  }
}
