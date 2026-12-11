package com.lesconstructionssapete.stempyerpserver.platform.setup;

import java.util.Optional;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * How one resource of a setup profile is written (docs/ARCHITECTURE.md §34):
 * the rows of {@code company-setup/<profile>/<resource>.json}, one call per
 * row, through the resource's normal write path, in the transaction that
 * sets the company up. A module registers one per resource it owns
 * (ERPModule.registerSetupSteps); they run in registration order, so a step
 * may refer to the rows of the steps before it.
 *
 * A row has the API's field names. A reference may name its target by its
 * code (its title field) instead of its id: {"parentId": "1000"}. Texts given
 * per language ({"fr": "...", "en": "..."}) are already reduced to the
 * company's language.
 *
 * Setup only adds: a row the company already has (by its code, or the one
 * row of a per-company setup) is skipped and reported, never changed, so a
 * profile can be applied to a company in use, and two profiles may hold the
 * same row.
 */
public interface SetupStep {

  /** The file name, without .json: currencies, gl-accounts, sales-setup... */
  String resource();

  /**
   * Writes one row. Throws as the resource's API would
   * (ValidationFailedException, ConflictException...); the caller says which
   * profile, file and row.
   */
  void create(UnitOfWork uow, SetupContext ctx, ObjectNode row);

  /**
   * What identifies {@code row} when the company already has it ("CAD",
   * "GST_5"...), so setup skips it; empty when it is new, or when the row is
   * too broken to tell (create then reports why).
   */
  Optional<String> existing(UnitOfWork uow, SetupContext ctx, ObjectNode row);

  /** Writes one row (create's contract). */
  @FunctionalInterface
  interface Writer {
    void create(UnitOfWork uow, SetupContext ctx, ObjectNode row);
  }

  /** Finds a row the company already has (existing's contract). */
  @FunctionalInterface
  interface Finder {
    Optional<String> existing(UnitOfWork uow, SetupContext ctx, ObjectNode row);
  }

  /**
   * A step for {@code resource} whose existing rows {@code finder} finds and
   * whose new ones {@code writer} writes: a module's hand-written path.
   */
  static SetupStep of(String resource, Finder finder, Writer writer) {
    return new SetupStep() {
      @Override
      public String resource() {
        return resource;
      }

      @Override
      public void create(UnitOfWork uow, SetupContext ctx, ObjectNode row) {
        writer.create(uow, ctx, row);
      }

      @Override
      public Optional<String> existing(UnitOfWork uow, SetupContext ctx, ObjectNode row) {
        return finder.existing(uow, ctx, row);
      }
    };
  }
}
