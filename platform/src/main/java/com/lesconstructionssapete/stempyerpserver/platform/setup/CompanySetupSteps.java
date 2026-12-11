package com.lesconstructionssapete.stempyerpserver.platform.setup;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

/**
 * Every resource a setup profile may fill, in the order they are written
 * (docs/ARCHITECTURE.md §34): module order (AllModules), then each module's own
 * order. Published by ModuleHost; modules add theirs in
 * ERPModule.registerSetupSteps; frozen afterwards.
 */
public final class CompanySetupSteps {

  private final List<SetupStep> steps = new ArrayList<>();
  private volatile boolean frozen;

  public synchronized CompanySetupSteps register(SetupStep step) {
    if (frozen) {
      throw new IllegalStateException("Setup steps are frozen: register them in registerSetupSteps");
    }
    if (find(step.resource()).isPresent()) {
      throw new IllegalStateException("Setup resource " + step.resource() + " is already registered");
    }
    if (!step.resource().matches("[a-z][a-z0-9-]*")) {
      throw new IllegalArgumentException("Setup resource " + step.resource() + ": lower case, digits and '-'");
    }
    steps.add(step);
    return this;
  }

  public void freeze() {
    frozen = true;
  }

  /** In the order they run. */
  public synchronized List<SetupStep> all() {
    return Collections.unmodifiableList(new ArrayList<>(steps));
  }

  public synchronized Optional<SetupStep> find(String resource) {
    return steps.stream().filter(s -> s.resource().equals(resource)).findFirst();
  }
}
