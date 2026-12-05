package com.lesconstructionssapete.stempyerpserver.modules.system.numbering;

import java.util.Arrays;
import java.util.Collection;

import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.numbering.DocumentType;
import com.lesconstructionssapete.stempyerpserver.platform.numbering.Mode;
import com.lesconstructionssapete.stempyerpserver.platform.web.Screen;

/**
 * The number series screen for GET /meta (docs/ARCHITECTURE.md §21.7,
 * §23.12): series, their counters and the document types, served by
 * NumberingController under /numbering. The client builds the screen itself;
 * this gives it the words, what the caller may do, and the labels of every
 * code the API returns.
 *
 * <ul>
 * <li>Seen by holders of numbering.series.read, like the routes.
 * <li>{@code can}: manage (create and change series, move counters up),
 * history (a series' audit history).
 * <li>{@code texts}: the API's field names, then headings and buttons.
 * <li>{@code values}: mode; documentType, one per declared document type, so
 * its name is translated; parameter, one per parameter any type declares
 * (STORE_NO), when there is one. Their labels are
 * "screen.numberSeries.value.documentType.{key}" and
 * "screen.numberSeries.value.parameter.{NAME}", in the bundle of the module
 * that declares the type.
 * </ul>
 */
final class NumberingScreen {

  static final String KEY = "numberSeries";

  private NumberingScreen() {
  }

  /** @param types every declared document type (frozen in phase 1b, long before routes) */
  static Screen of(Collection<DocumentType> types) {
    Screen screen = Screen.of(KEY, "/numbering").permission(NumberingService.READ)
        .capability("manage", NumberingService.MANAGE)
        .capability("history", AuditLog.READ_PERMISSION)
        // a series (SeriesView, SeriesFields)
        .texts("documentType", "typeRegistered", "code", "description", "pattern", "mode", "startValue",
            "isDefault", "isEnabled", "used", "createdAt", "createdBy", "updatedAt", "updatedBy")
        // a counter (CounterView) and the set-next body
        .texts("scope", "params", "lastNumber", "nextNumber", "next")
        // a document type (DocumentTypeView)
        .texts("parameters", "gaplessRequired", "defaultSeries")
        // headings and buttons
        .texts("seriesList", "counters", "documentTypes", "setNext", "noCounters", "typeNotRegistered",
            "frozenWhenUsed")
        .values("mode", Arrays.stream(Mode.values()).map(Enum::name).toArray(String[]::new))
        .values("documentType", types.stream().map(DocumentType::key).sorted().toArray(String[]::new));
    String[] parameters = types.stream().flatMap(t -> t.parameters().stream()).distinct().sorted()
        .toArray(String[]::new);
    if (parameters.length > 0) {
      screen.values("parameter", parameters);
    }
    return screen;
  }
}
