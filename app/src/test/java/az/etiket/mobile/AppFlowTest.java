package az.etiket.mobile;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.view.*;
import android.widget.TextView;
import android.widget.EditText;
import android.app.AlertDialog;
import android.content.Context;
import az.etiket.core.*;
import java.io.*;
import org.junit.*;
import static org.junit.Assert.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowAlertDialog;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, qualifiers = "w360dp-h800dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class AppFlowTest {
    @Before public void clearData() {
        RuntimeEnvironment.getApplication().getSharedPreferences("etiket", Context.MODE_PRIVATE).edit()
            .clear().putBoolean("live", false).commit();
    }
    @Test public void cleanInstallDefaultsToRailwayAndLiveLookup() {
        var prefs = RuntimeEnvironment.getApplication().getSharedPreferences("etiket", Context.MODE_PRIVATE);
        prefs.edit().clear().commit();
        try (ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class).create().start()) {
            View root = c.get().getWindow().getDecorView();
            assertNotNull(find(root, "● Canlı API"));
            click(root, "Parametrlər");
            AlertDialog dialog = (AlertDialog) ShadowAlertDialog.getLatestDialog();
            assertEquals(ApiClient.DEFAULT_BASE, firstEditText(dialog.getWindow().getDecorView()).getText().toString());
        }
    }
    @Test public void conflictIsShownInTheProductPanelWithThePhotoOption() {
        var prefs = RuntimeEnvironment.getApplication().getSharedPreferences("etiket", Context.MODE_PRIVATE);
        Product p = StarterCatalogue.load(RuntimeEnvironment.getApplication()).stream()
            .filter(x -> x.barcode().equals("4760177560085")).findFirst().orElseThrow();
        new ProductStore(prefs).cacheCatalogue(ApiClient.DEFAULT_BASE,
            java.util.List.of(p.withNutrition(NutritionLabel.empty(), NutritionSource.conflict())));
        try (ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class).setup()) {
            click(c.get().getWindow().getDecorView(), "EN");
            click(c.get().getWindow().getDecorView(), p.name());
            View root = c.get().getWindow().getDecorView();
            assertNotNull(find(root, "Nutrition reports disagree"));
            assertNotNull(find(root, "Submit label photos"));
            assertNull(find(root, "Amounts reported per 100 g by the source"));
        }
    }
    @Test public void nutriScoreCardShowsTheGradeOrThePlainReason() {
        var prefs = RuntimeEnvironment.getApplication().getSharedPreferences("etiket", Context.MODE_PRIVATE);
        // N1 şor is one of the three products listed on the home page.
        Product base = StarterCatalogue.load(RuntimeEnvironment.getApplication()).stream()
            .filter(x -> x.barcode().equals("4760177560085")).findFirst().orElseThrow();
        var complete = new NutritionLabel("PER_100_G", java.util.Map.of("energyKcal", 380d, "fat", 7d, "saturatedFat", 1.2d,
            "carbohydrates", 60d, "sugars", 12d, "fiber", 9d, "protein", 11d, "salt", 0.5d));
        var partial = new NutritionLabel("PER_100_G", java.util.Map.of("energyKcal", 380d, "sugars", 12d, "saturatedFat", 1.2d));
        Product graded = base.withNutrition(complete, null).withNutriScoreCategory(NutriScore.Category.GENERAL);
        Product missing = base.withNutrition(partial, null).withNutriScoreCategory(NutriScore.Category.GENERAL);
        Product unknown = base.withNutrition(complete, null);
        Product exempt = base.withNutrition(complete, null).withNutriScoreCategory(NutriScore.Category.EXEMPT);
        java.util.Map<Product, String[]> expected = new java.util.LinkedHashMap<>();
        expected.put(graded, new String[]{"Nutri-Score B", "Calculated by Etiket from the nutrition table (2023 rules)."});
        expected.put(missing, new String[]{"Not enough data for Nutri-Score", "Missing: Salt, Protein"});
        expected.put(unknown, new String[]{"Product category unknown", null});
        expected.put(exempt, new String[]{"Nutri-Score does not apply to this product", null});
        for (var entry : expected.entrySet()) {
            // Cached through ProductJson, so the category must survive the device's JSON round trip.
            new ProductStore(prefs).cacheCatalogue(ApiClient.DEFAULT_BASE, java.util.List.of(entry.getKey()));
            try (ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class).setup()) {
                english(c.get());
                click(c.get().getWindow().getDecorView(), entry.getKey().name());
                View root = c.get().getWindow().getDecorView();
                for (String line : entry.getValue()) if (line != null) assertNotNull("Missing: " + line, find(root, line));
            }
        }
        new ProductStore(prefs).cacheCatalogue(ApiClient.DEFAULT_BASE, java.util.List.of(graded));
        try (ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class).setup()) {
            english(c.get());
            click(c.get().getWindow().getDecorView(), graded.name());
            View root = c.get().getWindow().getDecorView();
            assertNotNull(find(root, "Some positive values (fibre, fruit and vegetable share) are unknown and counted as zero, so the real grade may be better."));
            assertNull("Food is not checked for drink sweeteners", find(root, "Sweeteners could not be checked; if present, the grade would be worse."));
        }
    }
    @Test public void nutriScoreBreakdownExplainsEveryPointAndUnknownValue() {
        var prefs = RuntimeEnvironment.getApplication().getSharedPreferences("etiket", Context.MODE_PRIVATE);
        Product base = StarterCatalogue.load(RuntimeEnvironment.getApplication()).stream()
            .filter(x -> x.barcode().equals("4760177560085")).findFirst().orElseThrow();
        var cereal = new NutritionLabel("PER_100_G", java.util.Map.of("energyKcal", 380d, "fat", 7d, "saturatedFat", 1.2d,
            "carbohydrates", 60d, "sugars", 12d, "fiber", 9d, "protein", 11d, "salt", 0.5d));
        new ProductStore(prefs).cacheCatalogue(ApiClient.DEFAULT_BASE,
            java.util.List.of(base.withNutrition(cereal, null).withNutriScoreCategory(NutriScore.Category.GENERAL)));
        try (ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class).setup()) {
            english(c.get());
            click(c.get().getWindow().getDecorView(), base.name());
            View root = c.get().getWindow().getDecorView();
            TextView heading = find(root, "Lowers the grade");
            assertNotNull(heading);
            assertFalse("The breakdown starts collapsed", visible(heading));
            click(root, "Show how it was calculated");
            assertTrue(visible(heading));
            // energy 1590 kJ 4, sugars 12 g 3, saturated fat 1.2 g 1, salt 0.5 g 2 ; protein 11 g 4, fibre 9 g 5, fruit/veg unknown 0
            for (String line : new String[]{"1590 kJ", "4/10", "12 g", "3/15", "1.2 g", "1/10", "0.5 g", "2/20",
                    "Improves the grade", "11 g", "4/7", "9 g", "5/5", "Unknown (counted as 0)", "0/5",
                    "Score: 10 − 9 = 1 (lower is better)"})
                assertNotNull("Missing: " + line, find(root, line));
            assertNull(find(root, "Protein not counted: negative points are 11 or more."));
            click(root, "Hide the calculation");
            assertFalse(visible(heading));
        }
    }
    @Test public void nutriScoreBreakdownSaysWhenProteinIsNotCounted() {
        var prefs = RuntimeEnvironment.getApplication().getSharedPreferences("etiket", Context.MODE_PRIVATE);
        Product base = StarterCatalogue.load(RuntimeEnvironment.getApplication()).stream()
            .filter(x -> x.barcode().equals("4760177560085")).findFirst().orElseThrow();
        // Salty, fatty food: energy 4 + saturated fat 10 + salt 8 = 22 negative points, so protein is ignored.
        var salty = new NutritionLabel("PER_100_G", java.util.Map.of("energyKcal", 400d, "fat", 32d, "saturatedFat", 20d,
            "sugars", 0d, "protein", 27d, "salt", 1.8d));
        new ProductStore(prefs).cacheCatalogue(ApiClient.DEFAULT_BASE,
            java.util.List.of(base.withNutrition(salty, null).withNutriScoreCategory(NutriScore.Category.GENERAL)));
        try (ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class).setup()) {
            english(c.get());
            click(c.get().getWindow().getDecorView(), base.name());
            View root = c.get().getWindow().getDecorView();
            assertNotNull(find(root, "Nutri-Score E"));
            click(root, "Show how it was calculated");
            assertNotNull(find(root, "Protein not counted: negative points are 11 or more."));
            assertNull("Protein has no row when it is not counted", find(root, "4/7"));
            assertNotNull(find(root, "Score: 22 − 0 = 22 (lower is better)"));
        }
    }
    @Test public void nutriScoreCategorySurvivesSavingAndOlderSavedProductsStayUnknown() throws Exception {
        Product p = StarterCatalogue.load(RuntimeEnvironment.getApplication()).get(0)
            .withNutriScoreCategory(NutriScore.Category.CHEESE);
        var json = ProductJson.write(p);
        assertEquals("CHEESE", json.getString("nutriScoreCategory"));
        assertEquals("CHEESE", ProductJson.read(json).nutriScoreCategory());
        json.remove("nutriScoreCategory");
        Product older = ProductJson.read(json);
        assertEquals("", older.nutriScoreCategory());
        assertEquals(NutriScore.Status.CATEGORY_UNKNOWN, older.nutriScoreAssessment().status());
        // A grade sent by a server is never trusted; only the category and nutrition are read.
        json.put("nutriScoreCategory", "GENERAL").put("nutriScoreAssessment",
            new org.json.JSONObject().put("status", "COMPUTED").put("result", new org.json.JSONObject().put("grade", "a")));
        assertNotEquals(NutriScore.Status.COMPUTED, ProductJson.read(json).nutriScoreAssessment().status());
    }
    @Test public void languageAndSavedProductsSurviveRecreation() throws Exception {
        try (ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity a = controller.get(); View root = a.getWindow().getDecorView();
            click(root, "EN"); click(a.getWindow().getDecorView(), "Fictional demo samples"); click(a.getWindow().getDecorView(), "Plain oats");
            click(a.getWindow().getDecorView(), "Save product");
            controller.recreate();
            click(controller.get().getWindow().getDecorView(), "Saved");
            assertNotNull(find(controller.get().getWindow().getDecorView(), "Plain oats"));
            click(controller.get().getWindow().getDecorView(), "Plain oats");
            assertNotNull(find(controller.get().getWindow().getDecorView(), "Remove from saved"));
        }
    }
    @Test public void incompleteSampleShowsUnknownNotZero() {
        try (ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup()) {
            View root = controller.get().getWindow().getDecorView(); click(root, "EN");
            click(controller.get().getWindow().getDecorView(), "Fictional demo samples");
            click(controller.get().getWindow().getDecorView(), "Drink with incomplete data");
            root = controller.get().getWindow().getDecorView();
            assertNotNull(find(root, "Unknown")); assertNotNull(find(root, "No ingredients provided."));
            assertNotNull(find(root, "Nutri-Score unavailable"));
        }
    }
    @Test public void deviceHistoryDeduplicatesAndPersistsCompleteProduct() {
        ProductStore store = new ProductStore(RuntimeEnvironment.getApplication().getSharedPreferences("etiket", Context.MODE_PRIVATE));
        Product p = DemoCatalog.products().get(0); store.remember(p); store.remember(p); store.toggleSaved(p);
        ProductStore reloaded = new ProductStore(RuntimeEnvironment.getApplication().getSharedPreferences("etiket", Context.MODE_PRIVATE));
        assertEquals(1, reloaded.list("history").size()); assertEquals(p, reloaded.list("saved").get(0));
        reloaded.toggleSaved(p); assertTrue(reloaded.list("saved").isEmpty());
    }
    @Test public void endpointValidationAllowsLocalDevelopmentAndRequiresHttpsElsewhere() {
        assertEquals("http://10.0.2.2:8080", ApiClient.validateBase("http://10.0.2.2:8080/"));
        assertEquals("https://api.example.com", ApiClient.validateBase("https://api.example.com"));
        for (String value : new String[]{"http://api.example.com", "http://192.168.999.1", "https://user:pass@example.com", "file:///tmp", "https://example.com?x=1"}) {
            try { ApiClient.validateBase(value); fail(value); } catch (IllegalArgumentException expected) { }
        }
    }
    @Test public void renderHomeAndProductForInspection() throws Exception {
        try (ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity a = controller.get(); capture(a, "home-az.png");
            click(a.getWindow().getDecorView(), "EN"); capture(a, "home-en.png");
            click(a.getWindow().getDecorView(), "N1 ŞOR 400 Q QAYMAQLI"); capture(a, "product-en.png");
            click(a.getWindow().getDecorView(), "‹ Back");
            click(a.getWindow().getDecorView(), "7 DAYS MİDİ KRUASSAN 65 Q BİŞMİŞ SÜDLÜ"); capture(a, "missing-en.png");
        }
    }
    @Test public void bundledCatalogueAndSavedEvidenceMatchBackendSeed() {
        var products = StarterCatalogue.load(RuntimeEnvironment.getApplication());
        assertEquals(77, products.size());
        assertEquals(10, products.stream().filter(p -> !p.ingredients().isEmpty()).count());
        Product p = products.stream().filter(x -> x.barcode().equals("5201360553457")).findFirst().orElseThrow();
        assertTrue(p.ingredients().isEmpty()); assertTrue(p.evidence().externalCandidateAvailable());
        assertFalse(p.evidence().labelPhotoChecked());
        ProductStore store = new ProductStore(RuntimeEnvironment.getApplication().getSharedPreferences("etiket", Context.MODE_PRIVATE));
        store.toggleSaved(p); assertEquals(p, store.list("saved").get(0));
    }
    @Test public void realProductScreensDistinguishWebIngredientsFromMissing() {
        try (ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class).setup()) {
            click(c.get().getWindow().getDecorView(), "EN");
            click(c.get().getWindow().getDecorView(), "N1 ŞOR 400 Q QAYMAQLI");
            View root = c.get().getWindow().getDecorView();
            assertNotNull(find(root, "Not checked against package labels"));
            assertNotNull(find(root, "Web-sourced text • needs human review"));
            assertNotNull(find(root, "Open Bazarstore source"));
            click(root, "‹ Back"); click(c.get().getWindow().getDecorView(), "7 DAYS MİDİ KRUASSAN 65 Q BİŞMİŞ SÜDLÜ");
            root = c.get().getWindow().getDecorView();
            assertNotNull(find(root, "No ingredients provided."));
            assertNotNull(find(root, "An unreviewed foreign-source candidate exists. Package confirmation is still needed."));
        }
    }
    @Test public void catalogueSearchFindsExactBarcodeAndReportsNoMatches() {
        try (ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class).setup()) {
            click(c.get().getWindow().getDecorView(), "EN");
            click(c.get().getWindow().getDecorView(), "Catalogue");
            View root = c.get().getWindow().getDecorView();
            EditText search = firstEditText(root); assertNotNull(search);
            search.setText("5201360553457");
            assertNotNull(find(root, "7 DAYS MİDİ KRUASSAN 65 Q BİŞMİŞ SÜDLÜ"));
            assertNull(find(root, "N1 ŞOR 400 Q QAYMAQLI"));
            search.setText("no-match-987654321");
            assertNotNull(find(root, "No match in this test catalogue."));
        }
    }
    @Test public void manuallyEnteredCatalogueBarcodeWorksWithoutAnApi() {
        try (ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class).setup()) {
            click(c.get().getWindow().getDecorView(), "EN");
            click(c.get().getWindow().getDecorView(), "Enter barcode manually");
            Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
            AlertDialog dialog = (AlertDialog) ShadowAlertDialog.getLatestDialog();
            firstEditText(dialog.getWindow().getDecorView()).setText("4760177560085");
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
            assertNotNull(find(c.get().getWindow().getDecorView(), "inək südü, bitki yağı, maya, duz, qara çörək otu"));
        }
    }
    @Test public void savedCatalogueProductsOpenOfflineEvenWhenLiveModeIsEnabled() {
        var prefs = RuntimeEnvironment.getApplication().getSharedPreferences("etiket", Context.MODE_PRIVATE);
        Product p = StarterCatalogue.load(RuntimeEnvironment.getApplication()).stream()
            .filter(x -> x.barcode().equals("4760177560085")).findFirst().orElseThrow();
        new ProductStore(prefs).toggleSaved(p);
        prefs.edit().putBoolean("live", true).putString("base", "http://127.0.0.1:1").putBoolean("az", false).commit();
        try (ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class).setup()) {
            click(c.get().getWindow().getDecorView(), "Saved");
            click(c.get().getWindow().getDecorView(), p.name());
            assertNotNull(find(c.get().getWindow().getDecorView(), "Web-sourced text • needs human review"));
        }
    }
    @Test public void ingredientExplanationsAppearOfflineWithoutChangingReviewStatus() throws Exception {
        try (ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class).setup()) {
            click(c.get().getWindow().getDecorView(), "N1 ŞOR 400 Q QAYMAQLI");
            View root = c.get().getWindow().getDecorView();
            assertNotNull(find(root, "Tərkibin sadə izahı"));
            assertNotNull(find(root, "İzahı olan hissələr: 5 / 5"));
            assertNotNull(find(root, "İnək südü"));
            assertNotNull(find(root, "Qablaşdırma ilə yoxlanmayıb"));
            capture(c.get(), "ingredients-az.png");
            click(root, "Məhsulu yadda saxla");
            Product saved = new ProductStore(RuntimeEnvironment.getApplication().getSharedPreferences("etiket", Context.MODE_PRIVATE)).list("saved").get(0);
            assertEquals(5, saved.ingredientAnalysis().recognizedCount());
            assertFalse(saved.evidence().labelPhotoChecked());
        }
    }
    @Test public void missingIngredientsNeverProduceExplanations() {
        try (ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class).setup()) {
            click(c.get().getWindow().getDecorView(), "7 DAYS MİDİ KRUASSAN 65 Q BİŞMİŞ SÜDLÜ");
            View root = c.get().getWindow().getDecorView();
            assertNotNull(find(root, "Tərkib siyahısı yoxdur; izah hazırlamaq mümkün deyil."));
            assertNull(find(root, "İnək südü"));
        }
    }
    @Test public void partialDictionaryLeavesUnknownTextVisibleInEnglishUi() {
        try (ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class).setup()) {
            click(c.get().getWindow().getDecorView(), "EN");
            click(c.get().getWindow().getDecorView(), "Catalogue");
            click(c.get().getWindow().getDecorView(), "ERMI YOQURT İÇMƏLİ 290 Q MEŞƏ GİLƏMEYVƏ");
            View root = c.get().getWindow().getDecorView();
            assertNotNull(find(root, "Ingredient explanations (Azerbaijani)"));
            assertNotNull(find(root, "This entry has no dictionary explanation yet."));
            assertNotNull(find(root, "konsentrasiyalı yerkökü"));
        }
    }
    private static EditText firstEditText(View v) {
        if (v instanceof EditText e) return e;
        if (v instanceof ViewGroup group) for (int i = 0; i < group.getChildCount(); i++) {
            EditText result = firstEditText(group.getChildAt(i)); if (result != null) return result;
        }
        return null;
    }
    private static boolean visible(View v) {
        for (View view = v; view != null; view = view.getParent() instanceof View parent ? parent : null)
            if (view.getVisibility() != View.VISIBLE) return false;
        return true;
    }
    private static void english(MainActivity a) {
        if (find(a.getWindow().getDecorView(), "EN") != null) click(a.getWindow().getDecorView(), "EN");
    }
    private static TextView find(View v, String text) {
        if (v instanceof TextView t && t.getText().toString().equals(text)) return t;
        if (v instanceof ViewGroup group) for (int i = 0; i < group.getChildCount(); i++) {
            TextView result = find(group.getChildAt(i), text); if (result != null) return result;
        }
        return null;
    }
    private static void click(View root, String text) {
        TextView target = find(root, text); assertNotNull("Missing text: " + text, target);
        View clickable = target;
        while (!clickable.isClickable() && clickable.getParent() instanceof View) clickable = (View) clickable.getParent();
        assertTrue("Not clickable: " + text, clickable.performClick());
    }
    private static void capture(MainActivity a, String file) throws Exception {
        View view = a.getWindow().getDecorView();
        view.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(2400, View.MeasureSpec.EXACTLY));
        view.layout(0, 0, 1080, 2400);
        if (file.startsWith("ingredients-")) view = (View) find(view, "Tərkibin sadə izahı").getParent();
        Bitmap bitmap = Bitmap.createBitmap(view.getWidth(), view.getHeight(), Bitmap.Config.ARGB_8888); view.draw(new Canvas(bitmap));
        File dir = new File("build/qa"); dir.mkdirs();
        try (OutputStream out = new FileOutputStream(new File(dir, file))) { bitmap.compress(Bitmap.CompressFormat.PNG, 100, out); }
    }
}
