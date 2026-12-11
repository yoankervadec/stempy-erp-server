package com.lesconstructionssapete.stempyerpserver.platform.entity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.lesconstructionssapete.stempyerpserver.platform.error.FieldError;
import com.lesconstructionssapete.stempyerpserver.platform.testsupport.TestPart;
import com.lesconstructionssapete.stempyerpserver.platform.testsupport.TestStock;
import com.lesconstructionssapete.stempyerpserver.platform.testsupport.TestWidget;

/** The UI hints of docs/ARCHITECTURE.md §23.4: their defaults, and the mistakes refused at startup. */
class EntityHintsTest {

  static final class Row {
    Long id;
    String label;
    BigDecimal amount;
    Long currencyId;
    Long parentId;
  }

  private static EntityDefinition<Row> def(String name) {
    return EntityDefinition.of(name, name, Row::new);
  }

  @Test
  void theTitleDefaultsToTheFirstUniqueStringThenTheId() {
    var def = def("row");
    def.id("id", r -> r.id, (r, v) -> r.id = v);
    var label = def.string("label", "label", r -> r.label, (r, v) -> r.label = v);
    assertEquals("id", def.titleField().name());

    label.unique();

    assertEquals("label", def.titleField().name());
    assertEquals(List.of(SortKey.desc(def.id())), def.defaultSort());
  }

  @Test
  void hintsMustNameTheEntitysOwnFields() {
    assertThrows(IllegalArgumentException.class, () -> TestWidget.DEF.titleField(castTo(TestPart.CODE)));
    assertThrows(IllegalArgumentException.class, () -> TestWidget.DEF.listColumns(castTo(TestPart.NAME)));
    // the company column is internal
    var def = def("tenant");
    def.id("id", r -> r.id, (r, v) -> r.id = v);
    var company = def.companyId(r -> r.currencyId, (r, v) -> r.currencyId = v);
    assertThrows(IllegalArgumentException.class, () -> def.titleField(company));
  }

  @Test
  void theDefaultSortNeedsSortableFields() {
    // cost is filterable, not sortable
    assertThrows(IllegalArgumentException.class, () -> TestWidget.DEF.defaultSort(SortKey.asc(TestWidget.COST)));
  }

  @Test
  void formatsAndScalesNeedTheRightType() {
    var def = def("typed");
    var label = def.string("label", "label", r -> r.label, (r, v) -> r.label = v);
    var amount = def.amount("amount", "amount", r -> r.amount, (r, v) -> r.amount = v);

    assertThrows(IllegalStateException.class, () -> label.scale(2));
    assertThrows(IllegalStateException.class, label::money);
    assertThrows(IllegalStateException.class, amount::multiline);
    assertThrows(IllegalStateException.class, () -> label.references(() -> TestPart.DEF));
    assertThrows(IllegalArgumentException.class, () -> amount.scale(5)); // more than DECIMAL(19, 4) holds
    amount.scale(4);
  }

  @Test
  void aDecimalFieldIsDeclaredByItsKind() {
    var def = def("kinds");

    assertThrows(IllegalArgumentException.class,
        () -> def.field("amount", "amount", FieldType.DECIMAL, r -> r.amount, (r, v) -> r.amount = v));
    assertEquals(DecimalKind.UNIT_COST, def.unitCost("cost", "cost", r -> r.amount, (r, v) -> r.amount = v)
        .decimalKind());
    var percent = def.percent("rate", "rate", r -> r.amount, (r, v) -> r.amount = v);
    assertEquals(Format.PERCENT, percent.format());
    assertEquals("decimal(9,6)", percent.decimalKind().columnType());
    assertNull(def.string("label", "label", r -> r.label, (r, v) -> r.label = v).decimalKind());
  }

  @Test
  void theKindsScaleIsARuleWithoutADeclaredOne() {
    var amount = def("undeclared").amount("amount", "amount", r -> r.amount, (r, v) -> r.amount = v);
    List<FieldError> errors = new ArrayList<>();

    amount.validate(new BigDecimal("1.2345"), errors);
    assertTrue(errors.isEmpty());

    amount.validate(new BigDecimal("1.23456"), errors); // DECIMAL(19, 4) would round it
    assertEquals("TOO_MANY_DECIMALS", errors.get(0).code());
    assertEquals(4, errors.get(0).params().get("scale"));
  }

  @Test
  void aDeclaredScaleIsARule() {
    List<FieldError> errors = new ArrayList<>();

    TestStock.QUANTITY.validate(new BigDecimal("1.2500"), errors); // scale 3; trailing zeros don't count
    assertTrue(errors.isEmpty());

    TestStock.QUANTITY.validate(new BigDecimal("1.2345"), errors);
    assertEquals("TOO_MANY_DECIMALS", errors.get(0).code());
  }

  @Test
  void theCurrencyFieldMustBelongToTheEntity() {
    var def = def("priced");
    def.id("id", r -> r.id, (r, v) -> r.id = v);
    var other = def("other");
    var foreign = other.integer("currencyId", "currency_id", r -> r.currencyId, (r, v) -> r.currencyId = v);
    def.amount("amount", "amount", r -> r.amount, (r, v) -> r.amount = v).money(foreign);

    assertThrows(IllegalStateException.class, () -> new EntityRegistry().register(def).freeze());
  }

  // ---- money (docs/ARCHITECTURE.md §5.4) ----

  @Test
  void roundedNeedsMoneyFirst() {
    var def = def("priced");
    var amount = def.amount("amount", "amount", r -> r.amount, (r, v) -> r.amount = v);

    assertThrows(IllegalStateException.class, amount::rounded);
    assertTrue(amount.money().rounded().isRounded());
    assertTrue(amount.currency().isCompany());
  }

  @Test
  void anAmountInTheCompanysCurrencyNeedsACompany() {
    var def = def("priced").systemScope();
    def.id("id", r -> r.id, (r, v) -> r.id = v);
    var amount = def.amount("amount", "amount", r -> r.amount, (r, v) -> r.amount = v).money();
    new EntityRegistry().register(def).freeze(); // a hint alone is fine

    var rounded = def("rounded").systemScope();
    rounded.id("id", r -> r.id, (r, v) -> r.id = v);
    rounded.amount("amount", "amount", r -> r.amount, (r, v) -> r.amount = v).money().rounded();
    assertRefused("company-scoped entity", () -> new EntityRegistry().register(rounded).freeze());
    assertTrue(amount.currency().isCompany());
  }

  @Test
  void aLineMayBeInItsParentsCurrency() {
    var header = def("header");
    header.id("id", r -> r.id, (r, v) -> r.id = v);
    var currency = header.integer("currencyId", "currency_id", r -> r.currencyId, (r, v) -> r.currencyId = v);
    var line = def("line");
    line.id("id", r -> r.id, (r, v) -> r.id = v);
    var parentId = line.integer("parentId", "parent_id", r -> r.parentId, (r, v) -> r.parentId = v);
    var parent = line.manyToOne("parent", () -> header, "parent_id");
    var amount = line.amount("amount", "amount", r -> r.amount, (r, v) -> r.amount = v).money(parent, currency)
        .rounded();

    new EntityRegistry().register(header).register(line).freeze();
    assertEquals("parent.currencyId", amount.currency().path());
    assertEquals(parentId, line.currencyKey(amount).orElseThrow());
  }

  @Test
  void aParentsCurrencyMustBeAFieldOfTheParentReachedByAManyToOne() {
    var header = def("header");
    header.id("id", r -> r.id, (r, v) -> r.id = v);
    var currency = header.integer("currencyId", "currency_id", r -> r.currencyId, (r, v) -> r.currencyId = v);
    var stranger = def("stranger");
    var foreign = stranger.integer("currencyId", "currency_id", r -> r.currencyId, (r, v) -> r.currencyId = v);

    var wrongField = def("wrongfield");
    wrongField.id("id", r -> r.id, (r, v) -> r.id = v);
    wrongField.integer("parentId", "parent_id", r -> r.parentId, (r, v) -> r.parentId = v);
    var toHeader = wrongField.manyToOne("parent", () -> header, "parent_id");
    wrongField.amount("amount", "amount", r -> r.amount, (r, v) -> r.amount = v).money(toHeader, foreign);
    assertRefused("currency field currencyId is not a field of header", () -> new EntityRegistry().register(header).register(wrongField)
        .freeze());

    var oneToMany = def("onetomany");
    oneToMany.id("id", r -> r.id, (r, v) -> r.id = v);
    var children = oneToMany.oneToMany("children", () -> header, "parent_id");
    oneToMany.amount("amount", "amount", r -> r.amount, (r, v) -> r.amount = v).money(children, currency);
    assertRefused("many-to-one", () -> new EntityRegistry().register(header).register(oneToMany)
        .freeze());

    var noKey = def("nokey"); // the relation's foreign key isn't a field: nothing says which parent
    noKey.id("id", r -> r.id, (r, v) -> r.id = v);
    var unmapped = noKey.manyToOne("parent", () -> header, "parent_id");
    noKey.amount("amount", "amount", r -> r.amount, (r, v) -> r.amount = v).money(unmapped, currency);
    assertRefused("foreign key parent_id", () -> new EntityRegistry().register(header).register(noKey)
        .freeze());
  }

  private static void assertRefused(String expected, Runnable startup) {
    IllegalStateException e = assertThrows(IllegalStateException.class, startup::run);
    assertTrue(e.getMessage().contains(expected), e.getMessage());
  }

  @Test
  void aReferenceMustPointAtARegisteredEntity() {
    var registry = new EntityRegistry().register(TestStock.DEF);

    // TestStock references TestPart (relation and references()); TestPart isn't registered
    assertThrows(IllegalStateException.class, registry::freeze);
  }

  @SuppressWarnings("unchecked")
  private static Field<TestWidget, ?> castTo(Field<?, ?> f) {
    return (Field<TestWidget, ?>) f;
  }
}
