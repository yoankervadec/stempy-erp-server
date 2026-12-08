package com.lesconstructionssapete.stempyerpserver.platform.i18n;

/**
 * The bundle keys of the UI labels (docs/ARCHITECTURE.md §23.5), in one place
 * so the server and the completeness tests agree. Where two keys are given,
 * the first is the resource's own and the second the shared one in the
 * platform bundle (field.createdAt...), tried in that order.
 */
public final class LabelKeys {

  private LabelKeys() {
  }

  /** A menu group: the module name ("gl", "masterdata.items"). */
  public static String module(String moduleName) {
    return "module." + moduleName;
  }

  /** A resource, plural ("Products"). */
  public static String resource(String resourceKey) {
    return resourceKey;
  }

  /** A resource, singular ("Product"). */
  public static String resourceOne(String resourceKey) {
    return resourceKey + ".one";
  }

  public static String[] field(String resourceKey, String fieldName) {
    return new String[] { resourceKey + ".field." + fieldName, "field." + fieldName };
  }

  /** "enum.AccountType.ASSET": by the enum's simple name, wherever it is used. */
  public static String enumValue(Enum<?> value) {
    return "enum." + value.getDeclaringClass().getSimpleName() + "." + value.name();
  }

  /**
   * One value of a field whose values are known at startup (Field.oneOf):
   * "numberSeries.value.documentType.gl.journal-entry".
   */
  public static String fieldValue(String resourceKey, String fieldName, String value) {
    return resourceKey + ".value." + fieldName + "." + value;
  }

  /** A resource action's button ("Reverse"). */
  public static String action(String resourceKey, String action) {
    return resourceKey + ".action." + action;
  }

  /** Its confirmation question; {placeholders} are the record's fields. */
  public static String actionConfirm(String resourceKey, String action) {
    return action(resourceKey, action) + ".confirm";
  }

  /** Its confirmation on selected rows (§23.15 B8); {count} is how many. */
  public static String actionBulkConfirm(String resourceKey, String action) {
    return action(resourceKey, action) + ".bulkConfirm";
  }

  /** One of its parameters: its own label, else the field label of the same name. */
  public static String[] actionParam(String resourceKey, String action, String param) {
    String[] field = field(resourceKey, param);
    return new String[] { action(resourceKey, action) + ".param." + param, field[0], field[1] };
  }

  /** A layout section: the resource's own, else a shared one ("section.general"). */
  public static String[] section(String resourceKey, String section) {
    return new String[] { resourceKey + ".section." + section, "section." + section };
  }

  /** A layout collection: the resource's own, else the child entity's plural label. */
  public static String[] collection(String resourceKey, String collection, String childKey) {
    return new String[] { resourceKey + ".collection." + collection, resource(childKey) };
  }

  /** A record tab: the resource's own, else a shared one ("tab.history"). */
  public static String[] tab(String resourceKey, String tab) {
    return new String[] { resourceKey + ".tab." + tab, "tab." + tab };
  }

  /** A text a custom tab shows: its own, else the field label of the same name. */
  public static String[] tabText(String resourceKey, String tab, String text) {
    return new String[] { resourceKey + ".tab." + tab + "." + text, "field." + text };
  }

  /** A screen's title ("screen.accessMember"). */
  public static String screen(String screenKey) {
    return "screen." + screenKey;
  }

  /** A text a screen shows: its own, else the field label of the same name. */
  public static String[] screenText(String screenKey, String text) {
    return new String[] { "screen." + screenKey + ".text." + text, "field." + text };
  }

  /** One value of a screen's value list ("screen.accessMember.value.effect.GRANT"). */
  public static String screenValue(String screenKey, String list, String value) {
    return "screen." + screenKey + ".value." + list + "." + value;
  }

  /** A report's title ("report.glTrialBalance"). */
  public static String report(String reportKey) {
    return "report." + reportKey;
  }

  /** One of its parameters: its own label, else a shared field label of the same name. */
  public static String[] reportParam(String reportKey, String param) {
    return new String[] { report(reportKey) + ".param." + param, "field." + param };
  }

  /** One of its columns, by path ("report.glTrialBalance.column.amounts.closing"). */
  public static String reportColumn(String reportKey, String column) {
    return report(reportKey) + ".column." + column;
  }

  /** One of its figures ("report.glAccountLedger.figure.opening"). */
  public static String reportFigure(String reportKey, String figure) {
    return report(reportKey) + ".figure." + figure;
  }

  /** A layout's FactBox ("customer.factbox.statistics", §23.15 D16). */
  public static String factbox(String resourceKey, String name) {
    return resourceKey + ".factbox." + name;
  }

  /** A Role Center KPI ("kpi.salesThisMonth", §23.15 D16). */
  public static String kpi(String kpiKey) {
    return "kpi." + kpiKey;
  }

  /** A Role Center cue's label ("cue.salesDraftInvoices", §23.15 D15). */
  public static String cue(String cueKey) {
    return "cue." + cueKey;
  }

  /** An audit action ("CREATED", "POSTED"). */
  public static String auditAction(String action) {
    return "audit.action." + action;
  }
}
