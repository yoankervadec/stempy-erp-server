package com.lesconstructionssapete.stempyerpserver.platform.audit;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.FieldAccess;
import com.lesconstructionssapete.stempyerpserver.platform.security.UserDirectory.UserSummary;

/**
 * Turns audit records into what a history response shows a given reader.
 * Pure.
 *
 * A change to a field the reader may not read (its readPermission, or an
 * internal field) is shown as {"masked": true}: the reader learns THAT it
 * changed, not its values. A field the definition no longer has (renamed,
 * removed) is shown as stored.
 *
 * A document's history also holds its lines' changes, under each
 * collection's name ({"added": [line...], "changed": {lineId: {field: {old,
 * new}}}, "removed": [ids]}, DocumentEndpoints): given the collections, the
 * lines' fields are masked the same way (docs/ARCHITECTURE.md §16.3).
 */
public final class AuditHistory {

  private static final JsonNode MASKED = JsonNodeFactory.instance.objectNode().put("masked", true);

  /**
   * Names fields and actions for people, in the reader's language
   * (docs/ARCHITECTURE.md §23.5).
   */
  public interface Labels {
    String field(String name);

    String action(String action);
  }

  private AuditHistory() {
  }

  /** One response item per record, nothing masked: for histories whose fields have no read permissions. */
  public static List<Map<String, Object>> view(List<AuditRecord> records, Map<Long, UserSummary> users) {
    return view(records, null, FieldAccess.ALLOW_ALL, users);
  }

  /**
   * One response item per record, in the records' order.
   *
   * @param entity null: no field is masked
   */
  public static List<Map<String, Object>> view(List<AuditRecord> records, EntityDefinition<?> entity,
      FieldAccess access, Map<Long, UserSummary> users) {
    return view(records, entity, access, users, null);
  }

  /**
   * As above, each item also carrying "actionLabel" and "labels" (field name
   * to label, for the fields in its changes).
   *
   * @param labels null: no labels
   */
  public static List<Map<String, Object>> view(List<AuditRecord> records, EntityDefinition<?> entity,
      FieldAccess access, Map<Long, UserSummary> users, Labels labels) {
    return view(records, entity, Map.of(), access, users, labels);
  }

  /**
   * As view(...), for a document: {@code collections} gives each collection's
   * line entity, by the collection's name.
   */
  public static List<Map<String, Object>> view(List<AuditRecord> records, EntityDefinition<?> entity,
      Map<String, ? extends EntityDefinition<?>> collections, FieldAccess access, Map<Long, UserSummary> users,
      Labels labels) {
    List<Map<String, Object>> items = new ArrayList<>(records.size());
    for (AuditRecord r : records) {
      Map<String, Object> item = new LinkedHashMap<>();
      item.put("id", r.id());
      item.put("action", r.action());
      item.put("occurredAt", r.occurredAt());
      item.put("user", user(r.userId(), users));
      item.put("requestId", r.requestId());
      item.put("changes", masked(r.changes(), entity, collections, access));
      if (labels != null) {
        item.put("actionLabel", labels.action(r.action()));
        Map<String, String> names = new LinkedHashMap<>();
        r.changes().fieldNames().forEachRemaining(f -> names.put(f, labels.field(f)));
        item.put("labels", names);
      }
      items.add(item);
    }
    return items;
  }

  /** Id only if the user can't be found. */
  private static Map<String, Object> user(long id, Map<Long, UserSummary> users) {
    Map<String, Object> user = new LinkedHashMap<>();
    UserSummary s = users.get(id);
    user.put("id", id);
    user.put("userNo", s == null ? null : s.userNo());
    user.put("name", s == null ? null : s.name());
    return user;
  }

  private static ObjectNode masked(ObjectNode changes, EntityDefinition<?> entity,
      Map<String, ? extends EntityDefinition<?>> collections, FieldAccess access) {
    ObjectNode out = JsonNodeFactory.instance.objectNode();
    for (Map.Entry<String, JsonNode> e : changes.properties()) {
      EntityDefinition<?> lines = collections.get(e.getKey());
      if (lines != null) {
        out.set(e.getKey(), maskedLines(e.getValue(), lines, access));
        continue;
      }
      out.set(e.getKey(), hidden(entity, e.getKey(), access) ? MASKED.deepCopy() : e.getValue());
    }
    return out;
  }

  /** One collection's {old, new}: lines added keep their values but hidden ones; lines changed are masked per field. */
  private static JsonNode maskedLines(JsonNode change, EntityDefinition<?> lines, FieldAccess access) {
    JsonNode copy = change.deepCopy();
    for (JsonNode summary : new JsonNode[] { copy.get("old"), copy.get("new") }) {
      if (summary == null || !summary.isObject()) {
        continue;
      }
      JsonNode added = summary.get("added");
      if (added != null && added.isArray()) {
        for (JsonNode line : added) {
          if (line instanceof ObjectNode values) {
            List<String> names = new ArrayList<>();
            values.fieldNames().forEachRemaining(names::add);
            names.stream().filter(n -> hidden(lines, n, access)).forEach(n -> values.set(n, MASKED.deepCopy()));
          }
        }
      }
      JsonNode changed = summary.get("changed");
      if (changed instanceof ObjectNode byLine) {
        byLine.properties().forEach(line -> {
          if (line.getValue() instanceof ObjectNode fields) {
            List<String> names = new ArrayList<>();
            fields.fieldNames().forEachRemaining(names::add);
            names.stream().filter(n -> hidden(lines, n, access)).forEach(n -> fields.set(n, MASKED.deepCopy()));
          }
        });
      }
    }
    return copy;
  }

  private static boolean hidden(EntityDefinition<?> entity, String name, FieldAccess access) {
    Optional<? extends Field<?, ?>> field = entity == null ? Optional.empty() : entity.field(name);
    return field.isPresent() && (field.get().isInternal() || !access.canRead(field.get()));
  }
}
