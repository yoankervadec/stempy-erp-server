package com.lesconstructionssapete.stempyerpserver.platform.web;

import java.util.Objects;

/**
 * A figure of the Role Center (docs/ARCHITECTURE.md §23.15 D16): one figure
 * of a report, run by the server with its parameters, e.g. the month's net
 * sales. Declared in code by its module (EntityEndpoints.kpi) and shown by
 * GET /home to whoever may run the report.
 *
 * <pre>
 * Kpi.of("salesThisMonth", Link.toReport("salesStatistics")
 *     .param("from", Link.startOfMonth()).param("to", Link.today()), "netSales")
 * </pre>
 *
 * The parameters are constants or relative dates, filled in from the
 * company's today. Its label is "kpi.{key}"; ModuleHost refuses to start
 * without it, or when the report or its figure doesn't exist.
 *
 * @param key    unique among KPIs, stable (the client's preferences)
 * @param link   a report link
 * @param figure the path of one of the report's figures
 */
public record Kpi(String key, Link link, String figure) {

  public Kpi {
    if (key == null || !key.matches("[a-z][A-Za-z0-9]*")) {
      throw new IllegalArgumentException("Invalid KPI key: " + key);
    }
    Objects.requireNonNull(link, "link");
    Objects.requireNonNull(figure, "figure");
    if (link.kind() != Link.Kind.REPORT) {
      throw new IllegalArgumentException("KPI " + key + ": a KPI is a report's figure; give it Link.toReport(...)");
    }
    if (link.unless() != null) {
      throw new IllegalArgumentException("KPI " + key + ": unless() needs a row, a KPI has none");
    }
    for (Link.Value v : link.values()) {
      if (!(v instanceof Link.Constant) && !(v instanceof Link.Relative)) {
        throw new IllegalArgumentException("KPI " + key + ": parameters are constants or relative dates");
      }
    }
  }

  public static Kpi of(String key, Link link, String figure) {
    return new Kpi(key, link, figure);
  }
}
