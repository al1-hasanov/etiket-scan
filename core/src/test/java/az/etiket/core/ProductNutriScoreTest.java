package az.etiket.core;

import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ProductNutriScoreTest {
    private static final NutritionLabel CEREAL = new NutritionLabel("PER_100_G", Map.of("energyKcal", 380d, "fat", 7d,
        "saturatedFat", 1.2d, "carbohydrates", 60d, "sugars", 12d, "fiber", 9d, "protein", 11d, "salt", 0.5d));

    private static Product product(NutritionLabel label, String category) {
        return new Product("3017620422003", "Cereal", "Fixture", "500 g", "", "", "c", Map.of(), List.of(), List.of(),
            "OPEN_FOOD_FACTS", "https://world.openfoodfacts.org/product/3017620422003", "", "", false, null, null,
            label, null, category, null);
    }

    @Test void productWithCategoryAndCompleteLabelGetsItsOwnGrade() {
        var p = product(CEREAL, "GENERAL");
        assertEquals("GENERAL", p.nutriScoreCategory());
        assertEquals(NutriScore.Status.COMPUTED, p.nutriScoreAssessment().status());
        assertEquals("b", p.nutriScoreAssessment().grade());
        assertEquals(1, p.nutriScoreAssessment().result().score());
        // The source-supplied legacy grade is left untouched for older clients.
        assertEquals("c", p.nutriScore());
    }

    @Test void olderConstructorsAndPayloadsHaveAnUnknownCategory() {
        var legacy = new Product("3017620422003", "Cereal", "Fixture", "500 g", "", "", "", Map.of(), List.of(), List.of(),
            "OPEN_FOOD_FACTS", "", "", "", false, null, null, CEREAL, null);
        assertEquals("", legacy.nutriScoreCategory());
        assertEquals(NutriScore.Status.CATEGORY_UNKNOWN, legacy.nutriScoreAssessment().status());
        assertEquals(NutriScore.Status.CATEGORY_UNKNOWN, product(CEREAL, null).nutriScoreAssessment().status());
        assertEquals("", product(CEREAL, "NOT_A_CATEGORY").nutriScoreCategory());
        assertEquals("", product(CEREAL, "UNKNOWN").nutriScoreCategory());
    }

    @Test void aStoredAssessmentIsNeverTrusted() {
        var forged = new NutriScore.Assessment(NutriScore.Status.COMPUTED,
            new NutriScore.Result("a", -10, 0, 10, true, NutriScore.Category.GENERAL, List.of()), List.of(), List.of());
        var p = new Product("3017620422003", "Cereal", "Fixture", "500 g", "", "", "", Map.of(), List.of(), List.of(),
            "OPEN_FOOD_FACTS", "", "", "", false, null, null, NutritionLabel.empty(), null, "GENERAL", forged);
        assertEquals(NutriScore.Status.INSUFFICIENT_DATA, p.nutriScoreAssessment().status());
        assertEquals("", p.nutriScoreAssessment().grade());
    }

    @Test void categoryAndNutritionChangesRecalculate() {
        var unknown = product(CEREAL, "");
        var categorised = unknown.withNutriScoreCategory(NutriScore.Category.GENERAL);
        assertEquals("b", categorised.nutriScoreAssessment().grade());
        assertEquals("", categorised.withNutriScoreCategory(NutriScore.Category.UNKNOWN).nutriScoreCategory());
        var emptied = categorised.withNutrition(NutritionLabel.empty(), null);
        assertEquals("GENERAL", emptied.nutriScoreCategory());
        assertEquals(NutriScore.Status.INSUFFICIENT_DATA, emptied.nutriScoreAssessment().status());
        assertEquals(NutriScore.Status.NOT_APPLICABLE,
            categorised.withNutriScoreCategory(NutriScore.Category.EXEMPT).nutriScoreAssessment().status());
    }

    @Test void per100mlBeverageIsGradedFromTheExplicitPanel() {
        var juice = new NutritionLabel("PER_100_ML", Map.of("energyKcal", 45d, "fat", 0d, "sugars", 9d,
            "protein", 0.5d, "salt", 0d));
        var p = product(juice, "BEVERAGE");
        // energy 188 kJ -> 3, sugars 9 -> 7, sweeteners unknown -> 0 ; protein 0.5 -> 0  => 10 => E
        assertEquals(10, p.nutriScoreAssessment().result().score());
        assertEquals("e", p.nutriScoreAssessment().grade());
        assertTrue(p.nutriScoreAssessment().notes().contains("SWEETENERS_UNKNOWN_ASSUMED_ABSENT"));
        assertTrue(p.nutrients().isEmpty(), "per-100-ml values never leak into the legacy per-100-g map");
    }
}
