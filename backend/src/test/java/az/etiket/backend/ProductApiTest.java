package az.etiket.backend;

import com.sun.net.httpserver.HttpServer;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import az.etiket.core.NutritionLabel;
import az.etiket.core.NutritionSource;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Real HTTP -> controller -> cache -> stub provider. No calls to production OFF. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ProductApiTest {
    static final AtomicInteger calls = new AtomicInteger();
    static volatile int sourceStatus = 200;
    static volatile String sourceBody;
    static final HttpServer source;
    static {
        try {
            source = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            source.createContext("/", exchange -> {
                calls.incrementAndGet();
                byte[] bytes = sourceBody.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(sourceStatus, bytes.length);
                exchange.getResponseBody().write(bytes); exchange.close();
            }); source.start();
        } catch (Exception e) { throw new ExceptionInInitializerError(e); }
    }
    @DynamicPropertySource static void properties(DynamicPropertyRegistry r) {
        r.add("off.base-url", () -> "http://127.0.0.1:" + source.getAddress().getPort());
        r.add("off.min-interval-millis", () -> "0");
        r.add("off.cooldown-seconds", () -> "0");
        r.add("off.enabled", () -> "true");
        r.add("spring.datasource.url", () -> "jdbc:h2:mem:apitest;DB_CLOSE_DELAY=-1");
    }
    @LocalServerPort int port;
    @Autowired JdbcTemplate db;
    @Autowired NutritionFeeds feeds;
    final HttpClient http = HttpClient.newHttpClient();
    final JsonMapper json = JsonMapper.builder().build();
    @BeforeEach void reset() {
        db.update("DELETE FROM product_cache");
        db.update("DELETE FROM product_lookup_misses");
        db.update("DELETE FROM nutrition_reports");
        calls.set(0); sourceStatus = 200;
        sourceBody = """
            {"product":{"code":"3017620422003","product_name":"Test food","brands":"Fixture",
            "quantity":"100 g","lang":"en","ingredients_text":"Oats, salt", "nutriscore_grade":"b",
            "nutrition":{"input_sets":[{"per":"100g","per_quantity":100,"per_unit":"g","preparation":"as_sold","source":"packaging",
            "nutrients":{"energy-kcal":{"value":321,"unit":"kcal"},"salt":{"value":0,"unit":"g"},"proteins":{"value":5.5,"unit":"g"}}}]},
            "allergens_tags":["en:gluten"],"traces_tags":["en:milk"],"last_modified_t":1735689600}}
            """;
    }
    @AfterAll static void stopProvider() { source.stop(0); }
    HttpResponse<String> get(String path) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/" + path)).GET().build(),
            HttpResponse.BodyHandlers.ofString());
    }
    @Test void healthAndDemoDoNotContactProvider() throws Exception {
        assertEquals(200, get("health").statusCode());
        assertEquals(3, json.readTree(get("products/demo").body()).size());
        assertTrue(json.readTree(get("products/2000000000015").body()).path("demo").asBoolean());
        assertEquals(0, calls.get());
    }
    @Test void invalidCodeRejectedBeforeProvider() throws Exception {
        assertEquals(400, get("products/3017620422004").statusCode()); assertEquals(0, calls.get());
    }
    @Test void starterCatalogueSurvivesAnUnavailableProvider() throws Exception {
        sourceStatus = 503;
        JsonNode p = json.readTree(get("products/4760177560085").body());
        assertEquals("BAZARSTORE", p.path("source").asString());
        assertTrue(p.at("/nutrition/values").isEmpty());
        assertEquals(1, calls.get());
    }
    @Test void knownBarcodeUsesMatchedPanelAndKeepsLocalProductAndBasis() throws Exception {
        sourceBody = providerPanel("4760095105863", "1000 ml", "azerbaijan", "ml");
        var response = get("products/4760095105863");
        assertEquals(200, response.statusCode(), response.body());
        JsonNode p = json.readTree(response.body());
        assertEquals("BAZARSTORE", p.path("source").asString());
        assertTrue(p.path("name").asString().contains("KEFİR"));
        assertEquals("OPEN_FOOD_FACTS", p.at("/nutritionSource/kind").asString());
        assertEquals("PER_100_ML", p.at("/nutrition/basis").asString());
        assertEquals(0d, p.at("/nutrition/values/salt").asDouble(-1));
        assertTrue(p.path("nutrients").isEmpty());
        assertFalse(p.at("/evidence/labelPhotoChecked").asBoolean());
        sourceStatus = 503;
        assertEquals(p, json.readTree(get("products/4760095105863").body()));
        assertEquals(1, calls.get());
    }
    @Test void foreignMarketAndDifferentPackDoNotFillLocalNutrition() throws Exception {
        sourceBody = providerPanel("4760177560085", "400 g", "germany", "g");
        assertTrue(json.readTree(get("products/4760177560085").body()).at("/nutrition/values").isEmpty());
        db.update("DELETE FROM product_cache");
        sourceBody = providerPanel("4760177560085", "350 g", "azerbaijan", "g");
        assertTrue(json.readTree(get("products/4760177560085").body()).at("/nutrition/values").isEmpty());
        assertEquals(2, calls.get());
    }
    @Test void cachedProviderDisagreementRemainsFlaggedAfterCacheExpiry() throws Exception {
        String barcode = "4760018505107";
        sourceBody = providerPanel(barcode, "400 g", "germany", "g");
        assertEquals(200, get("products/" + barcode).statusCode());
        var imported = new NutritionFeeds.Feed("retailer-test", NutritionSource.Kind.RETAILER_REPORTED,
            "Test retailer", "2025-01-01T00:00:00Z", List.of(new NutritionFeeds.Input(barcode, "400 g", "https://example.test/jam",
            new NutritionLabel("PER_100_G", Map.of("sugars", 60d)))));
        assertEquals("NUTRITION_DISAGREEMENT", feeds.importFeed(imported, false).conflicts().getFirst().reason());
        db.update("UPDATE product_cache SET stored_at=0");
        var product = json.readTree(get("products/" + barcode).body());
        assertEquals("CONFLICT", product.at("/nutritionSource/kind").asString());
        assertTrue(product.at("/nutrition/values").isEmpty());
        assertEquals(1, calls.get());
    }
    @Test void realLookupPreservesProvenanceAndZero() throws Exception {
        var response = get("products/3017620422003"); assertEquals(200, response.statusCode());
        JsonNode product = json.readTree(response.body());
        assertEquals(321d, product.path("nutrients").path("energyKcal").doubleValue());
        assertEquals(0d, product.path("nutrients").path("salt").doubleValue());
        assertFalse(product.path("nutrients").has("sugars"));
        assertEquals("OPEN_FOOD_FACTS", product.path("source").asString());
        assertFalse(product.path("demo").asBoolean());
        assertEquals("en:milk", product.path("traces").get(0).asString());
        assertTrue(product.path("sourceUrl").asString().endsWith("3017620422003"));
    }
    @Test void repeatLookupUsesPersistentCache() throws Exception {
        assertEquals(200, get("products/3017620422003").statusCode());
        sourceStatus = 500;
        assertEquals(200, get("products/3017620422003").statusCode());
        assertEquals(1, calls.get());
        assertEquals(1, db.queryForObject("SELECT COUNT(*) FROM product_cache", Integer.class));
    }
    @Test void expiredCacheIsRefreshed() throws Exception {
        get("products/3017620422003");
        db.update("UPDATE product_cache SET stored_at=0");
        assertEquals(200, get("products/3017620422003").statusCode()); assertEquals(2, calls.get());
    }
    @Test void missingProductIsNotFabricatedOrCached() throws Exception {
        sourceStatus = 404; sourceBody = "{\"status\":\"failure\"}";
        assertEquals(404, get("products/3017620422003").statusCode());
        assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM product_cache", Integer.class));
        assertEquals(1, db.queryForObject("SELECT COUNT(*) FROM product_lookup_misses", Integer.class));
    }
    @Test void providerFailureDoesNotBecomeMissingProduct() throws Exception {
        sourceStatus = 503;
        assertEquals(503, get("products/3017620422003").statusCode());
        assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM product_cache", Integer.class));
    }
    @Test void malformedJsonAndMismatchedProductAreRejected() throws Exception {
        sourceBody = "not-json";
        assertEquals(503, get("products/3017620422003").statusCode());
        sourceBody = "{\"product\":{\"code\":\"2000000000015\"}}";
        assertEquals(503, get("products/3017620422003").statusCode());
    }
    @Test void incompleteDataStaysUnknown() throws Exception {
        sourceBody = """
            {"product":{"code":"3017620422003","nutriscore_grade":"unknown",
             "nutrition":{"input_sets":[
                {"per":"100g","per_quantity":100,"per_unit":"g","preparation":"as_sold","source":"estimate",
                 "nutrients":{"salt":{"value":0,"unit":"g"}}},
                {"per":"serving","per_quantity":100,"per_unit":"g","preparation":"as_sold","source":"packaging",
                 "nutrients":{"sugars":{"value":6,"unit":"g"}}},
                {"per":"100g","per_quantity":100,"per_unit":"g","preparation":"as_sold","source":"packaging",
                 "nutrients":{"salt":{"value_computed":0,"unit":"g"},"sugars":{"value":1,"modifier":"<","unit":"g"}}}
             ]}}}
            """;
        JsonNode p = json.readTree(get("products/3017620422003").body());
        assertTrue(p.path("nutrients").isEmpty()); assertEquals("", p.path("nutriScore").asString());
        assertEquals("", p.path("ingredients").asString());
    }
    @Test void providerQuotaIsEnforcedBeforeNetwork() {
        OpenFoodFactsClient limited = new OpenFoodFactsClient("http://127.0.0.1:" + source.getAddress().getPort(), "EtiketTest/0.1", 3, 5000);
        limited.fetch("3017620422003");
        LookupException e = assertThrows(LookupException.class, () -> limited.fetch("3017620422003"));
        assertEquals(429, e.status); assertEquals(1, calls.get());
    }
    @Test void knownCatalogueDataIsNotRemovedByAProviderMiss() throws Exception {
        sourceStatus = 404;
        sourceBody = "{\"status\":\"failure\",\"result\":{\"id\":\"product_not_found\"}}";
        var first = json.readTree(get("products/4760177560085").body());
        assertEquals("BAZARSTORE", first.path("source").asString());
        var repeated = json.readTree(get("products/4760177560085").body());
        assertEquals(first, repeated);
        assertEquals(1, calls.get());
        assertEquals(1, db.queryForObject("SELECT COUNT(*) FROM product_lookup_misses", Integer.class));
    }
    @Test void confirmedMissingIsNegativelyCachedButExpires() throws Exception {
        sourceStatus = 404;
        sourceBody = "{\"status\":\"failure\",\"result\":{\"id\":\"product_not_found\"}}";
        assertEquals(404, get("products/3017620422003").statusCode());
        assertEquals(404, get("products/3017620422003").statusCode());
        assertEquals(1, calls.get(), "Missing barcodes must not burn upstream quota repeatedly");
        db.update("UPDATE product_lookup_misses SET checked_at=0");
        sourceStatus = 200;
        sourceBody = providerPanel("3017620422003", "100 g", "azerbaijan", "g");
        assertEquals(200, get("products/3017620422003").statusCode());
        assertEquals(2, calls.get());
        assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM product_lookup_misses", Integer.class));
    }
    @Test void providerFailureEnvelopeCannotBecomeMissingCache() throws Exception {
        sourceBody = "{\"status\":\"failure\",\"result\":{\"id\":\"temporarily_unavailable\"}}";
        assertEquals(503, get("products/3017620422003").statusCode());
        assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM product_lookup_misses", Integer.class));
        sourceBody = "{\"status\":\"failure\",\"result\":{\"id\":\"product_not_found\"}}";
        assertEquals(404, get("products/3017620422003").statusCode());
        assertEquals(1, db.queryForObject("SELECT COUNT(*) FROM product_lookup_misses", Integer.class));
    }
    @Test void expiredPositiveDataIsServedOnlyOnTemporaryProviderFailure() throws Exception {
        var original = json.readTree(get("products/3017620422003").body());
        db.update("UPDATE product_cache SET stored_at=?", System.currentTimeMillis() - 2L * 86_400_000L);
        sourceStatus = 503;
        assertEquals(original, json.readTree(get("products/3017620422003").body()));
        assertEquals(2, calls.get());
        assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM product_lookup_misses", Integer.class));
        db.update("UPDATE product_cache SET stored_at=?", System.currentTimeMillis() - 9L * 86_400_000L);
        assertEquals(503, get("products/3017620422003").statusCode());
    }
    @Test void confirmedNotFoundInvalidatesExpiredPositiveCache() throws Exception {
        assertEquals(200, get("products/3017620422003").statusCode());
        db.update("UPDATE product_cache SET stored_at=?", System.currentTimeMillis() - 2L * 86_400_000L);
        sourceStatus = 404;
        assertEquals(404, get("products/3017620422003").statusCode());
        assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM product_cache", Integer.class));
        assertEquals(404, get("products/3017620422003").statusCode());
        assertEquals(2, calls.get());
    }
    @Test void azerbaijaniNamesAndIngredientsArePreferredWhenProvided() throws Exception {
        sourceBody = """
            {"status":"success","product":{"code":"3017620422003","product_name":"Default",
             "product_name_az":"Azərbaycan adı","ingredients_text":"Wheat", "ingredients_text_az":"Buğda",
             "lang":"en"}}
            """;
        var product = json.readTree(get("products/3017620422003").body());
        assertEquals("Azərbaycan adı", product.path("name").asString());
        assertEquals("Buğda", product.path("ingredients").asString());
        assertEquals("az", product.path("ingredientsLanguage").asString());
    }
    @Test void malformedCachedProductIsRefetched() throws Exception {
        db.update("INSERT INTO product_cache(barcode,payload,stored_at) VALUES (?,?,?)",
            "3017620422003", "{invalid", System.currentTimeMillis());
        assertEquals(200, get("products/3017620422003").statusCode());
        assertEquals(1, calls.get());
    }

    @Test void providerCategoryGradesACompletePanelAndSurvivesTheCache() throws Exception {
        sourceBody = cerealWithCategories("[\"en:breakfasts\",\"en:cereals-and-potatoes\",\"en:breakfast-cereals\"]");
        var response = get("products/3017620422003");
        assertEquals(200, response.statusCode(), response.body());
        JsonNode p = json.readTree(response.body());
        assertEquals("GENERAL", p.path("nutriScoreCategory").asString());
        assertEquals("COMPUTED", p.at("/nutriScoreAssessment/status").asString());
        // energy 1590 kJ 4 + sugars 12 g 3 + sat. fat 1.2 g 1 + salt 0.5 g 2 = 10 ; protein 11 g 4 + fibre 9 g 5 = 9
        assertEquals(10, p.at("/nutriScoreAssessment/result/negativePoints").asInt());
        assertEquals(9, p.at("/nutriScoreAssessment/result/positivePoints").asInt());
        assertEquals(1, p.at("/nutriScoreAssessment/result/score").asInt());
        assertEquals("b", p.at("/nutriScoreAssessment/result/grade").asString());
        assertEquals("proteins", p.at("/nutriScoreAssessment/result/components/4/id").asString());
        assertTrue(p.at("/nutriScoreAssessment/notes").toString().contains("FRUIT_VEG_LEGUMES_UNKNOWN_COUNTED_AS_ZERO"));
        // The provider's own grade stays in the legacy field for 0.7 clients.
        assertEquals("c", p.path("nutriScore").asString());
        assertEquals(p, json.readTree(get("products/3017620422003").body()));
        assertEquals(1, calls.get());
    }
    @Test void noGradeIsInventedWithoutACategoryOrACompletePanel() throws Exception {
        JsonNode uncategorised = json.readTree(get("products/3017620422003").body());
        assertEquals("", uncategorised.path("nutriScoreCategory").asString());
        assertEquals("CATEGORY_UNKNOWN", uncategorised.at("/nutriScoreAssessment/status").asString());
        assertFalse(uncategorised.at("/nutriScoreAssessment/result").isObject());

        db.update("DELETE FROM product_cache");
        sourceBody = providerPanel("3017620422003", "100 g", "germany", "g", "[\"en:snacks\",\"en:sweet-snacks\"]");
        JsonNode incomplete = json.readTree(get("products/3017620422003").body());
        assertEquals("GENERAL", incomplete.path("nutriScoreCategory").asString());
        assertEquals("INSUFFICIENT_DATA", incomplete.at("/nutriScoreAssessment/status").asString());
        assertEquals("[\"saturatedFat\",\"protein\"]", incomplete.at("/nutriScoreAssessment/missing").toString());

        sourceStatus = 503;
        JsonNode starter = json.readTree(get("products/4760177560085").body());
        assertEquals("CATEGORY_UNKNOWN", starter.at("/nutriScoreAssessment/status").asString());
    }
    @Test void excludedCategoriesAreNotGraded() throws Exception {
        sourceBody = cerealWithCategories("[\"en:beverages\",\"en:alcoholic-beverages\",\"en:beers\"]");
        JsonNode p = json.readTree(get("products/3017620422003").body());
        assertEquals("EXEMPT", p.path("nutriScoreCategory").asString());
        assertEquals("NOT_APPLICABLE", p.at("/nutriScoreAssessment/status").asString());
    }
    @Test void matchedLocalPanelAlsoUsesTheProviderCategory() throws Exception {
        sourceBody = providerPanel("4760095105863", "1000 ml", "azerbaijan", "ml", "[\"en:dairies\",\"en:dairy-drinks\"]");
        JsonNode p = json.readTree(get("products/4760095105863").body());
        assertEquals("BAZARSTORE", p.path("source").asString());
        assertEquals("BEVERAGE", p.path("nutriScoreCategory").asString());
        assertEquals("INSUFFICIENT_DATA", p.at("/nutriScoreAssessment/status").asString());
    }
    @Test void cacheEntriesFromBeforeCategoriesStayUngraded() throws Exception {
        sourceBody = cerealWithCategories("[\"en:breakfast-cereals\"]");
        assertEquals(200, get("products/3017620422003").statusCode());
        String payload = db.queryForObject("SELECT payload FROM product_cache WHERE barcode=?", String.class, "3017620422003");
        var tree = json.readTree(payload);
        var product = (tools.jackson.databind.node.ObjectNode) tree.path("product");
        product.remove("nutriScoreCategory");
        product.remove("nutriScoreAssessment");
        db.update("UPDATE product_cache SET payload=? WHERE barcode=?", json.writeValueAsString(tree), "3017620422003");
        JsonNode p = json.readTree(get("products/3017620422003").body());
        assertEquals("", p.path("nutriScoreCategory").asString());
        assertEquals("CATEGORY_UNKNOWN", p.at("/nutriScoreAssessment/status").asString());
        assertEquals(1, calls.get());
    }

    private static String cerealWithCategories(String categories) {
        return """
            {"product":{"code":"3017620422003","product_name":"Test cereal","quantity":"500 g","lang":"en",
            "nutriscore_grade":"c","categories_tags":%s,
            "nutrition":{"input_sets":[{"per":"100g","per_quantity":100,"per_unit":"g","preparation":"as_sold","source":"packaging",
             "nutrients":{"energy-kcal":{"value":380,"unit":"kcal"},"fat":{"value":7,"unit":"g"},
              "saturated-fat":{"value":1.2,"unit":"g"},"carbohydrates":{"value":60,"unit":"g"},"sugars":{"value":12,"unit":"g"},
              "fiber":{"value":9,"unit":"g"},"proteins":{"value":11,"unit":"g"},"salt":{"value":0.5,"unit":"g"}}}]}}}
            """.formatted(categories);
    }

    private static String providerPanel(String code, String pack, String market, String unit) {
        return providerPanel(code, pack, market, unit, "[]");
    }

    private static String providerPanel(String code, String pack, String market, String unit, String categories) {
        return """
            {"product":{"code":"%s","product_name":"External example","quantity":"%s","countries_tags":["en:%s"],
            "categories_tags":%s,
            "nutrition":{"input_sets":[{"per":"100%s","per_quantity":100,"per_unit":"%s","preparation":"as_sold","source":"manufacturer",
             "nutrients":{"energy-kcal":{"value":272,"unit":"kcal"},"salt":{"value":0,"unit":"g"},"sugars":{"value":68,"unit":"g"}}}]}}}
            """.formatted(code, pack, market, categories, unit, unit);
    }
}
