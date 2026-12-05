package com.lesconstructionssapete.stempyerpserver.platform.web;

import java.util.Objects;

/**
 * A tile of the Role Center (docs/ARCHITECTURE.md §23.15 D15): a filtered
 * list and how many rows it holds right now, e.g. the draft invoices.
 * Declared in code by its module (EntityEndpoints.cue) and shown by GET
 * /home to whoever can read its list, so the permissions a role holds decide
 * the cues it sees.
 *
 * <pre>
 * Cue.of("salesDraftInvoices", Link.toList("salesInvoice")
 *     .where("status", Operator.EQUALS, Link.value("DRAFT")))
 * Cue.of("glEntriesThisMonth", Link.toList("glJournalEntry")
 *     .where("postingDate", Operator.GREATER_THAN_OR_EQUALS, Link.startOfMonth()))
 * </pre>
 *
 * The link's values are constants or relative dates (Link.today(),
 * Link.startOfMonth()): there is no row to take one from. Its label is
 * "cue.{key}" (ModuleHost refuses to start without it), its target and
 * fields are checked like every link (ResourceCatalog.checkLinks).
 *
 * @param key  unique among cues, stable: the client keeps its preferences
 *             (hidden, order) by it
 * @param link a list link
 */
public record Cue(String key, Link link) {

  public Cue {
    if (key == null || !key.matches("[a-z][A-Za-z0-9]*")) {
      throw new IllegalArgumentException("Invalid cue key: " + key);
    }
    Objects.requireNonNull(link, "link");
    if (link.kind() != Link.Kind.LIST) {
      throw new IllegalArgumentException("Cue " + key + ": a cue counts a list; give it Link.toList(...)");
    }
    if (link.unless() != null) {
      throw new IllegalArgumentException("Cue " + key + ": unless() needs a row, a cue has none");
    }
    for (Link.Condition c : link.where()) {
      if (!(c.value() instanceof Link.Constant) && !(c.value() instanceof Link.Relative)) {
        throw new IllegalArgumentException("Cue " + key + ": " + c.field()
            + " takes a constant or a relative date; a cue has no row or parameters");
      }
    }
  }

  public static Cue of(String key, Link link) {
    return new Cue(key, link);
  }
}
