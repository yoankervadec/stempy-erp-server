package com.lesconstructionssapete.stempyerpserver.platform.setup;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.lesconstructionssapete.stempyerpserver.platform.error.FieldError;
import com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.Language;

/** The profile index and its files, from src/test/resources/setup-test. */
class SetupProfilesTest {

  private static final SetupProfiles GOOD = SetupProfiles.fromClasspath("setup-test/good");

  private static List<String> names(List<SetupProfiles.Profile> profiles) {
    return profiles.stream().map(SetupProfiles.Profile::name).toList();
  }

  @Test
  void baseComesFirstThenEachProfileAfterTheOnesItRequiresOnce() {
    assertEquals(List.of("base"), names(GOOD.resolve(List.of())));
    assertEquals(List.of("base", "a", "b", "c"), names(GOOD.resolve(List.of("c"))));
    assertEquals(List.of("base", "a", "b", "c"), names(GOOD.resolve(List.of("a", "c", "b", "base"))));
  }

  @Test
  void anUnknownProfileIsRefusedOnTheProfilesField() {
    var e = assertThrows(ValidationFailedException.class, () -> GOOD.resolve(List.of("a", "nope")));
    FieldError error = e.fieldErrors().getFirst();
    assertEquals("profiles", error.field());
    assertEquals("UNKNOWN_PROFILE", error.code());
    assertEquals("nope", error.params().get("profile"));
  }

  @Test
  void textsGivenPerLanguageAreTheCompanysLanguagesElseTheDefaultOne() {
    List<ObjectNode> en = GOOD.rows(GOOD.find("b").orElseThrow(), "things", Language.EN);
    assertEquals("Thing", en.get(0).get("name").asText());
    assertEquals("Line", en.get(0).get("lines").get(0).get("label").asText());
    assertEquals("Same", en.get(1).get("name").asText());

    List<ObjectNode> fr = GOOD.rows(GOOD.find("b").orElseThrow(), "things", Language.FR);
    assertEquals("Chose", fr.get(0).get("name").asText());
    assertEquals("Line", fr.get(0).get("lines").get(0).get("label").asText()); // no French: the only one given

    assertEquals("B en", GOOD.find("b").orElseThrow().description(Language.EN));
    assertEquals("A", GOOD.find("a").orElseThrow().description(Language.EN));
    assertEquals("", GOOD.find("c").orElseThrow().description(Language.FR));
  }

  @Test
  void aProfileWithoutAFileForAResourceHasNoRows() {
    assertEquals(List.of(), GOOD.rows(GOOD.find("a").orElseThrow(), "things", Language.FR));
    assertEquals(1, GOOD.rows(GOOD.find("base").orElseThrow(), "roles", Language.FR).size());
  }

  @Test
  void aBadIndexIsRefusedWhenLoaded() {
    assertTrue(assertThrows(IllegalStateException.class, () -> SetupProfiles.fromClasspath("setup-test/cycle"))
        .getMessage().contains("require each other"));
    assertTrue(assertThrows(IllegalStateException.class, () -> SetupProfiles.fromClasspath("setup-test/no-base"))
        .getMessage().contains("base"));
    assertTrue(assertThrows(IllegalStateException.class,
        () -> SetupProfiles.fromClasspath("setup-test/unknown-require")).getMessage().contains("zzz"));
    assertThrows(IllegalStateException.class, () -> SetupProfiles.fromClasspath("setup-test/missing"));
  }
}
