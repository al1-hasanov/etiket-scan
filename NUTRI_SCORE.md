# Nutri-Score calculation (core, step 1 of the score milestone)

`core/src/main/java/az/etiket/core/NutriScore.java` calculates the **2023 Nutri-Score** (general foods, cheese, fats/oils/nuts/seeds, beverages, water). It is shared by the backend and the Android app, like `IngredientExplainer`. Nothing calls it yet: wiring it into the API and the product page is the next step.

## Usage

```java
var label = new NutritionLabel("PER_100_G", Map.of("energyKcal", 250d, "fat", 4d, "saturatedFat", 0.6d,
    "sugars", 3.5d, "fiber", 6.5d, "protein", 9d, "salt", 1.1d));
var a = NutriScore.assess(label, NutriScore.Category.GENERAL, null, null);
a.status();          // COMPUTED
a.grade();           // "b"
a.result().components(); // per-component points for a "negatives / positives" breakdown
a.notes();           // assumptions, e.g. FRUIT_VEG_LEGUMES_UNKNOWN_COUNTED_AS_ZERO
```

`NutriScore.Category.fromOpenFoodFactsTags(tags)` maps Open Food Facts `categories_tags` to the scoring table.

## Rules Etiket adds on top of the algorithm

| Situation | Outcome |
| --- | --- |
| Energy, sugars, saturated fat, salt or protein missing (or fat, for the fats table) | `INSUFFICIENT_DATA` with the missing field names. No grade. |
| Category unknown | `CATEGORY_UNKNOWN`. No grade. The table cannot be guessed from the numbers. |
| Alcohol, baby food, spices, salt, supplements ... | `NOT_APPLICABLE` |
| Sugars missing but carbohydrates 0 / saturated fat missing but fat 0 | Treated as 0 and noted (same as Open Food Facts) |
| Fibre not declared | 0 points, noted |
| Fruit/vegetable/legume % unknown | 0 points, noted. Estimating it from the ingredient list is future work. |
| Beverage sweeteners unknown | Assumed absent, noted |

Energy is stored in kcal and converted to kJ (× 4.184). Labels print kJ, so a value right on a kJ threshold can occasionally differ by one point from the official grade. Storing `energyKj` would remove this.

Not implemented: the red-meat protein cap is available in `score(...)` but `assess(...)` does not detect red meat yet.

## Verification

`NutriScoreTest.matchesOpenFoodFactsExpectedResults` replays 51 expected 2023 results from Open Food Facts' own test suite (`core/src/test/resources/nutriscore/off-2023-expected.tsv`) and checks negative points, positive points, score and grade for every case. Thresholds come from Open Food Facts' `Nutriscore.pm` (2023 tables) and the Nutri-Score Scientific Committee update reports (2022 foods, 2023 beverages).

Run: `gradlew.bat -PbackendOnly :core:test`
