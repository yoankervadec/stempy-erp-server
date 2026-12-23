package com.lesconstructionssapete.stempyerpserver.modules.inventory;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * What each demand line holds of the stock at one (product, location), pure
 * (docs/ARCHITECTURE.md §30.5): one run of the allocation job there.
 *
 * <ol>
 * <li>A line holds at most what it wants; a reservation whose line is gone
 * holds nothing.</li>
 * <li>When the lines hold more than is on hand (a sale took reserved stock),
 * the newest orders give it up first.</li>
 * <li>What nobody holds goes to the lines wanting more, oldest order first.
 * Free stock only: a line never takes what another holds.</li>
 * </ol>
 *
 * A line another transaction is changing ({@link Line#quantity} null) is left
 * as it is, and its stock stays held, until the next run.
 */
public final class Allocation {

  private Allocation() {
  }

  /** A document's line, as reservations name it. */
  public record Key(String demandType, long demandId, long lineId) {

    public Key {
      Objects.requireNonNull(demandType, "demandType");
    }
  }

  /**
   * A line at the location, oldest order first.
   *
   * @param quantity what it wants; null: being changed, left as it is
   * @param held     what it holds now
   */
  public record Line(Key key, BigDecimal quantity, BigDecimal held) {
  }

  /**
   * @param held   per line (and per reservation whose line is gone), what it
   *               holds after the run; 0: nothing
   * @param status per line decided (not left as it is): RESERVED or BACKORDERED
   */
  public record Result(Map<Key, BigDecimal> held, Map<Key, DemandStatus> status) {

    public BigDecimal total() {
      return held.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
    }
  }

  /**
   * @param onHand   what is on hand there, below zero when sold below zero
   * @param lines    the demand lines there, oldest order first
   * @param orphaned what reservations hold whose line is gone
   */
  public static Result allocate(BigDecimal onHand, List<Line> lines, Map<Key, BigDecimal> orphaned) {
    Map<Key, BigDecimal> held = new LinkedHashMap<>();
    orphaned.keySet().forEach(k -> held.put(k, BigDecimal.ZERO));
    for (Line l : lines) {
      held.put(l.key(), l.quantity() == null ? l.held() : l.held().min(l.quantity()));
    }
    BigDecimal supply = onHand.max(BigDecimal.ZERO);
    BigDecimal over = sum(held).subtract(supply);
    // stock went: the newest orders give theirs up first
    List<Line> newestFirst = new ArrayList<>(lines);
    Collections.reverse(newestFirst);
    for (Line l : newestFirst) {
      if (over.signum() <= 0) {
        break;
      }
      if (l.quantity() == null) {
        continue;
      }
      BigDecimal give = over.min(held.get(l.key()));
      held.put(l.key(), held.get(l.key()).subtract(give));
      over = over.subtract(give);
    }
    // what nobody holds, oldest order first
    BigDecimal free = supply.subtract(sum(held));
    Map<Key, DemandStatus> status = new LinkedHashMap<>();
    for (Line l : lines) {
      if (l.quantity() == null) {
        continue;
      }
      BigDecimal has = held.get(l.key());
      if (free.signum() > 0 && has.compareTo(l.quantity()) < 0) {
        BigDecimal take = free.min(l.quantity().subtract(has));
        has = has.add(take);
        held.put(l.key(), has);
        free = free.subtract(take);
      }
      status.put(l.key(), has.compareTo(l.quantity()) >= 0 ? DemandStatus.RESERVED : DemandStatus.BACKORDERED);
    }
    return new Result(held, status);
  }

  private static BigDecimal sum(Map<Key, BigDecimal> m) {
    return m.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
  }
}
