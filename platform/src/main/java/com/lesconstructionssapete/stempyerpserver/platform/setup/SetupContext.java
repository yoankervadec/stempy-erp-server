package com.lesconstructionssapete.stempyerpserver.platform.setup;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * The company a setup writes into, and who for (docs/ARCHITECTURE.md §34).
 *
 * {@code rc} is in the new company, as the person setting it up, with every
 * declared permission: the steps check none (whoever may set a company up
 * may write what its profiles hold), but field permissions still need one
 * to let a field through. Warnings (a skipped permission...) are reported
 * with the result.
 */
public final class SetupContext {

  private final RequestContext rc;
  private final List<String> warnings = new ArrayList<>();

  public SetupContext(RequestContext rc) {
    this.rc = Objects.requireNonNull(rc, "rc");
  }

  public RequestContext rc() {
    return rc;
  }

  public long companyId() {
    return rc.companyId();
  }

  public void warn(String warning) {
    warnings.add(Objects.requireNonNull(warning, "warning"));
  }

  public List<String> warnings() {
    return List.copyOf(warnings);
  }
}
