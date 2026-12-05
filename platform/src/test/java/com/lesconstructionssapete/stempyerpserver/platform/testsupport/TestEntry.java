package com.lesconstructionssapete.stempyerpserver.platform.testsupport;

import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;

/** Test-only: an entry posted by a document, as a journal entry is (docs/ARCHITECTURE.md §23.15 C12). */
public final class TestEntry {
  public static final EntityDefinition<TestEntry> DEF = EntityDefinition.of("entry", "entries", TestEntry::new);

  public static final Field<TestEntry, Long> ID = DEF.id("id", e -> e.id, (e, v) -> e.id = v);
  public static final Field<TestEntry, String> SOURCE_TYPE = DEF.string("sourceType", "source_type",
      e -> e.sourceType, (e, v) -> e.sourceType = v).filterable();
  public static final Field<TestEntry, Long> SOURCE_ID = DEF.integer("sourceId", "source_id", e -> e.sourceId,
      (e, v) -> e.sourceId = v).filterable();
  public static final Field<TestEntry, String> SOURCE_NO = DEF.string("sourceNo", "source_no", e -> e.sourceNo,
      (e, v) -> e.sourceNo = v);

  public Long id;
  public String sourceType;
  public Long sourceId;
  public String sourceNo;
}
