package com.lesconstructionssapete.stempyerpserver.modules.system.numbering;

import com.lesconstructionssapete.stempyerpserver.modules.common.Entities;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;
import com.lesconstructionssapete.stempyerpserver.platform.entity.SortKey;
import com.lesconstructionssapete.stempyerpserver.platform.entity.StandardEntity;
import com.lesconstructionssapete.stempyerpserver.platform.numbering.Mode;

/**
 * A number series (number_series, docs/ARCHITECTURE.md §21.7), for the
 * generic reads: list, record, new record and history. Written by
 * NumberingService, whose rules the field declarations can't say (the
 * pattern must parse against its document type, one default per type).
 *
 * documentType's values are the document types this server declares
 * (NumberingModule sets them with oneOf before registering the routes).
 */
public class NumberSeries extends StandardEntity {

  /** The entity name: generic routes and the audit log both use it (SeriesFields.AUDIT_ENTITY). */
  public static final EntityDefinition<NumberSeries> DEF = Entities.define(SeriesFields.AUDIT_ENTITY,
      "number_series", NumberSeries::new);

  public static final Field<NumberSeries, String> DOCUMENT_TYPE = DEF.string("documentType", "document_type",
      s -> s.documentType, (s, v) -> s.documentType = v).required().immutable().maxLength(100);
  public static final Field<NumberSeries, String> CODE = DEF.string("code", "code", s -> s.code,
      (s, v) -> s.code = v).required().immutable().maxLength(50);
  public static final Field<NumberSeries, String> DESCRIPTION = DEF.string("description", "description",
      s -> s.description, (s, v) -> s.description = v).maxLength(255);
  public static final Field<NumberSeries, String> PATTERN = DEF.string("pattern", "pattern", s -> s.pattern,
      (s, v) -> s.pattern = v).required().maxLength(255);
  public static final Field<NumberSeries, Mode> MODE = DEF.enumeration("mode", "mode", Mode.class, s -> s.mode,
      (s, v) -> s.mode = v).required();
  public static final Field<NumberSeries, Long> START_VALUE = DEF.integer("startValue", "start_value",
      s -> s.startValue, (s, v) -> s.startValue = v).min("1").max(String.valueOf(SeriesForm.MAX_NUMBER));
  public static final Field<NumberSeries, Boolean> IS_DEFAULT = DEF.bool("isDefault", "is_default",
      s -> s.isDefault, (s, v) -> s.isDefault = v);
  public static final Field<NumberSeries, Boolean> IS_ENABLED = DEF.bool("isEnabled", "is_enabled",
      s -> s.isEnabled, (s, v) -> s.isEnabled = v);

  /** The series' counters, one per parameter values (its page's table). */
  public static final Relation<NumberSeries, NumberSeriesCounter> COUNTERS_REL = DEF.oneToMany("counters",
      () -> NumberSeriesCounter.DEF, "series_id");

  /** UI hints (docs/ARCHITECTURE.md §23.4); a new series' values are SeriesForm's. */
  static {
    START_VALUE.defaultValue(1L);
    IS_DEFAULT.defaultValue(false);
    IS_ENABLED.defaultValue(true);
    DEF.titleField(CODE).subtitleField(DESCRIPTION)
        .listColumns(DOCUMENT_TYPE, CODE, DESCRIPTION, PATTERN, MODE, IS_DEFAULT, IS_ENABLED)
        .defaultSort(SortKey.asc(DOCUMENT_TYPE), SortKey.asc(CODE));
  }

  private String documentType;
  private String code;
  private String description;
  private String pattern;
  private Mode mode;
  private Long startValue;
  private Boolean isDefault;
  private Boolean isEnabled;
}
