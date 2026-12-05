package com.lesconstructionssapete.stempyerpserver.modules.system.numbering;

import static com.lesconstructionssapete.stempyerpserver.platform.web.ScreenField.bool;
import static com.lesconstructionssapete.stempyerpserver.platform.web.ScreenField.integer;
import static com.lesconstructionssapete.stempyerpserver.platform.web.ScreenField.json;
import static com.lesconstructionssapete.stempyerpserver.platform.web.ScreenField.oneOf;
import static com.lesconstructionssapete.stempyerpserver.platform.web.ScreenField.string;
import static com.lesconstructionssapete.stempyerpserver.platform.web.ScreenField.timestamp;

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
 * this gives it the fields it shows and edits, the words, what the caller may
 * do, and the labels of every code the API returns. What one series allows is
 * in its own {@code _meta} (NumberingService).
 *
 * <ul>
 * <li>Seen by holders of numbering.series.read, like the routes.
 * <li>{@code can}: manage (create and change series, move counters up),
 * history (a series' audit history).
 * <li>{@code fields}: series and setNext (the body of "set the next number"),
 * written with manage; counter and documentType (read-only), as SeriesForm
 * checks them and the views show them.
 * <li>{@code texts}: the fields' labels, then headings, buttons and
 * explanations.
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
    String maxNumber = String.valueOf(SeriesForm.MAX_NUMBER);
    Screen screen = Screen.of(KEY, "/numbering").permission(NumberingService.READ)
        .capability("manage", NumberingService.MANAGE)
        .capability("history", AuditLog.READ_PERMISSION)
        .values("mode", Arrays.stream(Mode.values()).map(Enum::name).toArray(String[]::new))
        .values("documentType", types.stream().map(DocumentType::key).sorted().toArray(String[]::new));
    String[] parameters = types.stream().flatMap(t -> t.parameters().stream()).distinct().sorted()
        .toArray(String[]::new);
    if (parameters.length > 0) {
      screen.values("parameter", parameters);
    }
    return screen
        // a series: SeriesForm's rules, then what SeriesView adds; pattern, mode and startValue are
        // locked on a used series (its _meta.locked)
        .fields("series",
            oneOf("documentType", "documentType").required().createOnly(),
            string("code").required().createOnly().maxLength(50),
            string("description").maxLength(255),
            string("pattern").required(),
            oneOf("mode", "mode").required(),
            integer("startValue").min("1").max(maxNumber),
            bool("isDefault"),
            bool("isEnabled"),
            bool("typeRegistered").readOnly(),
            bool("used").readOnly(),
            timestamp("createdAt").readOnly(),
            integer("createdBy").readOnly(),
            timestamp("updatedAt").readOnly(),
            integer("updatedBy").readOnly())
        .writableWith("series", "manage")
        // the body of POST /numbering/series/{id}/counters/set-next; params: the type's parameters
        .fields("setNext",
            json("params"),
            integer("nextNumber").required().min("1").max(maxNumber))
        .writableWith("setNext", "manage")
        // a counter (CounterView)
        .fields("counter",
            string("scope").readOnly(),
            json("params").readOnly(),
            integer("lastNumber").readOnly(),
            integer("nextNumber").readOnly(),
            string("next").readOnly(),
            timestamp("updatedAt").readOnly())
        // a document type (DocumentTypeView)
        .fields("documentType",
            oneOf("key", "documentType").readOnly(),
            string("description").readOnly(),
            string("parameters").multiple().readOnly(),
            bool("gaplessRequired").readOnly(),
            json("defaultSeries").readOnly())
        // headings, buttons and explanations
        .texts("seriesList", "counters", "documentTypes", "setNext", "noCounters", "typeNotRegistered",
            "frozenWhenUsed");
  }
}
