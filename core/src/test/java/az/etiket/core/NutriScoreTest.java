package az.etiket.core;

import az.etiket.core.NutriScore.Category;
import az.etiket.core.NutriScore.Components;
import az.etiket.core.NutriScore.Status;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class NutriScoreTest {

    /** Replays Open Food Facts' own expected 2023 results: same points, score and grade. */
    @Test void matchesOpenFoodFactsExpectedResults() throws IOException {
        int checked = 0;
        try (var in = getClass().getResourceAsStream("/nutriscore/off-2023-expected.tsv")) {
            assertNotNull(in, "golden file missing");
            var reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            List<String> header = null;
            for (String line; (line = reader.readLine()) != null; ) {
                if (line.startsWith("#") || line.isBlank()) continue;
                String[] cells = line.split("\t", -1);
                if (header == null) { header = List.of(cells); continue; }
                Map<String, String> row = new HashMap<>();
                for (int i = 0; i < header.size(); i++) row.put(header.get(i), cells[i]);
                var components = new Components(num(row, "energyKj"), num(row, "energyFromSaturatesKj"), num(row, "sugars"),
                    num(row, "saturatedFat"), num(row, "saturatedFatRatio"), num(row, "salt"), num(row, "protein"),
                    num(row, "fiber"), num(row, "fruitVegLegumes"), Boolean.parseBoolean(row.get("sweeteners")));
                var result = NutriScore.score(Category.valueOf(row.get("category")),
                    Boolean.parseBoolean(row.get("redMeat")), components);
                String name = row.get("name");
                assertEquals(Integer.parseInt(row.get("negativePoints")), result.negativePoints(), name + " negative points");
                assertEquals(Integer.parseInt(row.get("positivePoints")), result.positivePoints(), name + " positive points");
                assertEquals(Integer.parseInt(row.get("score")), result.score(), name + " score");
                assertEquals(row.get("grade"), result.grade(), name + " grade");
                checked++;
            }
        }
        assertEquals(51, checked);
    }

    private static Double num(Map<String, String> row, String key) {
        String value = row.get(key);
        return value == null || value.isEmpty() ? null : Double.valueOf(value);
    }

    @Test void gradesATypicalGermanLabel() {
        // Vollkorn-Toast style label, per 100 g: 250 kcal, fat 4, sat 0.6, carbs 41, sugars 3.5, fibre 6.5, protein 9, salt 1.1
        var label = new NutritionLabel("PER_100_G", Map.of("energyKcal", 250d, "fat", 4d, "saturatedFat", 0.6d,
            "carbohydrates", 41d, "sugars", 3.5d, "fiber", 6.5d, "protein", 9d, "salt", 1.1d));
        var assessment = NutriScore.assess(label, Category.GENERAL, null, null);
        assertEquals(Status.COMPUTED, assessment.status());
        var r = assessment.result();
        // energy 1046 kJ -> 3, sugars 3.5 -> 1, sat fat 0.6 -> 0, salt 1.1 -> 5  => N = 9
        // protein 9 -> 3, fibre 6.5 -> 4, fruit/veg unknown -> 0        => P = 7
        assertEquals(9, r.negativePoints());
        assertEquals(7, r.positivePoints());
        assertEquals(2, r.score());
        assertEquals("b", r.grade());
        assertTrue(assessment.notes().contains("FRUIT_VEG_LEGUMES_UNKNOWN_COUNTED_AS_ZERO"));
        assertTrue(assessment.notes().contains("ENERGY_CONVERTED_FROM_KCAL"));
    }

    @Test void missingMandatoryValuesNeverProduceAGrade() {
        var label = new NutritionLabel("PER_100_G", Map.of("energyKcal", 400d, "sugars", 30d, "salt", 0.2d));
        var assessment = NutriScore.assess(label, Category.GENERAL, null, null);
        assertEquals(Status.INSUFFICIENT_DATA, assessment.status());
        assertNull(assessment.result());
        assertEquals("", assessment.grade());
        assertEquals(List.of("saturatedFat", "protein"), assessment.missing());
        assertEquals(Status.INSUFFICIENT_DATA, NutriScore.assess(NutritionLabel.empty(), Category.GENERAL, null, null).status());
    }

    @Test void explicitZeroIsKnownButMissingFibreIsOnlyNoted() {
        var label = new NutritionLabel("PER_100_G", Map.of("energyKcal", 0d, "fat", 0d, "carbohydrates", 0d,
            "protein", 0d, "salt", 0d));
        var assessment = NutriScore.assess(label, Category.GENERAL, null, null);
        assertEquals(Status.COMPUTED, assessment.status());
        assertTrue(assessment.notes().containsAll(List.of("SUGARS_ZERO_FROM_ZERO_CARBOHYDRATES",
            "SATURATED_FAT_ZERO_FROM_ZERO_FAT", "FIBER_NOT_DECLARED_COUNTED_AS_ZERO")));
        assertEquals("a", assessment.grade());
    }

    @Test void unknownOrExemptCategoryIsNotGraded() {
        var label = new NutritionLabel("PER_100_G", Map.of("energyKcal", 100d, "saturatedFat", 0d, "sugars", 0d,
            "protein", 1d, "salt", 0d, "fat", 0d));
        assertEquals(Status.CATEGORY_UNKNOWN, NutriScore.assess(label, Category.UNKNOWN, null, null).status());
        assertEquals(Status.CATEGORY_UNKNOWN, NutriScore.assess(label, null, null, null).status());
        assertEquals(Status.NOT_APPLICABLE, NutriScore.assess(label, Category.EXEMPT, null, null).status());
        assertThrows(IllegalArgumentException.class, () -> NutriScore.assess(label, Category.GENERAL, 120d, null));
    }

    @Test void onlyPlainWaterGetsABeverageA() {
        assertEquals("a", NutriScore.assess(NutritionLabel.empty(), Category.WATER, null, null).grade());
        // Unsweetened, sugar-free flavoured drink: still at best B under the beverage table.
        var zero = new NutritionLabel("PER_100_ML", Map.of("energyKcal", 0d, "fat", 0d, "sugars", 0d, "protein", 0d, "salt", 0d));
        assertEquals("b", NutriScore.assess(zero, Category.BEVERAGE, null, false).grade());
    }

    @Test void sweetenersAddFourPointsToBeveragesAndUnknownIsNoted() {
        var cola = new NutritionLabel("PER_100_ML", Map.of("energyKcal", 0.4d, "fat", 0d, "sugars", 0d, "protein", 0d, "salt", 0.02d));
        var withSweetener = NutriScore.assess(cola, Category.BEVERAGE, null, true);
        assertEquals(4, withSweetener.result().score());
        assertEquals("c", withSweetener.grade());
        var unknown = NutriScore.assess(cola, Category.BEVERAGE, null, null);
        assertEquals("b", unknown.grade());
        assertTrue(unknown.notes().contains("SWEETENERS_UNKNOWN_ASSUMED_ABSENT"));
    }

    @Test void proteinIsIgnoredForHighNegativeFoodsExceptCheese() {
        // Hard cheese, per 100 g: 400 kcal, fat 32, sat 20, sugars 0, protein 27, salt 1.8
        var cheese = new NutritionLabel("PER_100_G", Map.of("energyKcal", 400d, "fat", 32d, "saturatedFat", 20d,
            "sugars", 0d, "protein", 27d, "salt", 1.8d));
        var asCheese = NutriScore.assess(cheese, Category.CHEESE, null, null).result();
        var asGeneral = NutriScore.assess(cheese, Category.GENERAL, null, null).result();
        assertTrue(asCheese.proteinCounted());
        assertFalse(asGeneral.proteinCounted());
        assertEquals(asGeneral.score() - 7, asCheese.score());
    }

    @Test void fatsUseEnergyFromSaturatesAndRatio() {
        // Rapeseed oil: 828 kcal, fat 92, saturated 7  -> 259 kJ from saturates (2 points), ratio 7.6 % (0 points)
        var oil = new NutritionLabel("PER_100_ML", Map.of("energyKcal", 828d, "fat", 92d, "saturatedFat", 7d,
            "sugars", 0d, "protein", 0d, "salt", 0d));
        var r = NutriScore.assess(oil, Category.FAT_OIL_NUTS_SEEDS, null, null).result();
        assertEquals(2, r.negativePoints());
        assertEquals("b", r.grade());
        assertEquals(10.0, NutriScore.saturatedFatRatio(10, 100d));
        assertEquals(0.0, NutriScore.saturatedFatRatio(0, null));
    }

    @Test void redMeatCapsProteinPoints() {
        var steak = new Components(500d, null, 0d, 2d, null, 0.1d, 26d, 0d, 0d, false);
        assertEquals(7, NutriScore.score(Category.GENERAL, false, steak).positivePoints());
        assertEquals(2, NutriScore.score(Category.GENERAL, true, steak).positivePoints());
    }

    @Test void gradeBoundaries() {
        assertEquals("a", NutriScore.grade(0, Category.GENERAL));
        assertEquals("b", NutriScore.grade(1, Category.GENERAL));
        assertEquals("c", NutriScore.grade(3, Category.GENERAL));
        assertEquals("d", NutriScore.grade(11, Category.GENERAL));
        assertEquals("e", NutriScore.grade(19, Category.GENERAL));
        assertEquals("a", NutriScore.grade(-6, Category.FAT_OIL_NUTS_SEEDS));
        assertEquals("b", NutriScore.grade(-5, Category.FAT_OIL_NUTS_SEEDS));
        assertEquals("b", NutriScore.grade(-20, Category.BEVERAGE));
        assertEquals("c", NutriScore.grade(3, Category.BEVERAGE));
        assertEquals("d", NutriScore.grade(7, Category.BEVERAGE));
        assertEquals("e", NutriScore.grade(10, Category.BEVERAGE));
    }

    @Test void mapsOpenFoodFactsCategories() {
        assertEquals(Category.CHEESE, Category.fromOpenFoodFactsTags(List.of("en:dairies", "en:cheeses")));
        assertEquals(Category.BEVERAGE, Category.fromOpenFoodFactsTags(List.of("en:dairies", "en:milks")));
        assertEquals(Category.BEVERAGE, Category.fromOpenFoodFactsTags(List.of("en:beverages", "en:sodas")));
        assertEquals(Category.GENERAL, Category.fromOpenFoodFactsTags(List.of("en:beverages", "en:soups")));
        assertEquals(Category.WATER, Category.fromOpenFoodFactsTags(List.of("en:beverages", "en:waters", "en:spring-waters")));
        assertEquals(Category.BEVERAGE, Category.fromOpenFoodFactsTags(List.of("en:beverages", "en:spring-waters", "en:flavored-waters")));
        assertEquals(Category.FAT_OIL_NUTS_SEEDS, Category.fromOpenFoodFactsTags(List.of("en:fats", "en:vegetable-oils")));
        assertEquals(Category.GENERAL, Category.fromOpenFoodFactsTags(List.of("en:nuts", "en:chestnuts")));
        assertEquals(Category.EXEMPT, Category.fromOpenFoodFactsTags(List.of("en:beverages", "en:alcoholic-beverages", "en:beers")));
        assertEquals(Category.BEVERAGE, Category.fromOpenFoodFactsTags(List.of("en:beverages", "en:iced-teas")));
        assertEquals(Category.GENERAL, Category.fromOpenFoodFactsTags(List.of("en:snacks", "en:biscuits")));
        assertEquals(Category.UNKNOWN, Category.fromOpenFoodFactsTags(List.of()));
        assertEquals(Category.UNKNOWN, Category.fromOpenFoodFactsTags(null));
    }
}
