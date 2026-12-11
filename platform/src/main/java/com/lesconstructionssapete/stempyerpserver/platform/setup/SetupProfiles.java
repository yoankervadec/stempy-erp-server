package com.lesconstructionssapete.stempyerpserver.platform.setup;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import com.fasterxml.jackson.core.json.JsonReadFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.Language;
import com.lesconstructionssapete.stempyerpserver.platform.web.JsonMapperFactory;

/**
 * The setup profiles a new company chooses from (docs/FOUNDATION.md F11):
 * data in the code base, on the classpath under {@code company-setup/}.
 *
 * <pre>
 * company-setup/profiles.json            every profile: {"name": {"description": {...}, "requires": [...]}}
 * company-setup/&lt;profile&gt;/&lt;resource&gt;.json  an array of rows for one SetupStep, in the API's field names
 * </pre>
 *
 * JSON as the API takes it, with comments allowed ({@code //} and
 * {@code /* *}{@code /}). {@code base} is always applied, first; the others
 * add to it, after the profiles they require. A text may be given per
 * language, {"fr": "...", "en": "..."}: the company gets its own language's.
 */
public final class SetupProfiles {

  /** Always applied, before the others. */
  public static final String BASE = "base";

  public static final String ROOT = "company-setup";

  /** One profile of profiles.json. */
  public record Profile(String name, JsonNode description, List<String> requires) {

    public Profile {
      Objects.requireNonNull(name, "name");
      requires = List.copyOf(requires);
    }

    /** Its description in {@code language}. */
    public String description(Language language) {
      JsonNode text = localize(description, language);
      return text == null || text.isNull() ? "" : text.asText();
    }
  }

  /** The API's mapper, comments allowed. */
  private static final ObjectMapper JSON = JsonMapper.builder().enable(JsonReadFeature.ALLOW_JAVA_COMMENTS).build();

  static {
    JsonMapperFactory.configure(JSON);
  }

  private final String root;
  private final ClassLoader loader;
  private final Map<String, Profile> profiles;

  private SetupProfiles(String root, ClassLoader loader) {
    this.root = root;
    this.loader = loader;
    this.profiles = readIndex();
  }

  /** The profiles shipped with the server. */
  public static SetupProfiles fromClasspath() {
    return fromClasspath(ROOT);
  }

  /** Those under another classpath folder (tests). */
  public static SetupProfiles fromClasspath(String root) {
    return new SetupProfiles(root, SetupProfiles.class.getClassLoader());
  }

  /** Every profile, base first, as profiles.json lists them. */
  public List<Profile> all() {
    return List.copyOf(profiles.values());
  }

  public Optional<Profile> find(String name) {
    return Optional.ofNullable(profiles.get(name));
  }

  /**
   * What applying {@code chosen} means: base, then each chosen profile after
   * the ones it requires, each once. 422 UNKNOWN_PROFILE (field "profiles")
   * for a name no profile has.
   */
  public List<Profile> resolve(List<String> chosen) {
    for (String name : chosen) {
      if (!profiles.containsKey(name)) {
        throw ValidationFailedException.field("profiles", "UNKNOWN_PROFILE", "no setup profile is called " + name,
            Validation.params("profile", name));
      }
    }
    Set<String> out = new LinkedHashSet<>();
    add(BASE, out);
    chosen.forEach(name -> add(name, out));
    return out.stream().map(profiles::get).toList();
  }

  private void add(String name, Set<String> out) {
    if (out.contains(name)) {
      return;
    }
    profiles.get(name).requires().forEach(r -> add(r, out));
    out.add(name);
  }

  /**
   * The rows of {@code profile}'s file for {@code resource}, each text in
   * {@code language}; empty when the profile has no such file.
   */
  public List<ObjectNode> rows(Profile profile, String resource, Language language) {
    String path = root + "/" + profile.name() + "/" + resource + ".json";
    JsonNode file = read(path).orElse(null);
    if (file == null) {
      return List.of();
    }
    if (!file.isArray()) {
      throw new IllegalStateException(path + ": an array of rows is expected");
    }
    List<ObjectNode> out = new ArrayList<>();
    for (JsonNode row : file) {
      if (!row.isObject()) {
        throw new IllegalStateException(path + ": every row is an object");
      }
      out.add((ObjectNode) localize(row, language));
    }
    return out;
  }

  /**
   * {@code node} with every text given per language ({"fr": "...", "en":
   * "..."}: an object whose keys are all language codes) replaced by the
   * one in {@code language}, else in Language.DEFAULT, else the first.
   */
  static JsonNode localize(JsonNode node, Language language) {
    if (node == null) {
      return null;
    }
    if (node.isArray()) {
      var out = JSON.createArrayNode();
      node.forEach(n -> out.add(localize(n, language)));
      return out;
    }
    if (!node.isObject()) {
      return node;
    }
    if (isPerLanguage(node)) {
      JsonNode text = node.get(language.code());
      if (text == null) {
        text = node.get(Language.DEFAULT.code());
      }
      return text != null ? text : node.elements().next();
    }
    ObjectNode out = JSON.createObjectNode();
    for (Iterator<Map.Entry<String, JsonNode>> it = node.fields(); it.hasNext();) {
      var e = it.next();
      out.set(e.getKey(), localize(e.getValue(), language));
    }
    return out;
  }

  private static boolean isPerLanguage(JsonNode node) {
    if (node.isEmpty()) {
      return false;
    }
    for (Iterator<String> it = node.fieldNames(); it.hasNext();) {
      if (Language.fromCode(it.next()).isEmpty()) {
        return false;
      }
    }
    for (JsonNode text : node) {
      if (!text.isTextual()) {
        return false;
      }
    }
    return true;
  }

  private Map<String, Profile> readIndex() {
    String path = root + "/profiles.json";
    JsonNode index = read(path).orElseThrow(() -> new IllegalStateException("No " + path + " on the classpath"));
    if (!index.isObject()) {
      throw new IllegalStateException(path + ": an object of profiles is expected");
    }
    Map<String, Profile> out = new LinkedHashMap<>();
    for (Iterator<Map.Entry<String, JsonNode>> it = index.fields(); it.hasNext();) {
      var e = it.next();
      String name = e.getKey();
      if (!name.matches("[a-z][a-z0-9-]*")) {
        throw new IllegalStateException(path + ": profile " + name + ": lower case, digits and '-'");
      }
      List<String> requires = new ArrayList<>();
      JsonNode r = e.getValue().path("requires");
      if (!r.isMissingNode()) {
        if (!r.isArray()) {
          throw new IllegalStateException(path + ": " + name + ".requires is a list of profile names");
        }
        r.forEach(n -> requires.add(n.asText()));
      }
      out.put(name, new Profile(name, e.getValue().path("description"), requires));
    }
    if (!out.containsKey(BASE) || !out.get(BASE).requires().isEmpty()) {
      throw new IllegalStateException(path + ": a profile " + BASE + " requiring nothing is expected");
    }
    for (Profile p : out.values()) {
      for (String r : p.requires()) {
        if (!out.containsKey(r)) {
          throw new IllegalStateException(path + ": " + p.name() + " requires " + r + ", which is no profile");
        }
      }
      requireNoCycle(out, p.name(), new LinkedHashSet<>(), path);
    }
    return out;
  }

  private static void requireNoCycle(Map<String, Profile> all, String name, Set<String> path, String file) {
    if (!path.add(name)) {
      throw new IllegalStateException(file + ": profiles require each other: " + String.join(" > ", path) + " > "
          + name);
    }
    all.get(name).requires().forEach(r -> requireNoCycle(all, r, path, file));
    path.remove(name);
  }

  private Optional<JsonNode> read(String path) {
    try (InputStream in = loader.getResourceAsStream(path)) {
      return in == null ? Optional.empty() : Optional.of(JSON.readTree(in));
    } catch (IOException e) {
      throw new UncheckedIOException("Can't read " + path, e);
    }
  }
}
