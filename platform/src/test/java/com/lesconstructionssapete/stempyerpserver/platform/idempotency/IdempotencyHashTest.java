package com.lesconstructionssapete.stempyerpserver.platform.idempotency;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/** The canonical form an idempotency key's request hash is taken over (§22.1). */
class IdempotencyHashTest {

  private static final ObjectMapper MAPPER = new ObjectMapper()
      .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);

  private static JsonNode json(String text) throws Exception {
    return MAPPER.readTree(text);
  }

  private static String hash(String text) throws Exception {
    return Idempotency.hash(json(text));
  }

  @Test
  void keyOrderAndSpacingDoNotMatter() throws Exception {
    String a = """
        {"postingDate":"2026-01-10","lines":[{"accountNo":"4000","debit":"10"},{"accountNo":"1010","credit":"10"}]}""";
    String b = """
        { "lines": [ { "debit": "10", "accountNo": "4000" }, { "credit": "10", "accountNo": "1010" } ],
          "postingDate": "2026-01-10" }""";
    assertEquals(hash(a), hash(b));
    assertEquals("{\"lines\":[{\"accountNo\":\"4000\",\"debit\":\"10\"},{\"accountNo\":\"1010\",\"credit\":\"10\"}],"
        + "\"postingDate\":\"2026-01-10\"}", Idempotency.canonical(json(b)));
  }

  @Test
  void arrayOrderValuesAndTypesDo() throws Exception {
    assertNotEquals(hash("{\"a\":[1,2]}"), hash("{\"a\":[2,1]}"));
    assertNotEquals(hash("{\"a\":\"1\"}"), hash("{\"a\":1}"));
    assertNotEquals(hash("{\"a\":\"10.50\"}"), hash("{\"a\":\"10.5\"}"));
    assertNotEquals(hash("{\"a\":null}"), hash("{}"));
    assertNotEquals(hash("{\"a\":true}"), hash("{\"a\":\"true\"}"));
  }

  @Test
  void numbersCompareByValue() throws Exception {
    assertEquals(hash("{\"a\":1.5}"), hash("{\"a\":1.50}"));
    assertEquals(hash("{\"a\":1.5}"), hash("{\"a\":15e-1}"));
    assertEquals(hash("{\"a\":100}"), hash("{\"a\":1e2}"));
    assertEquals(hash("{\"a\":0}"), hash("{\"a\":0.00}"));
    assertNotEquals(hash("{\"a\":1.5}"), hash("{\"a\":1.51}"));
  }

  @Test
  void aHugeExponentStaysShort() throws Exception {
    assertTrue(Idempotency.canonical(json("{\"a\":1e999999999}")).length() < 30);
  }

  @Test
  void keysAreEscapedAndNestedObjectsSorted() throws Exception {
    assertEquals("{\"a\\\"b\":{\"x\":1,\"y\":2}}", Idempotency.canonical(json("{\"a\\\"b\":{\"y\":2,\"x\":1}}")));
    assertEquals("null", Idempotency.canonical(null));
  }
}
