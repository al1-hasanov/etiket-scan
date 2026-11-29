# Nutri-Score calculation (core, step 1 of the score milestone)

`core/src/main/java/az/etiket/core/NutriScore.java` calculates the **2023 Nutri-Score** (general foods, cheese, fats/oils/nuts/seeds, beverages, water). It is shared by the backend and the Android app, like `IngredientExplainer`.

## In the product API (stage 1a)

Every product in `/api/v1/products/{barcode}` and the catalogue pages has two additive fields:

```json
"nutriScoreCategory": "GENERAL",
"nutriScoreAssessment": {
  "status": "COMPUTED",
  "result": { "grade": "b", "score": 1, "negativePoints": 10, "positivePoints": 9, "proteinCounted": true,
              "category": "GENERAL", "components": [ { "id": "energy", "value": 1589.9, "unit": "kJ", "points": 4, "maxPoints": 10, "negative": true } ] },
  "missing": [],
  "notes": ["ENERGY_CONVERTED_FROM_KCAL", "FRUIT_VEG_LEGUMES_UNKNOWN_COUNTED_AS_ZERO"]
}
```

- `status` is `COMPUTED`, `INSUFFICIENT_DATA` (see `missing`), `CATEGORY_UNKNOWN` or `NOT_APPLICABLE`. `result` is null unless computed.
- `nutriScoreCategory` is empty when unknown. In 1a it comes only from Open Food Facts `categories_tags`. A catalogue product that borrows a matched Open Food Facts panel also borrows its category. Starter catalogue products stay `CATEGORY_UNKNOWN` until stage 1b adds stored categories.
- The assessment is recalculated on every load from `nutrition` and `nutriScoreCategory`; a stored or submitted assessment is ignored.
- The legacy `nutriScore` field is unchanged: it is still the grade supplied by the source, so 0.7 Android clients behave as before.
- Open Food Facts cache entries written before this release have no category and show `CATEGORY_UNKNOWN` until they refresh (24 hours by default).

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

## In the Android app (stage 2a, app 0.8.0)

The product page shows Etiket's own grade card for every non-demo product: the A–E letter in the official colour, or a plain reason (not enough data with the missing values, category unknown, or not applicable). When fibre or the fruit/vegetable share is unknown, the card says the real grade may be better; for drinks with unchecked sweeteners, it says the grade could be worse. The grade reported by the source is shown underneath when there is one. Product lists show the calculated grade, falling back to the source grade.

**Breakdown (stage 2b).** Under a calculated grade, "Show how it was calculated" expands the breakdown: what lowers the grade (energy, sugars, saturated fat or, for oils, energy from saturated fat and saturated share of fat, salt, and sweeteners for drinks) and what improves it (protein, fibre, fruit/vegetables/legumes), each with its value and points such as `3/15`. Unknown values read "Unknown (counted as 0)". When protein is not counted, the card says why, and the last line shows the sum, for example `Score: 10 − 9 = 1 (lower is better)`.

The app stores `nutriScoreCategory` with saved and cached products and recalculates the grade on the device, so it also works offline. Products saved by 0.7 have no category and show "category unknown" until they are opened again from the API.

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
