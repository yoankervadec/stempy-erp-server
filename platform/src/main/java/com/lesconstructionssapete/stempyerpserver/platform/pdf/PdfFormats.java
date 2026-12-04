package com.lesconstructionssapete.stempyerpserver.platform.pdf;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.NumberFormat;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.Currency;
import java.util.Locale;

import com.lesconstructionssapete.stempyerpserver.platform.i18n.Language;

/**
 * Numbers and dates as a printed page shows them, in its language
 * (docs/ARCHITECTURE.md §29.1): {@code 1 234,50 $} / {@code $1,234.50},
 * {@code 3 décembre 2026} / {@code December 3, 2026}. Spaces inside a value
 * are no-break spaces, so an amount never wraps. Timestamps are UTC until the
 * company has a time zone.
 */
public final class PdfFormats {

  private static final DateTimeFormatter ISO_DATE = DateTimeFormatter.ISO_LOCAL_DATE;
  private static final DateTimeFormatter TIMESTAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

  private final Locale locale;
  private final DateTimeFormatter longDate;

  public PdfFormats(Language language) {
    this.locale = language.locale();
    this.longDate = DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG).withLocale(locale);
  }

  /** An amount with its currency, at the currency's decimals: {@code -1 234,50 $}, {@code 1 234,50 $ US}. */
  public String money(BigDecimal amount, String currencyCode) {
    if (amount == null) {
      return "";
    }
    NumberFormat f = NumberFormat.getCurrencyInstance(locale);
    int digits = 2;
    if (currencyCode != null) {
      try {
        Currency currency = Currency.getInstance(currencyCode);
        f.setCurrency(currency);
        digits = Math.max(0, currency.getDefaultFractionDigits());
      } catch (IllegalArgumentException e) {
        return number(amount, 2) + " " + currencyCode;
      }
    }
    f.setMinimumFractionDigits(digits);
    f.setMaximumFractionDigits(digits);
    f.setRoundingMode(RoundingMode.HALF_UP);
    return f.format(amount);
  }

  /** A number with grouping, at least {@code scale} decimals (more if it has them). */
  public String number(BigDecimal value, int scale) {
    if (value == null) {
      return "";
    }
    NumberFormat f = NumberFormat.getNumberInstance(locale);
    f.setMinimumFractionDigits(Math.max(0, scale));
    f.setMaximumFractionDigits(Math.max(scale, Math.max(0, value.stripTrailingZeros().scale())));
    f.setRoundingMode(RoundingMode.HALF_UP);
    return f.format(value);
  }

  /** A whole number with grouping. */
  public String integer(long value) {
    return NumberFormat.getIntegerInstance(locale).format(value);
  }

  /** {@code 3 décembre 2026}, for a page's parameters and a document's dates. */
  public String date(LocalDate date) {
    return date == null ? "" : longDate.format(date);
  }

  /** {@code 2026-12-03}, for a date in a table. */
  public String shortDate(LocalDate date) {
    return date == null ? "" : ISO_DATE.format(date);
  }

  /** {@code 2026-12-03 14:05 UTC}. */
  public String timestamp(Instant instant) {
    return instant == null ? "" : TIMESTAMP.format(LocalDateTime.ofInstant(instant, ZoneOffset.UTC)) + " UTC";
  }
}
