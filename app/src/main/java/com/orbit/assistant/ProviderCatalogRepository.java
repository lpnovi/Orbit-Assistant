package com.orbit.assistant;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Account-scoped provider catalog discovery with a bounded last-known-good offline cache.
 *
 * <p><b>OpenRouter (0.8.3.0-beta.6+).</b> OpenRouter's catalog is hundreds of models, so it is
 * filtered to chat models (text in, text out), drops OpenRouter's own routers except OpenRouter
 * Auto (Fusion, Free and the rest stay out), drops batch-only variants, and is cached as a file in
 * the no-backup directory rather than in preferences. Capabilities come only from OpenRouter's
 * structured fields: images from {@code architecture.input_modalities}, the window from
 * {@code context_length}, and strengths only from {@code reasoning.supported_efforts} on a model
 * whose {@code supported_parameters} include {@code reasoning}. Nothing is inferred from a name.
 * The account-filtered {@code /models/user} list is preferred; where a key may not read it, the
 * public {@code /models} list is used and availability is learned at request time instead.
 *
 * <p><b>ChatGPT.</b> The same sign-in Orbit already uses can read the model list OpenAI's own Codex
 * client reads. It is merged over Orbit's built-in models: reported facts win, a built-in model the
 * response omits stays (Auto, titles and existing chats use them, and only a request proves one
 * unavailable), and hidden service models are never offered. A failure here never touches the
 * session: it is reported, the last good list stays, and the chat path alone decides about sign-in.
 */
public final class ProviderCatalogRepository {
    private static final String FILE = "orbit_model_catalog_cache";
    private static final String ANTHROPIC_URL = "https://api.anthropic.com/v1/models?limit=1000";
    private static final String CHATGPT_URL = "https://chatgpt.com/backend-api/codex/models";
    /**
     * The catalog format Orbit reads, as the endpoint's required {@code client_version}: the Codex
     * release whose published schema {@link #parseChatGpt} was written against. The endpoint may
     * leave out models that need a newer one, so check it when adding models. Orbit still identifies
     * itself as Orbit in every header.
     */
    static final String CHATGPT_CATALOG_VERSION = "0.178.0";
    private static final String XAI_MODELS_URL = "https://api.x.ai/v1/models";
    private static final String XAI_URL = "https://api.x.ai/v1/language-models";
    static final String OPENROUTER_USER_MODELS_URL = "https://openrouter.ai/api/v1/models/user?limit=1000";
    static final String OPENROUTER_MODELS_URL = "https://openrouter.ai/api/v1/models";
    static final String OPENROUTER_KEY_URL = "https://openrouter.ai/api/v1/key";
    private static final String OPENROUTER_FILE = "openrouter_catalog_v1.json";
    private static final int MAX_MODELS = 80;
    /** Comfortably above OpenRouter's current chat catalog; anything beyond is dropped, not paged. */
    static final int MAX_OPENROUTER_MODELS = 800;
    private static final long STALE_MS = 24L * 60L * 60L * 1000L;
    /** After a failed automatic refresh, how long before another is tried in this process. */
    private static final long RETRY_MS = 60L * 60L * 1000L;
    private static final java.util.Map<String, Long> FAILED_AT = new java.util.HashMap<>();
    private static final ExecutorService EXEC = Executors.newSingleThreadExecutor();
    private static final Set<String> REFRESHING = new HashSet<>();
    /** The OpenRouter cache file's stamp when it was last parsed, so repeat loads cost nothing. */
    private static long openRouterLoadedStamp = -1L;

    public interface Callback { void onFinished(boolean changed, String error); }

    private ProviderCatalogRepository() {}

    /** Loads last-known-good metadata without network access. Safe to call repeatedly. */
    public static void loadCached(Context c) {
        List<AiModelSpec> chatGpt = readCache(c, Prefs.PROVIDER_CHATGPT);
        if (!chatGpt.isEmpty()) {
            // Cached by an older Orbit, the list may lack models this version added.
            addMissingBaseline(chatGpt);
            install(c, Prefs.PROVIDER_CHATGPT, chatGpt);
        }
        install(c, Prefs.PROVIDER_ANTHROPIC, readCache(c, Prefs.PROVIDER_ANTHROPIC));
        install(c, Prefs.PROVIDER_XAI, readCache(c, Prefs.PROVIDER_XAI));
        loadOpenRouterCache(c);
    }

    // ---- OpenRouter ------------------------------------------------------------------------------

    private static java.io.File openRouterFile(Context c) {
        return new java.io.File(c.getNoBackupFilesDir(), OPENROUTER_FILE);
    }

    /** Parses the cached OpenRouter catalog only when the file changed since the last parse. */
    private static synchronized void loadOpenRouterCache(Context c) {
        if (c == null) return;
        java.io.File file = openRouterFile(c);
        long stamp = file.exists() ? file.lastModified() ^ (file.length() << 20) : 0L;
        // Skipped only while the parsed list is still the one installed.
        if (stamp == openRouterLoadedStamp
                && (stamp == 0L || OrbitModelCatalog.hasDynamic(Prefs.PROVIDER_OPENROUTER))) return;
        openRouterLoadedStamp = stamp;
        if (stamp == 0L) return;
        try {
            JSONObject root = new JSONObject(readFile(file));
            install(c, Prefs.PROVIDER_OPENROUTER, decodeOpenRouter(root.optJSONArray("models")));
        } catch (Exception ignored) {}
    }

    private static synchronized void writeOpenRouterCache(Context c, List<AiModelSpec> models)
            throws Exception {
        JSONObject root = new JSONObject().put("savedAt", System.currentTimeMillis())
                .put("models", encode(models));
        java.io.File file = openRouterFile(c);
        java.io.File temp = new java.io.File(file.getParentFile(), OPENROUTER_FILE + ".tmp");
        try (java.io.FileOutputStream out = new java.io.FileOutputStream(temp)) {
            out.write(root.toString().getBytes(StandardCharsets.UTF_8));
        }
        if (!temp.renameTo(file)) {
            file.delete();
            if (!temp.renameTo(file)) throw new java.io.IOException("cache rename failed");
        }
        openRouterLoadedStamp = file.lastModified() ^ (file.length() << 20);
    }

    private static List<AiModelSpec> readOpenRouterCacheFile(Context c) {
        try {
            java.io.File file = openRouterFile(c);
            if (!file.exists()) return new ArrayList<>();
            return decodeOpenRouter(new JSONObject(readFile(file)).optJSONArray("models"));
        } catch (Exception e) {
            return new ArrayList<>();
        }
    }

    private static long openRouterSavedAt(Context c) {
        java.io.File file = openRouterFile(c);
        return file.exists() ? file.lastModified() : 0L;
    }

    private static String readFile(java.io.File file) throws Exception {
        try (java.io.FileInputStream in = new java.io.FileInputStream(file)) {
            return read(in);
        }
    }

    /** OpenRouter's catalog for this key: the account-filtered list when the key may read it. */
    private static List<AiModelSpec> fetchOpenRouter(String key) throws Exception {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(OPENROUTER_USER_MODELS_URL).openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(15_000);
            conn.setReadTimeout(30_000);
            conn.setRequestProperty("Accept", "application/json");
            conn.setRequestProperty("Authorization", "Bearer " + key);
            int code = conn.getResponseCode();
            if (code == 401) throw new CatalogException(OPENROUTER_REJECTED);
            if (code >= 200 && code < 300) {
                List<AiModelSpec> models = parseOpenRouter(read(conn.getInputStream()));
                if (!models.isEmpty()) return models;
            }
        } finally {
            if (conn != null) conn.disconnect();
        }
        // Not readable with this key, or empty: the public catalog, checked again at send time.
        return parseOpenRouter(get(OPENROUTER_MODELS_URL, "Accept", "application/json", false));
    }

    static final String OPENROUTER_REJECTED =
            "OpenRouter rejected the saved connection. It may have been revoked. Reconnect OpenRouter.";

    /**
     * Checks a saved key with {@code GET /api/v1/key}. Empty when it works; otherwise one short
     * sentence. Says nothing about credit balances: Orbit never shows or interprets them.
     */
    static String checkOpenRouterKey(String key) {
        if (key == null || key.trim().isEmpty()) return "OpenRouter is not connected.";
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(OPENROUTER_KEY_URL).openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(15_000);
            conn.setReadTimeout(30_000);
            conn.setRequestProperty("Accept", "application/json");
            conn.setRequestProperty("Authorization", "Bearer " + key.trim());
            int code = conn.getResponseCode();
            if (code >= 200 && code < 300) return "";
            if (code == 401 || code == 403) return OPENROUTER_REJECTED;
            if (code == 429) return "OpenRouter's rate limit was reached. Try again later.";
            return "OpenRouter could not check the connection right now. Try again shortly.";
        } catch (Exception e) {
            return "Could not reach OpenRouter. Check the connection and try again.";
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /** Checks the saved OpenRouter connection off the main thread. */
    public static void checkOpenRouterAsync(Context c, Callback callback) {
        Context app = c.getApplicationContext();
        EXEC.execute(() -> {
            String error = checkOpenRouterKey(SecureStore.loadOpenRouterKey(app));
            if (callback != null) callback.onFinished(false, error);
        });
    }

    /** OpenRouter's own routers. Only OpenRouter Auto is offered, as an explicit model. */
    private static final String OPENROUTER_NAMESPACE = "openrouter/";

    /**
     * The chat models in one OpenRouter catalog response, in picker order. Pure: tests feed it the
     * documented model object shape.
     */
    static List<AiModelSpec> parseOpenRouter(String raw) throws Exception {
        JSONArray data = new JSONObject(raw).optJSONArray("data");
        List<AiModelSpec> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        if (data == null) return out;
        long now = System.currentTimeMillis();
        for (int i = 0; i < data.length() && out.size() < MAX_OPENROUTER_MODELS; i++) {
            JSONObject item = data.optJSONObject(i);
            if (item == null) continue;
            String id = item.optString("id", "").trim();
            if (id.isEmpty() || id.indexOf('/') <= 0 || id.contains("|") || !seen.add(id)) continue;
            boolean router = OrbitModelCatalog.OPENROUTER_AUTO.equals(id);
            if (id.startsWith(OPENROUTER_NAMESPACE) && !router) continue;
            if (id.endsWith(":batch")) continue;
            JSONObject arch = item.optJSONObject("architecture");
            JSONArray input = arch == null ? null : arch.optJSONArray("input_modalities");
            JSONArray output = arch == null ? null : arch.optJSONArray("output_modalities");
            if (!contains(input, "text") || !contains(output, "text")) continue;
            // Orbit shows text answers. A model that also answers with images, audio or the like is
            // not a chat model here; OpenRouter Auto is the one exception, by design text-first.
            if (!router && (output == null || output.length() != 1)) continue;
            String author = id.substring(0, id.indexOf('/'));
            String name = openRouterName(item.optString("name", id), id);
            String family = openRouterFamily(item.optString("name", ""), author);
            boolean vision = contains(input, "image");
            int context = router ? 0 : nonNegative(item.optLong("context_length", 0L));
            List<AiStrength> efforts = new ArrayList<>();
            AiStrength def = null;
            JSONObject reasoning = item.optJSONObject("reasoning");
            if (!router && contains(item.optJSONArray("supported_parameters"), "reasoning")
                    && reasoning != null) {
                JSONArray values = reasoning.optJSONArray("supported_efforts");
                if (values != null) for (int j = 0; j < values.length(); j++) {
                    AiStrength strength = AiStrength.fromId(values.optString(j));
                    if (strength != null && !efforts.contains(strength)) efforts.add(strength);
                }
                Collections.sort(efforts);
                def = AiStrength.fromId(reasoning.optString("default_effort", ""));
                if (def != null && !efforts.contains(def)) def = null;
                if (def == null && !efforts.isEmpty()) def = efforts.contains(AiStrength.MEDIUM)
                        ? AiStrength.MEDIUM : efforts.get(0);
            }
            String availability = "active";
            String descriptor = router ? "OpenRouter picks a model for each request"
                    : family + " via OpenRouter";
            String expires = item.optString("expiration_date", "");
            if (!item.isNull("expiration_date") && expires.length() >= 10) {
                try {
                    long at = java.time.LocalDate.parse(expires.substring(0, 10))
                            .atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli();
                    availability = at <= now ? "unavailable" : "deprecated";
                    descriptor = family + " via OpenRouter · retiring " + expires.substring(0, 10);
                } catch (Exception ignored) {}
            }
            out.add(new AiModelSpec(id, router ? "OpenRouter Auto" : name,
                    router ? "OpenRouter" : family, Prefs.PROVIDER_OPENROUTER, descriptor, def, true,
                    context, vision, false, true, false, false, true, "dynamic_provider",
                    availability, efforts.toArray(new AiStrength[0])));
        }
        sortOpenRouter(out);
        return out;
    }

    /** "Anthropic: Claude Sonnet 5.5" is "Claude Sonnet 5.5"; a name without an author stays. */
    static String openRouterName(String name, String id) {
        String value = name == null ? "" : name.trim();
        int colon = value.indexOf(": ");
        if (colon > 0 && colon < 40) value = value.substring(colon + 2).trim();
        if (value.isEmpty()) value = id;
        return value.length() > 80 ? value.substring(0, 79).trim() + "…" : value;
    }

    /** "Anthropic" from "Anthropic: Claude Sonnet 5.5", else the slug's author. */
    static String openRouterFamily(String name, String author) {
        String value = name == null ? "" : name.trim();
        int colon = value.indexOf(": ");
        if (colon > 0 && colon < 40) return value.substring(0, colon).trim();
        return author == null || author.isEmpty() ? "OpenRouter" : author;
    }

    /**
     * Orbit Auto's curated routes, then OpenRouter Auto, then every other model by name. The first
     * entry is what choosing OpenRouter starts on, so it is a known, inexpensive model rather than a
     * router whose downstream model and cost vary per request.
     */
    private static void sortOpenRouter(List<AiModelSpec> models) {
        Collections.sort(models, Comparator
                .comparingInt((AiModelSpec m) -> openRouterPriority(m.id))
                .thenComparing(m -> m.displayName.toLowerCase(Locale.US))
                .thenComparing(m -> m.id));
    }

    private static int openRouterPriority(String id) {
        if (OrbitModelCatalog.OR_GPT_6_LUNA.equals(id)) return 0;
        if (OrbitModelCatalog.OR_GPT_6_1_SOL.equals(id)) return 1;
        if (OrbitModelCatalog.OR_CLAUDE_SONNET_5_5.equals(id)) return 2;
        if (OrbitModelCatalog.OR_CLAUDE_OPUS_5_5.equals(id)) return 3;
        if (OrbitModelCatalog.OPENROUTER_AUTO.equals(id)) return 4;
        return 20;
    }

    private static List<AiModelSpec> decodeOpenRouter(JSONArray data) {
        List<AiModelSpec> out = new ArrayList<>();
        if (data == null) return out;
        for (int i = 0; i < data.length() && out.size() < MAX_OPENROUTER_MODELS; i++) {
            JSONObject item = data.optJSONObject(i);
            if (item == null) continue;
            String id = item.optString("id", "").trim();
            if (id.isEmpty()) continue;
            List<AiStrength> strengths = new ArrayList<>();
            JSONArray s = item.optJSONArray("strengths");
            if (s != null) for (int j = 0; j < s.length(); j++) {
                AiStrength parsed = AiStrength.fromId(s.optString(j));
                if (parsed != null && !strengths.contains(parsed)) strengths.add(parsed);
            }
            Collections.sort(strengths);
            out.add(new AiModelSpec(id, item.optString("name", id), item.optString("family", ""),
                    Prefs.PROVIDER_OPENROUTER, item.optString("description", ""),
                    AiStrength.fromId(item.optString("default", "")), true,
                    nonNegative(item.optLong("context", 0L)), item.optBoolean("vision"), false,
                    true, false, false, true, "dynamic_provider",
                    item.optString("availability", "active"),
                    strengths.toArray(new AiStrength[0])));
        }
        return out;
    }

    public static void refreshAsync(Context c, String provider, Callback callback) {
        Context app = c.getApplicationContext();
        EXEC.execute(() -> {
            String error = "";
            boolean changed = false;
            try {
                List<AiModelSpec> models;
                if (Prefs.PROVIDER_CHATGPT.equals(provider)) {
                    models = parseChatGpt(fetchChatGpt(app));
                } else if (Prefs.PROVIDER_ANTHROPIC.equals(provider)) {
                    String key = SecureStore.loadAnthropicKey(app);
                    if (key.isEmpty()) throw new CatalogException("Add an Anthropic API key first.");
                    models = parseAnthropic(get(ANTHROPIC_URL, "x-api-key", key, true));
                } else if (Prefs.PROVIDER_XAI.equals(provider)) {
                    String key = SecureStore.loadXaiKey(app);
                    if (key.isEmpty()) throw new CatalogException("Add an xAI API key first.");
                    String catalog = get(XAI_URL, "Authorization", "Bearer " + key, false);
                    // Only the plain model list states context windows. Without it the models are
                    // still right; their window just falls back to what Orbit knows.
                    String windows = "";
                    try {
                        windows = get(XAI_MODELS_URL, "Authorization", "Bearer " + key, false);
                    } catch (Exception ignored) {}
                    models = parseXai(catalog, windows);
                } else if (Prefs.PROVIDER_OPENROUTER.equals(provider)) {
                    String key = SecureStore.loadOpenRouterKey(app);
                    if (key.isEmpty()) throw new CatalogException("Connect OpenRouter first.");
                    models = fetchOpenRouter(key);
                    if (models.isEmpty()) throw new CatalogException("The provider returned no compatible chat models.");
                    // Same rule as below: a model that disappeared stays as a historical entry.
                    retainMissing(models, readOpenRouterCacheFile(app), MAX_OPENROUTER_MODELS);
                    List<AiModelSpec> before = readOpenRouterCacheFile(app);
                    writeOpenRouterCache(app, models);
                    OrbitModelCatalog.installDynamic(provider, models);
                    changed = !encode(models).toString().equals(encode(before).toString());
                    if (callback != null) callback.onFinished(changed, "");
                    return;
                } else {
                    throw new CatalogException("This provider has no dynamic catalog.");
                }
                if (models.isEmpty()) throw new CatalogException("The provider returned no compatible chat models.");
                // A successful refresh may legitimately remove a model. Keep its last-known facts
                // as an unavailable historical entry so chats, Favorites, and Response Details
                // retain the exact model rather than silently changing to the new first item.
                retainMissing(models, readCache(app, provider), MAX_MODELS);
                String before = prefs(app).getString(provider, "");
                String encoded = encode(models).toString();
                prefs(app).edit().putString(provider, encoded).putLong(provider + "_at",
                        System.currentTimeMillis()).apply();
                OrbitModelCatalog.installDynamic(provider, models);
                changed = !encoded.equals(before);
            } catch (CatalogException e) {
                error = e.getMessage();
            } catch (Exception e) {
                error = "Could not refresh models. Check the connection and try again.";
            }
            if (callback != null) callback.onFinished(changed, error);
        });
    }

    /** Refreshes configured account catalogs in the background at most once per day. */
    public static void refreshIfStale(Context c, String provider, Callback callback) {
        boolean configured = Prefs.PROVIDER_CHATGPT.equals(provider) ? ChatGptAuth.isSignedIn(c)
                : Prefs.PROVIDER_ANTHROPIC.equals(provider)
                ? SecureStore.hasAnthropicKey(c)
                : Prefs.PROVIDER_XAI.equals(provider) ? SecureStore.hasXaiKey(c)
                : Prefs.PROVIDER_OPENROUTER.equals(provider) && SecureStore.hasOpenRouterKey(c);
        if (!configured) return;
        long refreshedAt = Prefs.PROVIDER_OPENROUTER.equals(provider)
                ? openRouterSavedAt(c) : prefs(c).getLong(provider + "_at", 0L);
        if (System.currentTimeMillis() - refreshedAt < STALE_MS) return;
        synchronized (REFRESHING) {
            Long failed = FAILED_AT.get(provider);
            if (failed != null && System.currentTimeMillis() - failed < RETRY_MS) return;
            if (!REFRESHING.add(provider)) return;
        }
        refreshAsync(c, provider, (changed, error) -> {
            synchronized (REFRESHING) {
                REFRESHING.remove(provider);
                if (error.isEmpty()) FAILED_AT.remove(provider);
                else FAILED_AT.put(provider, System.currentTimeMillis());
            }
            if (callback != null) callback.onFinished(changed, error);
        });
    }

    /** Makes the next use of this provider refresh its list. The models already known stay. */
    static void expire(Context c, String provider) {
        prefs(c).edit().remove(provider + "_at").apply();
        synchronized (REFRESHING) { FAILED_AT.remove(provider); }
    }

    /** Reads the account's ChatGPT model list with the existing session. Runs on {@link #EXEC}. */
    private static String fetchChatGpt(Context app) throws Exception {
        java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
        SecureStore.ChatGptTokens[] tokens = new SecureStore.ChatGptTokens[1];
        String[] failure = {""};
        ChatGptAuth.getValidTokens(app, null, new ChatGptAuth.TokenCallback() {
            @Override public void onSuccess(SecureStore.ChatGptTokens t) { tokens[0] = t; done.countDown(); }
            @Override public void onError(String message) { failure[0] = message; done.countDown(); }
        });
        if (!done.await(60, java.util.concurrent.TimeUnit.SECONDS)) {
            throw new CatalogException("ChatGPT did not answer in time. Try again later.");
        }
        if (tokens[0] == null) throw new CatalogException(failure[0]);
        HttpURLConnection conn = (HttpURLConnection) new URL(CHATGPT_URL + "?client_version="
                + CHATGPT_CATALOG_VERSION).openConnection();
        try {
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(15_000);
            conn.setReadTimeout(30_000);
            conn.setRequestProperty("Accept", "application/json");
            conn.setRequestProperty("Authorization", "Bearer " + tokens[0].accessToken);
            if (tokens[0].accountId != null && !tokens[0].accountId.isEmpty()) {
                conn.setRequestProperty("ChatGPT-Account-ID", tokens[0].accountId);
            }
            conn.setRequestProperty("Originator", "orbit-assistant");
            conn.setRequestProperty("User-Agent", "OrbitAssistant/" + BuildConfig.VERSION_NAME + " (Android)");
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                throw new CatalogException("ChatGPT could not refresh its model list.");
            }
            return read(conn.getInputStream());
        } finally {
            conn.disconnect();
        }
    }

    /**
     * The ChatGPT catalog: what the account's list reports, over Orbit's built-in models. GPT-6 Luna
     * stays first, because the first model is what choosing ChatGPT starts on; the rest follow the
     * order OpenAI reports. Empty when the response lists nothing usable, so it changes nothing.
     */
    static List<AiModelSpec> parseChatGpt(String raw) throws Exception {
        JSONArray data = new JSONObject(raw).optJSONArray("models");
        List<AiModelSpec> out = new ArrayList<>();
        if (data == null) return out;
        java.util.Map<String, Integer> order = new java.util.HashMap<>();
        for (int i = 0; i < data.length() && out.size() < MAX_MODELS; i++) {
            JSONObject item = data.optJSONObject(i);
            if (item == null) continue;
            String id = item.optString("slug", "").trim();
            if (!id.startsWith("gpt-") || order.containsKey(id)) continue;
            AiModelSpec known = null;
            for (AiModelSpec spec : OrbitModelCatalog.chatGptBaseline()) if (spec.id.equals(id)) known = spec;
            if (known == null && !"list".equals(item.optString("visibility"))) continue;
            // Omitted means text and images, by the published schema.
            JSONArray input = item.optJSONArray("input_modalities");
            if (input != null && !contains(input, "text")) continue;
            List<AiStrength> strengths = new ArrayList<>();
            JSONArray levels = item.optJSONArray("supported_reasoning_levels");
            if (levels != null) for (int j = 0; j < levels.length(); j++) {
                JSONObject level = levels.optJSONObject(j);
                // Levels that mean something other than thinking harder (Ultra runs several
                // agents) have no Orbit strength, so they are left out rather than renamed.
                AiStrength strength = AiStrength.fromId(level == null
                        ? levels.optString(j) : level.optString("effort"));
                if (strength != null && !strengths.contains(strength)) strengths.add(strength);
            }
            if (strengths.isEmpty() && known != null) strengths.addAll(known.strengths);
            Collections.sort(strengths);
            AiStrength def = known != null ? known.defaultStrength
                    : AiStrength.fromId(item.optString("default_reasoning_level"));
            if (!strengths.isEmpty() && !strengths.contains(def)) {
                def = strengths.contains(AiStrength.MEDIUM) ? AiStrength.MEDIUM : strengths.get(0);
            }
            int context = nonNegative(item.optLong("context_window", 0L));
            if (context == 0 && known != null) context = known.contextWindowTokens;
            String name = known != null ? known.displayName
                    : chatGptName(item.optString("display_name", id));
            String description = known != null ? known.descriptor
                    : item.isNull("description") ? "" : item.optString("description", "").trim();
            order.put(id, item.optInt("priority", Integer.MAX_VALUE));
            out.add(new AiModelSpec(id, name, known != null ? known.familyLabel : chatGptFamily(name),
                    Prefs.PROVIDER_CHATGPT, description, def, true, context,
                    input == null || contains(input, "image"), false, true, true, true, true,
                    "dynamic_provider", "active", strengths.toArray(new AiStrength[0])));
        }
        if (out.isEmpty()) return out;
        Collections.sort(out, Comparator.comparingInt((AiModelSpec m) ->
                OrbitModelCatalog.LUNA.equals(m.id) ? Integer.MIN_VALUE : order.get(m.id)));
        addMissingBaseline(out);
        return out;
    }

    /** Adds the built-in ChatGPT models a list lacks; GPT-6 Luna goes first, the others last. */
    private static void addMissingBaseline(List<AiModelSpec> models) {
        Set<String> present = new HashSet<>();
        for (AiModelSpec model : models) present.add(model.id);
        for (AiModelSpec known : OrbitModelCatalog.chatGptBaseline()) {
            if (present.contains(known.id)) continue;
            if (OrbitModelCatalog.LUNA.equals(known.id)) models.add(0, known);
            else models.add(known);
        }
    }

    /** "GPT-7 Sol" from the catalog's "GPT-7-Sol"; any other shape is left as reported. */
    private static String chatGptName(String reported) {
        return reported.trim().replaceFirst("^(GPT-[0-9.]+)-", "$1 ");
    }

    /** "GPT-6" for GPT-6 and its point releases, "GPT-5.5" for the GPT-5 generation. */
    private static String chatGptFamily(String name) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^GPT-(([0-9]+)[0-9.]*)").matcher(name);
        if (!m.find()) return "ChatGPT";
        return "GPT-" + ("5".equals(m.group(2)) ? m.group(1) : m.group(2));
    }

    static List<AiModelSpec> parseAnthropic(String raw) throws Exception {
        JSONArray data = new JSONObject(raw).optJSONArray("data");
        List<AiModelSpec> out = new ArrayList<>();
        if (data == null) return out;
        for (int i = 0; i < data.length() && out.size() < MAX_MODELS; i++) {
            JSONObject item = data.optJSONObject(i);
            if (item == null) continue;
            String id = item.optString("id", "").trim();
            if (!id.startsWith("claude-") || id.contains("embedding")) continue;
            String name = item.optString("display_name", id).trim();
            int context = nonNegative(item.optLong("max_input_tokens", 0L));
            JSONObject caps = item.optJSONObject("capabilities");
            boolean vision = supported(caps, "image_input");
            boolean pdf = supported(caps, "pdf_input");
            List<AiStrength> efforts = efforts(caps == null ? null : caps.optJSONObject("effort"));
            // Orbit sends a strength together with adaptive thinking, so a model reported without
            // it would refuse every request. Such a model answers at its own default instead.
            JSONObject thinking = caps == null ? null : caps.optJSONObject("thinking");
            JSONObject types = thinking == null ? null : thinking.optJSONObject("types");
            if (types != null && !supported(types, "adaptive")) efforts.clear();
            AiStrength def = defaultEffort(id, efforts);
            out.add(new AiModelSpec(id, name, family(name, "Claude"), Prefs.PROVIDER_ANTHROPIC,
                    "Available to this Anthropic API key", def, true, context,
                    vision, pdf, true, supported(caps, "tool_use"),
                    supported(caps, "web_search"), true, "dynamic_provider", "active",
                    nonNegative(item.optLong("max_tokens", 0L)), efforts.toArray(new AiStrength[0])));
        }
        sort(out, Prefs.PROVIDER_ANTHROPIC);
        return out;
    }

    static List<AiModelSpec> parseXai(String raw) throws Exception { return parseXai(raw, ""); }

    /** {@code windows} is xAI's plain model list, the one that states context lengths; may be empty. */
    static List<AiModelSpec> parseXai(String raw, String windows) throws Exception {
        java.util.Map<String, Integer> contexts = new java.util.HashMap<>();
        try {
            JSONArray listed = windows == null || windows.isEmpty() ? null
                    : new JSONObject(windows).optJSONArray("data");
            if (listed != null) for (int i = 0; i < listed.length(); i++) {
                JSONObject item = listed.optJSONObject(i);
                if (item != null) contexts.put(item.optString("id"),
                        nonNegative(item.optLong("context_length", 0L)));
            }
        } catch (org.json.JSONException ignored) {}
        JSONArray data = new JSONObject(raw).optJSONArray("models");
        List<AiModelSpec> out = new ArrayList<>();
        if (data == null) return out;
        for (int i = 0; i < data.length() && out.size() < MAX_MODELS; i++) {
            JSONObject item = data.optJSONObject(i);
            if (item == null) continue;
            String id = item.optString("id", "").trim();
            if (!id.toLowerCase(Locale.US).startsWith("grok-") || id.contains("image-generation")
                    || id.contains("imagine") || id.contains("embedding")
                    // There "reasoning effort" sets how many agents run, not how hard one thinks.
                    || id.contains("multi-agent")) continue;
            JSONArray input = item.optJSONArray("input_modalities");
            JSONArray output = item.optJSONArray("output_modalities");
            if (!contains(input, "text") || !contains(output, "text")) continue;
            boolean vision = contains(input, "image");
            int context = nonNegative(item.optLong("context_length", 0L));
            if (context == 0 && contexts.containsKey(id)) context = contexts.get(id);
            if (context == 0) context = OrbitModelCatalog.xaiBaselineContext(id);
            JSONObject caps = item.optJSONObject("capabilities");
            List<AiStrength> efforts = new ArrayList<>();
            JSONArray values = caps == null ? null : caps.optJSONArray("reasoning_effort");
            if (values != null) for (int j = 0; j < values.length(); j++) {
                AiStrength strength = AiStrength.fromId(values.optString(j));
                if (strength != null && !efforts.contains(strength)) efforts.add(strength);
            }
            Collections.sort(efforts);
            AiStrength def = AiStrength.fromId(caps == null ? "" : caps.optString("default_reasoning_effort"));
            if (def == null && !efforts.isEmpty()) def = efforts.contains(AiStrength.HIGH)
                    ? AiStrength.HIGH : efforts.get(0);
            boolean tools = supported(caps, "tool_calling") || supported(caps, "tools");
            boolean web = supported(caps, "web_search") || supported(caps, "search");
            out.add(new AiModelSpec(id, displayXai(id), family(displayXai(id), "Grok"),
                    Prefs.PROVIDER_XAI, "Available to this xAI API key", def, true, context,
                    vision, false, true, tools, web, true, "dynamic_provider", "active",
                    efforts.toArray(new AiStrength[0])));
        }
        sort(out, Prefs.PROVIDER_XAI);
        return out;
    }

    private static String get(String endpoint, String authHeader, String authValue,
                              boolean anthropic) throws Exception {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(endpoint).openConnection();
            conn.setConnectTimeout(15_000);
            conn.setReadTimeout(30_000);
            conn.setRequestProperty("Accept", "application/json");
            conn.setRequestProperty(authHeader, authValue);
            if (anthropic) conn.setRequestProperty("anthropic-version", "2023-06-01");
            int code = conn.getResponseCode();
            String body = read(code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream());
            if (code == 401 || code == 403) throw new CatalogException("The saved API key was rejected.");
            if (code == 429) throw new CatalogException("The provider rate limit was reached. Try again later.");
            if (code < 200 || code >= 300) throw new CatalogException("The provider could not refresh its model list.");
            return body;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static JSONArray encode(List<AiModelSpec> models) throws Exception {
        JSONArray out = new JSONArray();
        for (AiModelSpec m : models) {
            JSONArray strengths = new JSONArray();
            for (AiStrength s : m.strengths) strengths.put(s.id);
            out.put(new JSONObject().put("id", m.id).put("name", m.displayName)
                    .put("family", m.familyLabel).put("description", m.descriptor)
                    .put("context", m.contextWindowTokens).put("vision", m.vision)
                    .put("nativeFiles", m.nativeFiles).put("tools", m.tools)
                    .put("web", m.webSearch).put("availability", m.availability)
                    .put("strengths", strengths).put("maxOutput", m.maxOutputTokens)
                    .put("default", m.defaultStrength == null ? "" : m.defaultStrength.id));
        }
        return out;
    }

    private static List<AiModelSpec> readCache(Context c, String provider) {
        List<AiModelSpec> out = new ArrayList<>();
        try {
            JSONArray data = new JSONArray(prefs(c).getString(provider, "[]"));
            for (int i = 0; i < data.length() && out.size() < MAX_MODELS; i++) {
                JSONObject item = data.optJSONObject(i);
                if (item == null) continue;
                String id = item.optString("id", "").trim();
                if (id.isEmpty()) continue;
                List<AiStrength> strengths = new ArrayList<>();
                JSONArray s = item.optJSONArray("strengths");
                if (s != null) for (int j = 0; j < s.length(); j++) {
                    AiStrength parsed = AiStrength.fromId(s.optString(j));
                    if (parsed != null && !strengths.contains(parsed)) strengths.add(parsed);
                }
                Collections.sort(strengths);
                AiStrength def = AiStrength.fromId(item.optString("default", ""));
                out.add(new AiModelSpec(id, item.optString("name", id),
                        item.optString("family", ""), provider,
                        item.optString("description", "Previously available"), def, true,
                        nonNegative(item.optLong("context", 0L)), item.optBoolean("vision"),
                        item.optBoolean("nativeFiles"), true, item.optBoolean("tools"),
                        item.optBoolean("web"), true, "dynamic_provider",
                        item.optString("availability", "active"),
                        nonNegative(item.optLong("maxOutput", 0L)),
                        strengths.toArray(new AiStrength[0])));
            }
        } catch (Exception ignored) {}
        return out;
    }

    private static void install(Context c, String provider, List<AiModelSpec> models) {
        if (!models.isEmpty()) OrbitModelCatalog.installDynamic(provider, models);
    }

    private static void retainMissing(List<AiModelSpec> fresh, List<AiModelSpec> previous, int max) {
        Set<String> present = new HashSet<>();
        for (AiModelSpec current : fresh) present.add(current.id);
        for (AiModelSpec old : previous) {
            if (present.contains(old.id) || fresh.size() >= max) continue;
            fresh.add(new AiModelSpec(old.id, old.displayName, old.familyLabel, old.providerId,
                    "No longer reported by this provider", old.defaultStrength, true,
                    old.contextWindowTokens, old.vision, old.nativeFiles, old.extractedDocuments,
                    old.tools, old.webSearch, old.streaming, old.metadataSource, "unavailable",
                    old.maxOutputTokens,
                    old.strengths.toArray(new AiStrength[0])));
        }
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    private static boolean supported(JSONObject caps, String name) {
        if (caps == null) return false;
        Object raw = caps.opt(name);
        if (raw instanceof Boolean) return (Boolean) raw;
        JSONObject value = raw instanceof JSONObject ? (JSONObject) raw : null;
        return value != null && value.optBoolean("supported", false);
    }

    private static List<AiStrength> efforts(JSONObject effort) {
        List<AiStrength> out = new ArrayList<>();
        if (effort == null || !effort.optBoolean("supported", false)) return out;
        for (AiStrength strength : new AiStrength[]{AiStrength.LOW, AiStrength.MEDIUM,
                AiStrength.HIGH, AiStrength.XHIGH, AiStrength.MAX}) {
            JSONObject value = effort.optJSONObject(strength.id);
            if (value != null && value.optBoolean("supported", false)) out.add(strength);
        }
        return out;
    }

    private static AiStrength defaultEffort(String id, List<AiStrength> values) {
        if (values.isEmpty()) return null;
        if ((id.contains("opus") || id.contains("haiku")) && values.contains(AiStrength.MEDIUM)) return AiStrength.MEDIUM;
        if (values.contains(AiStrength.HIGH)) return AiStrength.HIGH;
        return values.get(0);
    }

    private static boolean contains(JSONArray array, String value) {
        if (array == null) return false;
        for (int i = 0; i < array.length(); i++) if (value.equals(array.optString(i))) return true;
        return false;
    }

    private static String family(String name, String fallback) {
        String[] parts = name == null ? new String[0] : name.trim().split("\\s+");
        return parts.length >= 3 ? parts[0] + " " + parts[parts.length - 1] : fallback;
    }

    private static String displayXai(String id) {
        String[] parts = id.replace('-', ' ').trim().split("\\s+");
        StringBuilder out = new StringBuilder();
        for (String part : parts) {
            if (part.isEmpty() || "latest".equals(part)) continue;
            if (out.length() > 0) out.append(' ');
            out.append(Character.toUpperCase(part.charAt(0))).append(part.substring(1));
        }
        return out.length() == 0 ? id : out.toString();
    }

    private static void sort(List<AiModelSpec> models, String provider) {
        Comparator<AiModelSpec> comparator = Comparator
                .comparingInt((AiModelSpec m) -> priority(provider, m.id))
                .thenComparing(m -> m.displayName.toLowerCase(Locale.US));
        Collections.sort(models, comparator);
    }

    private static int priority(String provider, String id) {
        if (Prefs.PROVIDER_XAI.equals(provider) && OrbitModelCatalog.GROK_4_7.equals(id)) return 0;
        if (Prefs.PROVIDER_ANTHROPIC.equals(provider)) {
            if (OrbitModelCatalog.CLAUDE_OPUS_5_5.equals(id)) return 0;
            if (OrbitModelCatalog.CLAUDE_SONNET_5_5.equals(id)) return 1;
            if (OrbitModelCatalog.CLAUDE_FABLE_5_2.equals(id)) return 2;
            if (OrbitModelCatalog.CLAUDE_HAIKU_5_5.equals(id)) return 3;
            if (OrbitModelCatalog.CLAUDE_FABLE_5_1.equals(id)) return 4;
            if (id.startsWith("claude-haiku-4-5")) return 5;
        }
        return 20;
    }

    private static int nonNegative(long value) {
        return value <= 0L || value > Integer.MAX_VALUE ? 0 : (int) value;
    }

    private static String read(InputStream input) throws Exception {
        if (input == null) return "";
        StringBuilder out = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(input,
                StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null && out.length() < 2_000_000) out.append(line);
        }
        return out.toString();
    }

    private static final class CatalogException extends Exception {
        CatalogException(String message) { super(message); }
    }
}
