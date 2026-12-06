package com.lesconstructionssapete.stempyerpserver.platform.web;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;

import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.FieldType;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;

/**
 * How one record is laid out (docs/ARCHITECTURE.md §23.7): sections of
 * header fields, then tables of child rows, then read-only totals, then tabs.
 * Registered with EntityEndpoints.layout(entity, layout) and described in
 * GET /meta; an entity without one gets a derived layout (MetaRoutes).
 *
 * <pre>
 * RecordLayout.of(SalesOrder.DEF)
 *     .section("general", 2, NUMBER, CUSTOMER_ID, ORDER_DATE, STATUS, CUSTOMER_REFERENCE)
 *     .promoted(CUSTOMER_ID, ORDER_DATE).additional(CUSTOMER_REFERENCE)
 *     .collection(SalesOrder.LINES_REL, c -> c
 *         .columns(SalesOrderLine.PRODUCT_ID, SalesOrderLine.QUANTITY, SalesOrderLine.LINE_AMOUNT)
 *         .footerSum(SalesOrderLine.LINE_AMOUNT)
 *         .editable())
 *     .summary(SUBTOTAL, TAX_TOTAL, TOTAL)
 * </pre>
 *
 * Every layout ends with the HISTORY tab, after its custom tabs, unless
 * built {@link #withoutHistory()}.
 *
 * Mistakes fail when the layout is built: a field of another entity, a
 * collection through a relation that isn't this entity's one-to-many, a
 * column of another child, a footer sum that isn't a decimal column.
 *
 * Labels (LabelKeys): "{resource}.section.{name}" else "section.{name}",
 * "{resource}.collection.{name}" else the child resource's plural, tabs
 * "{resource}.tab.{name}" else "tab.{name}", a custom tab's texts
 * "{resource}.tab.{name}.{text}" else "field.{text}". ModuleHost refuses to
 * start when one is missing.
 */
public final class RecordLayout {

  /**
   * How much a section field matters (docs/ARCHITECTURE.md §23.15 D14), as
   * NAV's Importance: PROMOTED shows in the section's header while it is
   * collapsed, ADDITIONAL hides behind "Show more", STANDARD (the default)
   * shows when the section is open.
   */
  public enum Importance {
    PROMOTED, STANDARD, ADDITIONAL
  }

  /** The record's change history (needs audit.history.read). */
  public static final String HISTORY = "history";

  /** A group of header fields shown on {@code columns} columns (1 to 4). */
  public record Section(String name, int columns, List<Field<?, ?>> fields) {
  }

  /**
   * A table of the record's child rows.
   *
   * @param name      the relation's name: the key the rows have in a
   *                  document's body (§23.8)
   * @param editable  rows can be changed with the record (a document written
   *                  whole, §23.8), when the caller can update it
   * @param fixedRows rows can be changed, not added or removed
   */
  public record Collection(String name, Relation<?, ?> relation, List<Field<?, ?>> columns,
      List<Field<?, ?>> footerSums, boolean editable, boolean fixedRows) {
  }

  /** Configures one collection: its columns, footer sums, editability. */
  public static final class CollectionBuilder {
    private final EntityDefinition<?> child;
    private final List<Field<?, ?>> columns = new ArrayList<>();
    private final List<Field<?, ?>> sums = new ArrayList<>();
    private boolean editable;
    private boolean fixedRows;

    private CollectionBuilder(EntityDefinition<?> child) {
      this.child = child;
    }

    public CollectionBuilder columns(Field<?, ?>... fields) {
      for (Field<?, ?> f : fields) {
        columns.add(own(child, f, "collection column"));
      }
      return this;
    }

    /** A total under a decimal column. */
    public CollectionBuilder footerSum(Field<?, ?>... fields) {
      for (Field<?, ?> f : fields) {
        own(child, f, "footer sum");
        if (f.type() != FieldType.DECIMAL) {
          throw new IllegalArgumentException(child.name() + "." + f.name() + ": a footer sum needs a decimal field");
        }
        sums.add(f);
      }
      return this;
    }

    public CollectionBuilder editable() {
      this.editable = true;
      return this;
    }

    public CollectionBuilder fixedRows() {
      this.fixedRows = true;
      return this;
    }
  }

  private final EntityDefinition<?> entity;
  private final List<Section> sections = new ArrayList<>();
  private final List<Collection> collections = new ArrayList<>();
  private final List<Field<?, ?>> summary = new ArrayList<>();
  private final List<String> tabs = new ArrayList<>();
  private boolean history = true;
  private final Map<String, List<String>> customTabs = new LinkedHashMap<>();
  private final Map<Field<?, ?>, Importance> importance = new LinkedHashMap<>();

  private RecordLayout(EntityDefinition<?> entity) {
    this.entity = Objects.requireNonNull(entity, "entity");
  }

  public static RecordLayout of(EntityDefinition<?> entity) {
    return new RecordLayout(entity);
  }

  public RecordLayout section(String name, int columns, Field<?, ?>... fields) {
    requireName(name, sections.stream().map(Section::name).toList());
    if (columns < 1 || columns > 4) {
      throw new IllegalArgumentException(entity.name() + " section " + name + ": 1 to 4 columns");
    }
    if (fields.length == 0) {
      throw new IllegalArgumentException(entity.name() + " section " + name + " has no field");
    }
    List<Field<?, ?>> own = new ArrayList<>();
    for (Field<?, ?> f : fields) {
      own.add(own(entity, f, "section field"));
    }
    sections.add(new Section(name, columns, List.copyOf(own)));
    return this;
  }

  /** Fields, already in a section, shown in its header while it is collapsed. */
  public RecordLayout promoted(Field<?, ?>... fields) {
    return importance(Importance.PROMOTED, fields);
  }

  /** Fields, already in a section, hidden behind "Show more". */
  public RecordLayout additional(Field<?, ?>... fields) {
    return importance(Importance.ADDITIONAL, fields);
  }

  private RecordLayout importance(Importance level, Field<?, ?>... fields) {
    for (Field<?, ?> f : fields) {
      if (f == null || sections.stream().noneMatch(s -> s.fields().contains(f))) {
        throw new IllegalArgumentException(entity.name() + ": " + level.name().toLowerCase(java.util.Locale.ROOT)
            + " field " + (f == null ? "null" : f.name()) + " is in none of its sections");
      }
      Importance before = importance.putIfAbsent(f, level);
      if (before != null) {
        throw new IllegalArgumentException(entity.name() + ": " + f.name() + " is already "
            + before.name().toLowerCase(java.util.Locale.ROOT));
      }
    }
    return this;
  }

  /** A section field's importance; STANDARD unless marked. */
  public Importance importance(Field<?, ?> field) {
    return importance.getOrDefault(field, Importance.STANDARD);
  }

  public RecordLayout collection(Relation<?, ?> relation, Consumer<CollectionBuilder> configure) {
    if (relation.kind() != Relation.Kind.ONE_TO_MANY || entity.relation(relation.name()).orElse(null) != relation) {
      throw new IllegalArgumentException(entity.name() + ": collection " + relation.name()
          + " must be one of its own one-to-many relations");
    }
    requireName(relation.name(), collections.stream().map(Collection::name).toList());
    CollectionBuilder c = new CollectionBuilder(relation.target());
    configure.accept(c);
    if (c.columns.isEmpty()) {
      throw new IllegalArgumentException(entity.name() + " collection " + relation.name() + " has no column");
    }
    if (!c.columns.containsAll(c.sums)) {
      throw new IllegalArgumentException(entity.name() + " collection " + relation.name()
          + ": footer sums must be columns");
    }
    collections.add(new Collection(relation.name(), relation, List.copyOf(c.columns), List.copyOf(c.sums),
        c.editable, c.fixedRows));
    return this;
  }

  /** Read-only totals under the collections (server-computed fields). */
  public RecordLayout summary(Field<?, ?>... fields) {
    for (Field<?, ?> f : fields) {
      summary.add(own(entity, f, "summary field"));
    }
    return this;
  }

  /** Leaves out the HISTORY tab every layout has otherwise. */
  public RecordLayout withoutHistory() {
    history = false;
    return this;
  }

  /**
   * A tab the client builds itself (a role's permissions): the server only
   * names it and gives its label and the texts it shows, so the client has
   * no words of its own. The routes behind it are the module's.
   *
   * @param texts names of the texts the tab shows ("permission", "description")
   */
  public RecordLayout customTab(String name, String... texts) {
    if (name == null || !name.matches("[a-z][A-Za-z0-9]*") || name.equals(HISTORY)) {
      throw new IllegalArgumentException(entity.name() + ": invalid custom tab name " + name);
    }
    requireName(name, tabs);
    for (String t : texts) {
      if (t == null || !t.matches("[a-z][A-Za-z0-9]*")) {
        throw new IllegalArgumentException(entity.name() + " tab " + name + ": invalid text name " + t);
      }
    }
    tabs.add(name);
    customTabs.put(name, List.of(texts));
    return this;
  }

  /** Whether the tab is a custom one (customTab), not a built-in. */
  public boolean isCustomTab(String name) {
    return customTabs.containsKey(name);
  }

  /** The text names of a custom tab; empty for a built-in. */
  public List<String> tabTexts(String name) {
    return customTabs.getOrDefault(name, List.of());
  }

  public EntityDefinition<?> entity() {
    return entity;
  }

  public List<Section> sections() {
    return List.copyOf(sections);
  }

  public List<Collection> collections() {
    return List.copyOf(collections);
  }

  public List<Field<?, ?>> summary() {
    return List.copyOf(summary);
  }

  /** The custom tabs in the order added, then HISTORY unless {@link #withoutHistory()}. */
  public List<String> tabs() {
    if (!history) {
      return List.copyOf(tabs);
    }
    List<String> all = new ArrayList<>(tabs);
    all.add(HISTORY);
    return List.copyOf(all);
  }

  private static Field<?, ?> own(EntityDefinition<?> entity, Field<?, ?> f, String what) {
    if (f == null || entity.field(f.name()).orElse(null) != f) {
      throw new IllegalArgumentException(entity.name() + ": " + what + " "
          + (f == null ? "null" : f.name()) + " is not one of its fields");
    }
    if (f.isInternal()) {
      throw new IllegalArgumentException(entity.name() + ": " + what + " " + f.name() + " is internal");
    }
    return f;
  }

  private void requireName(String name, List<String> taken) {
    if (name == null || !name.matches("[a-z][A-Za-z0-9]*")) {
      throw new IllegalArgumentException(entity.name() + ": invalid layout name " + name);
    }
    if (taken.contains(name)) {
      throw new IllegalArgumentException(entity.name() + ": " + name + " is used twice in its layout");
    }
  }
}
