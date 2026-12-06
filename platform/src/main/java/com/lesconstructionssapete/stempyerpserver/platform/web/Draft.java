package com.lesconstructionssapete.stempyerpserver.platform.web;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.platform.entity.CurrencySource;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.error.FieldError;
import com.lesconstructionssapete.stempyerpserver.platform.write.MoneyCurrencies;
import com.lesconstructionssapete.stempyerpserver.shared.Money;

/**
 * A document as it would be saved (docs/ARCHITECTURE.md §23.8): the stored
 * header and lines with the request's changes laid over them, values typed
 * (BigDecimal, LocalDate...; a value the client sent badly is null, and is
 * reported by the checks). What DocumentRules compute and check.
 *
 * Lines are indexed in the order of the request's array (so a problem on
 * index 2 is reported on "lines[2]..."), or the stored order when the
 * request leaves the collection out.
 *
 * Money fields (docs/ARCHITECTURE.md §5.4) read as Money with money(...), in
 * the currency their declaration names (the company's, the row's, or the
 * header's for a line), and are set from Money with set(..., Money).
 */
public final class Draft {

  /** Resolves currencies for one draft (one transaction, one company). */
  interface Currencies {
    /** The currency of a currencies id; empty for null or an id that points at nothing. */
    Optional<java.util.Currency> byId(Long currencyId);

    java.util.Currency companyBase();
  }

  private final Long id;
  private final Document document;
  private final Currencies currencies;
  private final Map<String, Object> header;
  private final Map<String, List<Map<String, Object>>> collections;
  private final Map<String, Object> storedHeader;
  private final Map<String, List<Map<String, Object>>> storedLines;
  private final Approval approval;
  private final Map<String, Object> computedHeader = new LinkedHashMap<>();
  private final Map<String, List<Map<String, Object>>> computedLines = new LinkedHashMap<>();
  private final List<FieldError> warnings = new ArrayList<>();

  /**
   * @param storedHeader the header as stored (empty for a new document)
   * @param storedLines  per collection, each draft line as stored, in the draft's order (empty for a new line)
   */
  Draft(Long id, Map<String, Object> header, Map<String, List<Map<String, Object>>> collections,
      Map<String, Object> storedHeader, Map<String, List<Map<String, Object>>> storedLines, Approval approval,
      Document document, Currencies currencies) {
    this.id = id;
    this.document = document;
    this.currencies = currencies;
    this.header = header;
    this.collections = collections;
    this.storedHeader = storedHeader;
    this.storedLines = storedLines;
    this.approval = approval;
    collections.forEach((name, lines) -> {
      List<Map<String, Object>> computed = new ArrayList<>();
      lines.forEach(l -> computed.add(new LinkedHashMap<>()));
      computedLines.put(name, computed);
    });
  }

  /** Empty for a new document. */
  public Optional<Long> id() {
    return Optional.ofNullable(id);
  }

  /** The supervisor's approval sent with the request (§32.7), if any. */
  public Optional<Approval> approval() {
    return Optional.ofNullable(approval);
  }

  /** A header value as stored before this request; null for a new document. */
  public Object stored(String field) {
    return storedHeader.get(field);
  }

  /** A line's value as stored before this request; null for a new line. */
  public Object stored(String collection, int index, String field) {
    List<Map<String, Object>> lines = storedLines.get(collection);
    return lines == null || index >= lines.size() ? null : lines.get(index).get(field);
  }

  /** A header value, typed; null when absent. */
  public Object get(String field) {
    return header.get(field);
  }

  /** A decimal header value; null when absent. */
  public BigDecimal decimal(String field) {
    return header.get(field) instanceof BigDecimal d ? d : null;
  }

  public int size(String collection) {
    return lines(collection).size();
  }

  /** A line's value, typed; null when absent. */
  public Object get(String collection, int index, String field) {
    return lines(collection).get(index).get(field);
  }

  /** A line's decimal value; null when absent. */
  public BigDecimal decimal(String collection, int index, String field) {
    return get(collection, index, field) instanceof BigDecimal d ? d : null;
  }

  /** Sets a header value the server computes (written whatever the field's access). */
  public void set(String field, Object value) {
    header.put(field, value);
    computedHeader.put(field, value);
  }

  /** Sets a line value the server computes. */
  public void set(String collection, int index, String field, Object value) {
    lines(collection).get(index).put(field, value);
    computedLines.get(collection).get(index).put(field, value);
  }

  // ---- money ----

  /** A money header value in its field's currency; null when the amount or the currency is missing. */
  public Money money(String field) {
    BigDecimal amount = decimal(field);
    return amount == null ? null : currency(field).map(c -> Money.of(amount, c)).orElse(null);
  }

  /** A line's money value in its field's currency; null when the amount or the currency is missing. */
  public Money money(String collection, int index, String field) {
    BigDecimal amount = decimal(collection, index, field);
    return amount == null ? null : currency(collection, index, field).map(c -> Money.of(amount, c)).orElse(null);
  }

  /** The currency of a money header field; empty while the draft doesn't say (no currency, an unknown one). */
  public Optional<java.util.Currency> currency(String field) {
    return currencyOf(document.header(), field, header);
  }

  /** The currency of a line's money field; empty while the draft doesn't say. */
  public Optional<java.util.Currency> currency(String collection, int index, String field) {
    return currencyOf(child(collection), field, lines(collection).get(index));
  }

  /**
   * Sets a money header value the server computes. IllegalArgumentException
   * (a bug in the rules) when its currency isn't the field's, or when a
   * rounded() field gets more decimals than the currency has: round first.
   */
  public void set(String field, Money value) {
    set(field, (Object) amountFor(document.header(), field, currency(field), value));
  }

  /** Sets a line's money value the server computes (see set(field, Money)). */
  public void set(String collection, int index, String field, Money value) {
    set(collection, index, field,
        (Object) amountFor(child(collection), field, currency(collection, index, field), value));
  }

  private static BigDecimal amountFor(EntityDefinition<?> def, String name, Optional<java.util.Currency> currency,
      Money value) {
    Field<?, ?> f = moneyField(def, name);
    if (value == null) {
      return null;
    }
    if (currency.isPresent() && !currency.get().equals(value.currency())) {
      throw new IllegalArgumentException(def.name() + "." + name + " is in " + currency.get().getCurrencyCode()
          + ", not " + value.currency().getCurrencyCode());
    }
    if (f.isRounded() && MoneyCurrencies.tooPrecise(value.amount(), value.currency())) {
      throw new IllegalArgumentException(def.name() + "." + name + " takes a rounded amount, not "
          + value.amount().toPlainString() + ": call rounded()");
    }
    return value.amount();
  }

  private Optional<java.util.Currency> currencyOf(EntityDefinition<?> def, String name, Map<String, Object> row) {
    CurrencySource source = moneyField(def, name).currency();
    if (source.isCompany()) {
      return Optional.of(currencies.companyBase());
    }
    if (!source.isParent()) {
      return currencies.byId(row.get(source.field().name()) instanceof Long l ? l : null);
    }
    if (source.parent().target() != document.header()) {
      throw new IllegalStateException(def.name() + "." + name + ": a draft knows the currency of its header only, not "
          + source.parent().target().name() + "'s");
    }
    return currencies.byId(header.get(source.field().name()) instanceof Long l ? l : null);
  }

  private static Field<?, ?> moneyField(EntityDefinition<?> def, String name) {
    Field<?, ?> f = def.field(name)
        .orElseThrow(() -> new IllegalArgumentException(def.name() + " has no field " + name));
    if (f.currency() == null) {
      throw new IllegalArgumentException(def.name() + "." + name + " is not a money field");
    }
    return f;
  }

  private EntityDefinition<?> child(String collection) {
    return document.collections().stream().filter(c -> c.name().equals(collection)).findFirst()
        .map(Document.Collection::child)
        .orElseThrow(() -> new IllegalArgumentException("No collection " + collection));
  }

  /** A non-blocking remark, translated like an error ("error.{code}" with params). */
  public void warn(String field, String code, String message, Map<String, Object> params) {
    warnings.add(new FieldError(field, code, message, params));
  }

  // ---- for DocumentEndpoints ----

  Map<String, Object> header() {
    return header;
  }

  List<Map<String, Object>> lines(String collection) {
    List<Map<String, Object>> lines = collections.get(collection);
    if (lines == null) {
      throw new IllegalArgumentException("No collection " + collection);
    }
    return lines;
  }

  Map<String, Object> computedHeader() {
    return computedHeader;
  }

  Map<String, Object> computedLine(String collection, int index) {
    return computedLines.get(collection).get(index);
  }

  List<FieldError> warnings() {
    return Collections.unmodifiableList(warnings);
  }
}
