package com.lesconstructionssapete.stempyerpserver.platform.pdf;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.NumberFormat;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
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
 * are no-break spaces, so an amount never wraps. Moments are shown in the
 * reader's time zone, with its abbreviation (§23.15 C13).
 */
public final class PdfFormats {

  private static final DateTimeFormatter ISO_DATE = DateTimeFormatter.ISO_LOCAL_DATE;
  private final Locale locale;
  private final DateTimeFormatter longDate;
  private final DateTimeFormatter timestamp;

  /** Moments in UTC. */
  public PdfFormats(Language language) {
    this(language, ZoneOffset.UTC);
  }

  /** @param zone the reader's, for moments ("printed at") */
  public PdfFormats(Language language, ZoneId zone) {
    this.locale = language.locale();
    this.longDate = DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG).withLocale(locale);
    // the UTC offset would print as "Z"; the UTC region prints "UTC"
    // a no-break space: the zone never wraps away from the time
    this.timestamp = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm\u00a0zzz", locale)
        .withZone(zone.equals(ZoneOffset.UTC) ? ZoneId.of("UTC") : zone);
  }

  /** An amount with its currency, at the currency's decimals: {@code -1 234,50 $}, {@code 1 234,50 $ US}. */
  public String money(BigDecimal amount, String currencyCode) {
    return money(amount, currencyCode, false);
  }

  /**
   * A unit price with its currency: at the currency's decimals, or at its own
   * when it has more ({@code 0,045 $}, a screw sold by the unit).
   */
  public String price(BigDecimal amount, String currencyCode) {
    return money(amount, currencyCode, true);
  }

  private String money(BigDecimal amount, String currencyCode, boolean keepDecimals) {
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
    if (keepDecimals) {
      digits = Math.max(digits, amount.stripTrailingZeros().scale());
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

  /** {@code 2026-12-03 14:05 HNE} (fr), {@code 2026-12-03 14:05 EST} (en), in the reader's zone. */
  public String timestamp(Instant instant) {
    return instant == null ? "" : timestamp.format(instant);
  }
}
