package com.lesconstructionssapete.stempyerpserver.platform.setup;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * How one resource of a setup profile is written (docs/FOUNDATION.md F11):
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

  /** Writes one row (create's contract). */
  @FunctionalInterface
  interface Writer {
    void create(UnitOfWork uow, SetupContext ctx, ObjectNode row);
  }

  /** A step for {@code resource} whose rows {@code writer} writes: a module's hand-written path. */
  static SetupStep of(String resource, Writer writer) {
    return new SetupStep() {
      @Override
      public String resource() {
        return resource;
      }

      @Override
      public void create(UnitOfWork uow, SetupContext ctx, ObjectNode row) {
        writer.create(uow, ctx, row);
      }
    };
  }
}
