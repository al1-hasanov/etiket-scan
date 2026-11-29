package az.etiket.core;

import java.util.*;

/**
 * Nutri-Score, 2023 algorithm (general foods 2022 update + beverages 2023 update).
 *
 * <p>Thresholds, grade boundaries and special cases follow the Scientific Committee reports as implemented by
 * Open Food Facts (lib/ProductOpener/Nutriscore.pm and Food.pm). The golden test in NutriScoreTest replays
 * Open Food Facts' own expected 2023 results.
 *
 * <p>Two layers:
 * <ul>
 *   <li>{@link #score(Category, boolean, Components)}: the pure algorithm. Unknown components count 0 points.</li>
 *   <li>{@link #assess(NutritionLabel, Category, Double, Boolean)}: Etiket's entry point. It refuses to grade a
 *       label whose mandatory values are missing, and records every assumption it made in {@code notes}.</li>
 * </ul>
 * Shared by the backend and the offline Android app, like {@link IngredientExplainer}.
 */
public final class NutriScore {
    public static final String VERSION = "2023";
    /** kJ per kcal. Labels print both; Etiket stores kcal, so values near a kJ threshold can differ by one point. */
    static final double KJ_PER_KCAL = 4.184;
    /** kJ per gram of saturated fat, used for "energy from saturates" in the fats/oils/nuts/seeds category. */
    static final double KJ_PER_G_SATURATED_FAT = 37;

    /** Which scoring table applies. Comes from the product category, never guessed from the nutrition values. */
    public enum Category {
        GENERAL, CHEESE, FAT_OIL_NUTS_SEEDS, BEVERAGE, WATER,
        /** Nutri-Score does not apply (alcohol, baby food, spices, salt, supplements ...). */
        EXEMPT,
        /** No reliable category yet. No grade is calculated. */
        UNKNOWN;

        /**
         * Maps Open Food Facts category tags (for example {@code en:cheeses}) to a scoring table, following
         * the rules in Open Food Facts' Food.pm and Config_off.pm. Nuts and seeds are detected from
         * category tags only (Open Food Facts additionally uses customs codes).
         */
        public static Category fromOpenFoodFactsTags(Collection<String> tags) {
            if (tags == null || tags.isEmpty()) return UNKNOWN;
            Set<String> t = new HashSet<>();
            for (String tag : tags) if (tag != null) t.add(tag.trim().toLowerCase(Locale.ROOT));
            boolean notExempted = t.stream().anyMatch(NOT_EXEMPT::contains);
            if (!notExempted && t.stream().anyMatch(EXEMPT_TAGS::contains)) return EXEMPT;
            if (t.contains("en:spring-waters") && !t.contains("en:flavored-waters") && !t.contains("en:flavoured-waters"))
                return WATER;
            boolean beverage = (t.contains("en:beverages") || t.contains("en:beverage-preparations"))
                && t.stream().noneMatch(NOT_BEVERAGES::contains);
            if (beverage || t.stream().anyMatch(ALSO_BEVERAGES::contains)) return BEVERAGE;
            if (t.contains("en:cheeses") && !t.contains("fr:fromages-blancs")) return CHEESE;
            if (!t.contains("en:chestnuts") && t.stream().anyMatch(FAT_TAGS::contains)) return FAT_OIL_NUTS_SEEDS;
            // Any other categorised food uses the general table. An empty or unrecognised list stays UNKNOWN.
            return t.stream().anyMatch(tag -> tag.startsWith("en:")) ? GENERAL : UNKNOWN;
        }

        boolean beverageTable() { return this == BEVERAGE || this == WATER; }
    }

    private static final Set<String> EXEMPT_TAGS = Set.of("en:alcoholic-beverages", "en:baby-foods", "en:baby-milks",
        "en:chewing-gum", "en:food-additives", "en:dietary-supplements", "en:meal-replacements", "en:salts", "en:spices",
        "en:sugar-substitutes", "en:vinegars", "en:non-food-products");
    private static final Set<String> NOT_EXEMPT = Set.of("en:tea-based-beverages", "en:iced-teas",
        "en:herbal-tea-beverages", "en:coffee-beverages", "en:coffee-drinks");
    private static final Set<String> NOT_BEVERAGES = Set.of("en:meal-replacement", "en:soups");
    private static final Set<String> ALSO_BEVERAGES = Set.of("en:milks", "en:plant-based-milk-alternatives",
        "en:dairy-drinks", "en:plant-based-beverages", "en:tea-based-beverages", "en:iced-teas",
        "en:herbal-tea-beverages", "en:coffee-beverages", "en:coffee-drinks", "en:coffees", "en:herbal-teas", "en:teas");
    private static final Set<String> FAT_TAGS = Set.of("en:fats", "en:creams", "en:seeds", "en:nuts", "en:peanuts");

    // Points = number of thresholds strictly exceeded (saturated-fat ratio: reached or exceeded).
    private static final double[] ENERGY = {335, 670, 1005, 1340, 1675, 2010, 2345, 2680, 3015, 3350};
    private static final double[] ENERGY_BEVERAGES = {30, 90, 150, 210, 240, 270, 300, 330, 360, 390};
    private static final double[] ENERGY_FROM_SATURATES = {120, 240, 360, 480, 600, 720, 840, 960, 1080, 1200};
    private static final double[] SUGARS = {3.4, 6.8, 10, 14, 17, 20, 24, 27, 31, 34, 37, 41, 44, 48, 51};
    private static final double[] SUGARS_BEVERAGES = {0.5, 2, 3.5, 5, 6, 7, 8, 9, 10, 11};
    private static final double[] SATURATED_FAT = {1, 2, 3, 4, 5, 6, 7, 8, 9, 10};
    private static final double[] SATURATED_FAT_RATIO = {10, 16, 22, 28, 34, 40, 46, 52, 58, 64};
    private static final double[] SALT = {0.2, 0.4, 0.6, 0.8, 1, 1.2, 1.4, 1.6, 1.8, 2, 2.2, 2.4, 2.6, 2.8, 3, 3.2, 3.4, 3.6, 3.8, 4};
    private static final double[] FRUIT_VEG_LEGUMES = {40, 60, 80, 80, 80};
    private static final double[] FRUIT_VEG_LEGUMES_BEVERAGES = {40, 40, 60, 60, 80, 80};
    private static final double[] FIBER = {3.0, 4.1, 5.2, 6.3, 7.4};
    private static final double[] PROTEIN = {2.4, 4.8, 7.2, 9.6, 12, 14, 17};
    private static final double[] PROTEIN_BEVERAGES = {1.2, 1.5, 1.8, 2.1, 2.4, 2.7, 3.0};
    private static final int SWEETENER_POINTS = 4;
    private static final int RED_MEAT_MAX_PROTEIN_POINTS = 2;

    /**
     * Per-100 g / 100 ml inputs of the algorithm. Null means unknown and scores 0 points.
     * For {@link Category#FAT_OIL_NUTS_SEEDS}, {@code energyFromSaturatesKj} and {@code saturatedFatRatioPercent}
     * replace energy and saturated fat; the other categories use {@code energyKj} and {@code saturatedFat}.
     */
    public record Components(Double energyKj, Double energyFromSaturatesKj, Double sugars, Double saturatedFat,
            Double saturatedFatRatioPercent, Double salt, Double protein, Double fiber,
            Double fruitVegLegumesPercent, boolean nonNutritiveSweeteners) { }

    /** One line of the score breakdown, suitable for a "negatives / positives" list in the UI. */
    public record Component(String id, Double value, String unit, int points, int maxPoints, boolean negative) { }

    public record Result(String grade, int score, int negativePoints, int positivePoints, boolean proteinCounted,
            Category category, List<Component> components) {
        public Result { components = List.copyOf(components); }
    }

    public enum Status { COMPUTED, INSUFFICIENT_DATA, CATEGORY_UNKNOWN, NOT_APPLICABLE }

    /**
     * Etiket-facing outcome. {@code missing} names absent mandatory label values; {@code notes} lists every
     * assumption behind a computed grade (for example "FIBER_NOT_DECLARED_COUNTED_AS_ZERO").
     */
    public record Assessment(Status status, Result result, List<String> missing, List<String> notes) {
        public Assessment {
            missing = List.copyOf(missing);
            notes = List.copyOf(notes);
            if ((status == Status.COMPUTED) != (result != null)) throw new IllegalArgumentException("RESULT_STATUS_MISMATCH");
        }
        public String grade() { return result == null ? "" : result.grade(); }
    }

    private NutriScore() { }

    /**
     * Grades a transcribed label.
     *
     * @param fruitVegLegumesPercent share of fruit, vegetables, legumes (and olive, rapeseed, walnut oil) in %,
     *        or null when unknown (counted as 0 points and noted)
     * @param nonNutritiveSweeteners for beverages: whether the ingredients contain non-nutritive sweeteners,
     *        or null when unknown (assumed absent and noted)
     */
    public static Assessment assess(NutritionLabel label, Category category, Double fruitVegLegumesPercent,
            Boolean nonNutritiveSweeteners) {
        Category table = category == null ? Category.UNKNOWN : category;
        if (table == Category.EXEMPT) return new Assessment(Status.NOT_APPLICABLE, null, List.of(), List.of());
        if (table == Category.UNKNOWN) return new Assessment(Status.CATEGORY_UNKNOWN, null, List.of(), List.of());
        if (table == Category.WATER) {
            Result water = new Result("a", 0, 0, 0, false, Category.WATER, List.of());
            return new Assessment(Status.COMPUTED, water, List.of(), List.of("WATER_IS_ALWAYS_A"));
        }
        if (fruitVegLegumesPercent != null && (!Double.isFinite(fruitVegLegumesPercent)
                || fruitVegLegumesPercent < 0 || fruitVegLegumesPercent > 100))
            throw new IllegalArgumentException("FRUIT_VEG_LEGUMES_PERCENT_INVALID");

        Map<String, Double> v = label == null ? Map.of() : label.values();
        List<String> notes = new ArrayList<>();
        Double sugars = v.get("sugars");
        if (sugars == null && Double.valueOf(0).equals(v.get("carbohydrates"))) {
            sugars = 0d; notes.add("SUGARS_ZERO_FROM_ZERO_CARBOHYDRATES");
        }
        Double saturatedFat = v.get("saturatedFat");
        if (saturatedFat == null && Double.valueOf(0).equals(v.get("fat"))) {
            saturatedFat = 0d; notes.add("SATURATED_FAT_ZERO_FROM_ZERO_FAT");
        }

        List<String> missing = new ArrayList<>();
        if (label == null || label.basis().isEmpty()) missing.add("basis");
        if (!v.containsKey("energyKcal")) missing.add("energyKcal");
        if (sugars == null) missing.add("sugars");
        if (saturatedFat == null) missing.add("saturatedFat");
        if (!v.containsKey("salt")) missing.add("salt");
        if (!v.containsKey("protein")) missing.add("protein");
        if (table == Category.FAT_OIL_NUTS_SEEDS && !v.containsKey("fat") && !Double.valueOf(0).equals(saturatedFat))
            missing.add("fat");
        if (!missing.isEmpty()) return new Assessment(Status.INSUFFICIENT_DATA, null, missing, List.of());

        if (table.beverageTable() && "PER_100_G".equals(label.basis())) notes.add("BEVERAGE_LABEL_PER_100_G");
        if (!table.beverageTable() && "PER_100_ML".equals(label.basis())) notes.add("FOOD_LABEL_PER_100_ML");
        notes.add("ENERGY_CONVERTED_FROM_KCAL");
        Double fiber = v.get("fiber");
        if (fiber == null) notes.add("FIBER_NOT_DECLARED_COUNTED_AS_ZERO");
        if (fruitVegLegumesPercent == null) notes.add("FRUIT_VEG_LEGUMES_UNKNOWN_COUNTED_AS_ZERO");
        boolean sweeteners = Boolean.TRUE.equals(nonNutritiveSweeteners);
        if (table == Category.BEVERAGE && nonNutritiveSweeteners == null) notes.add("SWEETENERS_UNKNOWN_ASSUMED_ABSENT");

        Double ratio = null;
        Double energyFromSaturates = null;
        if (table == Category.FAT_OIL_NUTS_SEEDS) {
            energyFromSaturates = saturatedFat * KJ_PER_G_SATURATED_FAT;
            ratio = saturatedFatRatio(saturatedFat, v.get("fat"));
        }
        Components components = new Components(v.get("energyKcal") * KJ_PER_KCAL, energyFromSaturates, sugars,
            saturatedFat, ratio, v.get("salt"), v.get("protein"), fiber, fruitVegLegumesPercent, sweeteners);
        return new Assessment(Status.COMPUTED, score(table, false, components), List.of(), notes);
    }

    /** Saturated fat as % of total fat, rounded to one decimal like Open Food Facts. */
    static double saturatedFatRatio(double saturatedFat, Double fat) {
        if (saturatedFat <= 0) return 0;
        double total = fat == null || fat <= 0 ? saturatedFat : fat;
        return Math.round(saturatedFat / total * 100 * 10) / 10.0;
    }

    /**
     * The 2023 algorithm. Unknown (null) components score 0 points, as in Open Food Facts.
     *
     * @param redMeat products of beef, pork, lamb, game etc.: protein points are capped at 2
     */
    public static Result score(Category category, boolean redMeat, Components c) {
        Objects.requireNonNull(c, "components");
        if (category == null || category == Category.UNKNOWN || category == Category.EXEMPT)
            throw new IllegalArgumentException("NUTRI_SCORE_CATEGORY_NOT_SCORABLE");
        if (category == Category.WATER) return new Result("a", 0, 0, 0, false, category, List.of());
        boolean beverage = category.beverageTable();
        boolean fats = category == Category.FAT_OIL_NUTS_SEEDS;

        List<Component> negatives = new ArrayList<>();
        if (fats) negatives.add(component("energy_from_saturated_fat", c.energyFromSaturatesKj(), "kJ", ENERGY_FROM_SATURATES, false, true));
        else negatives.add(component("energy", c.energyKj(), "kJ", beverage ? ENERGY_BEVERAGES : ENERGY, false, true));
        negatives.add(component("sugars", c.sugars(), "g", beverage ? SUGARS_BEVERAGES : SUGARS, false, true));
        if (fats) negatives.add(component("saturated_fat_ratio", c.saturatedFatRatioPercent(), "%", SATURATED_FAT_RATIO, true, true));
        else negatives.add(component("saturated_fat", c.saturatedFat(), "g", SATURATED_FAT, false, true));
        negatives.add(component("salt", c.salt(), "g", SALT, false, true));
        if (beverage) negatives.add(new Component("non_nutritive_sweeteners", c.nonNutritiveSweeteners() ? 1d : 0d,
            "number", c.nonNutritiveSweeteners() ? SWEETENER_POINTS : 0, SWEETENER_POINTS, true));
        int negativePoints = negatives.stream().mapToInt(Component::points).sum();

        boolean countProtein = beverage || category == Category.CHEESE || negativePoints < (fats ? 7 : 11);
        List<Component> positives = new ArrayList<>();
        if (countProtein) {
            Component protein = component("proteins", c.protein(), "g", beverage ? PROTEIN_BEVERAGES : PROTEIN, false, false);
            if (redMeat && protein.points() > RED_MEAT_MAX_PROTEIN_POINTS)
                protein = new Component(protein.id(), protein.value(), protein.unit(), RED_MEAT_MAX_PROTEIN_POINTS, protein.maxPoints(), false);
            positives.add(protein);
        }
        positives.add(component("fiber", c.fiber(), "g", FIBER, false, false));
        positives.add(component("fruits_vegetables_legumes", c.fruitVegLegumesPercent(), "%",
            beverage ? FRUIT_VEG_LEGUMES_BEVERAGES : FRUIT_VEG_LEGUMES, false, false));
        int positivePoints = positives.stream().mapToInt(Component::points).sum();

        int score = negativePoints - positivePoints;
        List<Component> all = new ArrayList<>(negatives);
        all.addAll(positives);
        return new Result(grade(score, category), score, negativePoints, positivePoints, countProtein, category, all);
    }

    static String grade(int score, Category category) {
        if (category == Category.WATER) return "a";
        if (category == Category.BEVERAGE) return score <= 2 ? "b" : score <= 6 ? "c" : score <= 9 ? "d" : "e";
        int aLimit = category == Category.FAT_OIL_NUTS_SEEDS ? -6 : 0;
        return score <= aLimit ? "a" : score <= 2 ? "b" : score <= 10 ? "c" : score <= 18 ? "d" : "e";
    }

    private static Component component(String id, Double value, String unit, double[] thresholds,
            boolean inclusive, boolean negative) {
        int points = 0;
        if (value != null) for (double threshold : thresholds)
            if (inclusive ? value >= threshold : value > threshold) points++;
        return new Component(id, value, unit, points, thresholds.length, negative);
    }
}
