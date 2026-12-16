package com.orbit.assistant;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** ChatGPT model discovery: reported facts win, and nothing a chat or Auto uses is ever lost. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = {29, 35})
public final class ChatGptCatalogTest {
    private Context context;

    @Before public void setUp() { context = RuntimeEnvironment.getApplication(); }

    @After public void resetCatalogs() { OrbitModelCatalog.clearDynamicForTest(); }

    private static String model(String slug, String name, String visibility, int priority,
                                int context, String def, String... efforts) {
        StringBuilder levels = new StringBuilder();
        for (String e : efforts) levels.append(levels.length() == 0 ? "" : ",")
                .append("{\"effort\":\"").append(e).append("\",\"description\":\"\"}");
        return "{\"slug\":\"" + slug + "\",\"display_name\":\"" + name + "\",\"description\":null,"
                + "\"visibility\":\"" + visibility + "\",\"priority\":" + priority
                + ",\"context_window\":" + context + ",\"default_reasoning_level\":\"" + def
                + "\",\"supported_reasoning_levels\":[" + levels + "]}";
    }

    private static List<AiModelSpec> parse(String... models) throws Exception {
        return ProviderCatalogRepository.parseChatGpt("{\"models\":[" + String.join(",", models) + "]}");
    }

    private static AiModelSpec find(List<AiModelSpec> models, String id) {
        for (AiModelSpec m : models) if (m.id.equals(id)) return m;
        return null;
    }

    private static final String LUNA = model("gpt-6-luna", "GPT-6-Luna", "list", 8, 300000,
            "medium", "low", "medium", "high");
    private static final String NEW = model("gpt-7-sol", "GPT-7-Sol", "list", 1, 900000,
            "low", "low", "medium", "high", "xhigh", "max", "ultra", "persistent");

    @Test public void aNewModelIsOfferedWithOnlyWhatTheCatalogReports() throws Exception {
        AiModelSpec sol = find(parse(LUNA, NEW), "gpt-7-sol");
        assertNotNull(sol);
        assertEquals("GPT-7 Sol", sol.displayName);
        assertEquals("GPT-7", sol.familyLabel);
        assertEquals("", sol.descriptor);
        assertEquals(900_000, sol.contextWindowTokens);
        assertEquals(AiStrength.LOW, sol.defaultStrength);
        assertEquals("levels Orbit has no strength for are not renamed into one it has",
                Arrays.asList(AiStrength.LOW, AiStrength.MEDIUM, AiStrength.HIGH, AiStrength.XHIGH,
                        AiStrength.MAX), sol.strengths);
        assertEquals("dynamic_provider", sol.metadataSource);
    }

    @Test public void reportedFactsReplaceBuiltInOnesButNamesAndDefaultsStay() throws Exception {
        AiModelSpec luna = find(parse(LUNA), "gpt-6-luna");
        assertEquals("GPT-6 Luna", luna.displayName);
        assertEquals(300_000, luna.contextWindowTokens);
        assertEquals(Arrays.asList(AiStrength.LOW, AiStrength.MEDIUM, AiStrength.HIGH), luna.strengths);
        assertEquals(AiStrength.MEDIUM, luna.defaultStrength);
    }

    @Test public void lunaStaysFirstAndNoBuiltInModelIsLost() throws Exception {
        List<AiModelSpec> models = parse(NEW, LUNA);
        assertEquals("gpt-6-luna", models.get(0).id);
        assertEquals("gpt-7-sol", models.get(1).id);
        for (AiModelSpec known : OrbitModelCatalog.chatGptBaseline()) {
            AiModelSpec kept = find(models, known.id);
            assertNotNull(known.id, kept);
            assertEquals("Auto only considers active models", "active", kept.availability);
        }
        assertEquals("gpt-6-luna", parse(NEW).get(0).id);
    }

    @Test public void hiddenServiceModelsAndOtherEntriesAreNotOffered() throws Exception {
        List<AiModelSpec> models = parse(LUNA,
                model("gpt-daybreak-blue-latest", "Daybreak Blue", "hide", 2, 1, "low", "low"),
                model("codex-auto-review", "Codex Auto Review", "list", 3, 1, "low", "low"));
        assertNull(find(models, "gpt-daybreak-blue-latest"));
        assertNull(find(models, "codex-auto-review"));
        assertNotNull("a built-in model stays even when the list hides it", find(parse(
                model("gpt-5.6-luna", "GPT-5.6-Luna", "hide", 2, 272000, "low", "low")), "gpt-5.6-luna"));
    }

    @Test public void anEmptyOrUnrelatedResponseChangesNothing() throws Exception {
        assertTrue(parse().isEmpty());
        assertTrue(ProviderCatalogRepository.parseChatGpt("{}").isEmpty());
        OrbitModelCatalog.installDynamic(Prefs.PROVIDER_CHATGPT, parse());
        assertFalse(OrbitModelCatalog.hasDynamic(Prefs.PROVIDER_CHATGPT));
    }

    @Test public void theCachedListSurvivesARestartAndGainsModelsAnUpdateAdded() throws Exception {
        context.getSharedPreferences("orbit_model_catalog_cache", Context.MODE_PRIVATE).edit()
                .putString(Prefs.PROVIDER_CHATGPT, "[{\"id\":\"gpt-7-sol\",\"name\":\"GPT-7 Sol\","
                        + "\"context\":900000,\"vision\":true,\"tools\":true,\"web\":true,"
                        + "\"strengths\":[\"low\",\"high\"],\"default\":\"low\"}]").commit();
        ProviderCatalogRepository.loadCached(context);
        AiModelSpec sol = OrbitModelCatalog.spec(Prefs.PROVIDER_CHATGPT, "gpt-7-sol");
        assertEquals(900_000, sol.contextWindowTokens);
        assertEquals(Arrays.asList(AiStrength.LOW, AiStrength.HIGH), sol.strengths);
        assertEquals("gpt-6-luna", OrbitModelCatalog.defaultModel(Prefs.PROVIDER_CHATGPT).id);
        assertNotNull(OrbitModelCatalog.spec(Prefs.PROVIDER_CHATGPT, OrbitModelCatalog.GPT_6_3_ASTRA));
    }

    @Test public void aDiscoveredModelIsNeverSilentlyReplacedWhenTheListIsMissing() {
        AiSelection chosen = AiSelection.of(Prefs.PROVIDER_CHATGPT, "gpt-7-sol", AiStrength.HIGH);
        assertEquals(chosen, AiSelections.resolve(chosen));
        AiSelection junk = AiSelections.resolve(
                AiSelection.of(Prefs.PROVIDER_CHATGPT, "claude-opus-5-5", AiStrength.HIGH));
        assertEquals("another provider's id is still corrected", OrbitModelCatalog.LUNA, junk.model);
    }

    @Test public void existingChoicesKeepTheirExactModelAndStrength() throws Exception {
        List<AiSelection> saved = new ArrayList<>();
        for (String id : new String[]{"gpt-6-luna", "gpt-6.1-sol", "gpt-6-astra", "gpt-5.6-luna",
                "gpt-5.6-terra", "gpt-5.6-sol"}) {
            for (AiStrength s : new AiStrength[]{AiStrength.LOW, AiStrength.HIGH, AiStrength.MAX}) {
                saved.add(AiSelection.of(Prefs.PROVIDER_CHATGPT, id, s));
            }
        }
        for (AiSelection s : saved) assertEquals(s, AiSelections.resolve(s));
        OrbitModelCatalog.installDynamic(Prefs.PROVIDER_CHATGPT, parse(NEW));
        for (AiSelection s : saved) assertEquals(s, AiSelections.resolve(s));
    }
}
