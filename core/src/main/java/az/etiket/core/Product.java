package az.etiket.core;

import java.util.List;
import java.util.Map;

/**
 * Missing nutrient keys mean unknown, never zero.
 * {@code nutriScore} is the grade supplied by the source, unchanged for older clients.
 * {@code nutriScoreAssessment} is Etiket's own calculation from {@code nutrition} and {@code nutriScoreCategory};
 * like {@code ingredientAnalysis}, it is always recalculated and never trusted from stored payloads.
 */
public record Product(String barcode, String name, String brand, String quantity,
        String ingredients, String ingredientsLanguage, String nutriScore,
        Map<String, Double> nutrients, List<String> allergens, List<String> traces,
        String source, String sourceUrl, String retrievedAt, String sourceUpdatedAt,
        boolean demo, ProductEvidence evidence, IngredientAnalysis ingredientAnalysis, NutritionLabel nutrition,
        NutritionSource nutritionSource, String nutriScoreCategory, NutriScore.Assessment nutriScoreAssessment) {
    public Product {
        nutrition = nutrition == null ? (nutrients.isEmpty() ? NutritionLabel.empty() : new NutritionLabel("PER_100_G", nutrients)) : nutrition;
        // Older clients label this legacy map per 100 g. Never expose per-100-ml values in it.
        nutrients = nutrition.basis().equals("PER_100_G") ? nutrition.values() : Map.of();
        allergens = List.copyOf(allergens);
        traces = List.copyOf(traces);
        if (evidence == null) evidence = ProductEvidence.unreviewed(source, ingredients, demo);
        if (nutritionSource == null && !nutrition.values().isEmpty()) {
            if ("REVIEWED_LABEL".equals(source) && evidence.labelPhotoChecked())
                nutritionSource = new NutritionSource(NutritionSource.Kind.PACKAGE_CHECKED, "", sourceUrl, sourceUpdatedAt, quantity);
            else if ("OPEN_FOOD_FACTS".equals(source))
                nutritionSource = new NutritionSource(NutritionSource.Kind.OPEN_FOOD_FACTS, "Open Food Facts", sourceUrl, retrievedAt, quantity);
        }
        // Always derive descriptions from the reported text and this dictionary version.
        // Stored payloads and older APIs do not need an ingredientAnalysis field.
        ingredientAnalysis = IngredientExplainer.analyze(ingredients, ingredientsLanguage);
        // Older payloads have no category. An unrecognised value is treated as unknown, never guessed.
        NutriScore.Category table = categoryOf(nutriScoreCategory);
        nutriScoreCategory = table == NutriScore.Category.UNKNOWN ? "" : table.name();
        nutriScoreAssessment = NutriScore.assess(nutrition, table, null, null);
    }

    /** Keeps the 0.7 canonical shape compiling (Android, tests, stored fixtures): category unknown. */
    public Product(String barcode, String name, String brand, String quantity,
            String ingredients, String ingredientsLanguage, String nutriScore,
            Map<String, Double> nutrients, List<String> allergens, List<String> traces,
            String source, String sourceUrl, String retrievedAt, String sourceUpdatedAt,
            boolean demo, ProductEvidence evidence, IngredientAnalysis ingredientAnalysis, NutritionLabel nutrition,
            NutritionSource nutritionSource) {
        this(barcode, name, brand, quantity, ingredients, ingredientsLanguage, nutriScore,
            nutrients, allergens, traces, source, sourceUrl, retrievedAt, sourceUpdatedAt, demo, evidence,
            ingredientAnalysis, nutrition, nutritionSource, "", null);
    }

    public Product withNutrition(NutritionLabel label, NutritionSource panelSource) {
        return new Product(barcode, name, brand, quantity, ingredients, ingredientsLanguage, nutriScore,
            nutrients, allergens, traces, source, sourceUrl, retrievedAt, sourceUpdatedAt, demo, evidence,
            ingredientAnalysis, label, panelSource, nutriScoreCategory, null);
    }

    public Product withNutriScoreCategory(NutriScore.Category category) {
        String value = category == null || category == NutriScore.Category.UNKNOWN ? "" : category.name();
        return new Product(barcode, name, brand, quantity, ingredients, ingredientsLanguage, nutriScore,
            nutrients, allergens, traces, source, sourceUrl, retrievedAt, sourceUpdatedAt, demo, evidence,
            ingredientAnalysis, nutrition, nutritionSource, value, null);
    }

    private static NutriScore.Category categoryOf(String value) {
        if (value == null || value.isBlank()) return NutriScore.Category.UNKNOWN;
        try {
            return NutriScore.Category.valueOf(value.trim());
        } catch (IllegalArgumentException unknown) {
            return NutriScore.Category.UNKNOWN;
        }
    }

    public Product(String barcode, String name, String brand, String quantity,
            String ingredients, String ingredientsLanguage, String nutriScore,
            Map<String, Double> nutrients, List<String> allergens, List<String> traces,
            String source, String sourceUrl, String retrievedAt, String sourceUpdatedAt,
            boolean demo, ProductEvidence evidence, IngredientAnalysis ingredientAnalysis, NutritionLabel nutrition) {
        this(barcode, name, brand, quantity, ingredients, ingredientsLanguage, nutriScore,
            nutrients, allergens, traces, source, sourceUrl, retrievedAt, sourceUpdatedAt, demo, evidence, ingredientAnalysis, nutrition, null);
    }

    public Product(String barcode, String name, String brand, String quantity,
            String ingredients, String ingredientsLanguage, String nutriScore,
            Map<String, Double> nutrients, List<String> allergens, List<String> traces,
            String source, String sourceUrl, String retrievedAt, String sourceUpdatedAt,
            boolean demo, ProductEvidence evidence, IngredientAnalysis ingredientAnalysis) {
        this(barcode, name, brand, quantity, ingredients, ingredientsLanguage, nutriScore,
            nutrients, allergens, traces, source, sourceUrl, retrievedAt, sourceUpdatedAt, demo, evidence, ingredientAnalysis, null);
    }

    public Product(String barcode, String name, String brand, String quantity,
            String ingredients, String ingredientsLanguage, String nutriScore,
            Map<String, Double> nutrients, List<String> allergens, List<String> traces,
            String source, String sourceUrl, String retrievedAt, String sourceUpdatedAt,
            boolean demo, ProductEvidence evidence) {
        this(barcode, name, brand, quantity, ingredients, ingredientsLanguage, nutriScore,
            nutrients, allergens, traces, source, sourceUrl, retrievedAt, sourceUpdatedAt, demo, evidence, null);
    }

    /** Keeps 0.1 fixtures, provider responses and saved products compatible. */
    public Product(String barcode, String name, String brand, String quantity,
            String ingredients, String ingredientsLanguage, String nutriScore,
            Map<String, Double> nutrients, List<String> allergens, List<String> traces,
            String source, String sourceUrl, String retrievedAt, String sourceUpdatedAt, boolean demo) {
        this(barcode, name, brand, quantity, ingredients, ingredientsLanguage, nutriScore,
            nutrients, allergens, traces, source, sourceUrl, retrievedAt, sourceUpdatedAt,
            demo, ProductEvidence.unreviewed(source, ingredients, demo));
    }
}
