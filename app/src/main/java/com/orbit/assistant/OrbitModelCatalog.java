package com.orbit.assistant;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * The models Orbit will send a request to, and what is true about each of them.
 *
 * <p>Since 0.8.3.0 the user picks a provider, a model and a strength directly, so this is the
 * authority every picker and every request builder consults. Capability facts (which strengths a
 * model accepts, whether its availability depends on the account) are data here rather than
 * {@code if (astra)} checks in screens.
 *
 * <p>Current ChatGPT facts, checked on 2026-12-15 against the model catalog OpenAI ships in its
 * open-source Codex client, which uses the same ChatGPT sign-in endpoint Orbit does: windows are
 * 272,000 or 500,000 tokens (the 1,050,000 figure belongs to the metered API, which only the relay
 * uses), and every model accepts low through max. None is not offered on that endpoint. The
 * account's live catalog, when Orbit has one, replaces these facts.
 *
 * <p>Nothing here claims to know what an account is entitled to. Orbit finds out by making the
 * request; {@link #looksUnavailable} turns that answer into something truthful and is deliberately
 * narrow, so an ordinary network failure is never reported as "your account cannot do this".
 */
public final class OrbitModelCatalog {

    // ---- model ids (sent to the backend: never renamed) ----------------------------------------

    public static final String LUNA = "gpt-6-luna";
    public static final String SOL = "gpt-6.1-sol";
    public static final String ASTRA = "gpt-6-astra";
    public static final String GPT_6_3_ASTRA = "gpt-6.3-astra";
    public static final String GPT_6_2_SOL = "gpt-6.2-sol";
    public static final String GPT_6_2_ASTRA = "gpt-6.2-astra";
    public static final String GPT_6_1_TERRA = "gpt-6.1-terra";
    public static final String GPT_5_6_LUNA = "gpt-5.6-luna";
    public static final String GPT_5_6_TERRA = "gpt-5.6-terra";
    public static final String GPT_5_6_SOL = "gpt-5.6-sol";
    public static final String CLAUDE_FABLE_5_2 = "claude-fable-5-2";
    public static final String CLAUDE_FABLE_5_1 = "claude-fable-5-1";
    public static final String CLAUDE_OPUS_5_5 = "claude-opus-5-5";
    public static final String CLAUDE_SONNET_5_5 = "claude-sonnet-5-5";
    public static final String CLAUDE_HAIKU_5_5 = "claude-haiku-5-5";
    public static final String CLAUDE_HAIKU_4_5 = "claude-haiku-4-5-20251001";
    public static final String GROK_4_7 = "grok-4.7";
    /** OpenRouter's own router (0.8.3.0-beta.6+): an explicit OpenRouter model, never Orbit Auto. */
    public static final String OPENROUTER_AUTO = "openrouter/auto";
    /** Exact OpenRouter slugs Orbit Auto may use once OpenRouter is enabled for it. */
    public static final String OR_GPT_6_LUNA = "openai/gpt-6-luna";
    public static final String OR_GPT_6_1_SOL = "openai/gpt-6.1-sol";
    public static final String OR_CLAUDE_SONNET_5_5 = "anthropic/claude-sonnet-5.5";
    public static final String OR_CLAUDE_OPUS_5_5 = "anthropic/claude-opus-5.5";
    /** Orbit Local's one on-device chat model. Never sent anywhere. */
    public static final String ORBIT_LOCAL = "orbit-local";

    /** The metered OpenAI API's window: the relay and OpenRouter, never ChatGPT sign-in. */
    public static final int OPENAI_CONTEXT_WINDOW = 1_050_000;
    /** What ChatGPT sign-in gives most models, and the two larger-window tiers. */
    public static final int CHATGPT_CONTEXT_WINDOW = 272_000;
    public static final int CHATGPT_LARGE_CONTEXT_WINDOW = 500_000;

    private static final AiStrength[] LUNA_STRENGTHS = {AiStrength.NONE, AiStrength.LOW,
            AiStrength.MEDIUM, AiStrength.HIGH, AiStrength.XHIGH, AiStrength.MAX};
    private static final AiStrength[] NO_NONE_STRENGTHS = {AiStrength.LOW, AiStrength.MEDIUM,
            AiStrength.HIGH, AiStrength.XHIGH, AiStrength.MAX};
    private static final AiStrength[] XAI_STRENGTHS = {AiStrength.LOW, AiStrength.MEDIUM,
            AiStrength.HIGH, AiStrength.XHIGH};

    private static final List<AiModelSpec> CHATGPT = Collections.unmodifiableList(Arrays.asList(
            fixedCloud(LUNA, "GPT-6 Luna", "GPT-6", Prefs.PROVIDER_CHATGPT,
                    "Quick everyday answers", AiStrength.MEDIUM, CHATGPT_CONTEXT_WINDOW,
                    true, false, true, true, NO_NONE_STRENGTHS),
            cloud(GPT_6_3_ASTRA, "GPT-6.3 Astra", "GPT-6", Prefs.PROVIDER_CHATGPT,
                    "Most capable; access varies by account", AiStrength.LOW, CHATGPT_CONTEXT_WINDOW,
                    true, false, true, true, NO_NONE_STRENGTHS),
            cloud(GPT_6_2_SOL, "GPT-6.2 Sol", "GPT-6", Prefs.PROVIDER_CHATGPT,
                    "Everyday work and coding", AiStrength.LOW, CHATGPT_LARGE_CONTEXT_WINDOW,
                    true, false, true, true, NO_NONE_STRENGTHS),
            cloud(GPT_6_2_ASTRA, "GPT-6.2 Astra", "GPT-6", Prefs.PROVIDER_CHATGPT,
                    "Complex professional work; access varies by account", AiStrength.LOW, CHATGPT_CONTEXT_WINDOW,
                    true, false, true, true, NO_NONE_STRENGTHS),
            cloud(GPT_6_1_TERRA, "GPT-6.1 Terra", "GPT-6", Prefs.PROVIDER_CHATGPT,
                    "Efficient, strong at understanding images", AiStrength.LOW, CHATGPT_LARGE_CONTEXT_WINDOW,
                    true, false, true, true, NO_NONE_STRENGTHS),
            fixedCloud(SOL, "GPT-6.1 Sol", "GPT-6", Prefs.PROVIDER_CHATGPT,
                    "Complex work and coding", AiStrength.MEDIUM, CHATGPT_LARGE_CONTEXT_WINDOW,
                    true, false, true, true, NO_NONE_STRENGTHS),
            cloud(ASTRA, "GPT-6 Astra", "GPT-6", Prefs.PROVIDER_CHATGPT,
                    "Deep reasoning; access varies by account", AiStrength.MEDIUM, CHATGPT_CONTEXT_WINDOW,
                    true, false, true, true, NO_NONE_STRENGTHS),
            fixedCloud(GPT_5_6_LUNA, "GPT-5.6 Luna", "GPT-5.6", Prefs.PROVIDER_CHATGPT,
                    "Efficient everyday work", AiStrength.MEDIUM, CHATGPT_CONTEXT_WINDOW,
                    true, false, true, true, NO_NONE_STRENGTHS),
            fixedCloud(GPT_5_6_TERRA, "GPT-5.6 Terra", "GPT-5.6", Prefs.PROVIDER_CHATGPT,
                    "Balanced intelligence and cost", AiStrength.MEDIUM, CHATGPT_CONTEXT_WINDOW,
                    true, false, true, true, NO_NONE_STRENGTHS),
            fixedCloud(GPT_5_6_SOL, "GPT-5.6 Sol", "GPT-5.6", Prefs.PROVIDER_CHATGPT,
                    "Complex professional work", AiStrength.MEDIUM, CHATGPT_CONTEXT_WINDOW,
                    true, false, true, true, NO_NONE_STRENGTHS)));

    /**
     * The relay forwards to the OpenAI API with the operator's own key, so it offers the models the
     * bundled relay server allows. Astra is absent: the relay path has not been validated against
     * it, and a picker entry that only produces a backend error is worse than none.
     */
    private static final List<AiModelSpec> RELAY = Collections.unmodifiableList(Arrays.asList(
            new AiModelSpec(LUNA, "GPT-6 Luna", "GPT-6", Prefs.PROVIDER_RELAY,
                    "Quick everyday answers", AiStrength.MEDIUM, false, OPENAI_CONTEXT_WINDOW,
                    true, false, true, true, false, false, "static_official", "active",
                    LUNA_STRENGTHS),
            new AiModelSpec(SOL, "GPT-6.1 Sol", "GPT-6", Prefs.PROVIDER_RELAY,
                    "Complex work and coding", AiStrength.MEDIUM, false, OPENAI_CONTEXT_WINDOW,
                    true, false, true, true, false, false, "static_official", "active",
                    NO_NONE_STRENGTHS)));

    /** Orbit Local has one model and no reasoning parameter, so it exposes no strengths. */
    private static final List<AiModelSpec> LOCAL = Collections.singletonList(
            new AiModelSpec(ORBIT_LOCAL, "Orbit Local", "Orbit Local", Prefs.PROVIDER_LOCAL,
                    "Private, on this phone", null, false, 0));

    /** Trusted offline baseline, verified against Anthropic's model overview on 2026-12-15. */
    private static final List<AiModelSpec> ANTHROPIC = Collections.unmodifiableList(Arrays.asList(
            claude(CLAUDE_OPUS_5_5, "Claude Opus 5.5", "Claude 5",
                    "Long-running knowledge and coding work", AiStrength.MEDIUM, 1_000_000, 128_000, NO_NONE_STRENGTHS),
            claude(CLAUDE_SONNET_5_5, "Claude Sonnet 5.5", "Claude 5",
                    "Fast, capable general work", AiStrength.HIGH, 1_000_000, 128_000, NO_NONE_STRENGTHS),
            claude(CLAUDE_FABLE_5_2, "Claude Fable 5.2", "Claude 5",
                    "Demanding reasoning and long tasks", AiStrength.HIGH, 1_000_000, 128_000, NO_NONE_STRENGTHS),
            claude(CLAUDE_HAIKU_5_5, "Claude Haiku 5.5", "Claude 5",
                    "Fast everyday answers", AiStrength.MEDIUM, 1_000_000, 128_000, NO_NONE_STRENGTHS),
            claude(CLAUDE_FABLE_5_1, "Claude Fable 5.1", "Claude 5",
                    "Previous Fable", AiStrength.HIGH, 1_000_000, 128_000, NO_NONE_STRENGTHS),
            claude(CLAUDE_HAIKU_4_5, "Claude Haiku 4.5", "Claude 4.5",
                    "Previous Haiku", null, 200_000, 64_000)));

    /** Trusted fallback while xAI's account-scoped language-model catalog is unavailable. */
    private static final List<AiModelSpec> XAI = Collections.singletonList(
            cloud(GROK_4_7, "Grok 4.7", "Grok 4", Prefs.PROVIDER_XAI,
                    "Current xAI chat model", AiStrength.HIGH, 500_000,
                    true, false, true, true, XAI_STRENGTHS));

    /**
     * Trusted offline OpenRouter baseline (0.8.3.0-beta.6+), checked against OpenRouter's public
     * model catalog on 2026-10-02: Orbit Auto's curated OpenRouter routes and OpenRouter Auto, so
     * OpenRouter is usable before its first catalog refresh. The live catalog replaces it. The
     * first entry is what choosing OpenRouter starts on, so it is a known model, not the router.
     *
     * <p>OpenRouter Auto's downstream model varies per request, so it has no fixed context window
     * and no strength control: neither its 2M routing figure nor any one model's efforts would be
     * true of every answer it gives.
     */
    private static final List<AiModelSpec> OPENROUTER = Collections.unmodifiableList(Arrays.asList(
            openRouter(OR_GPT_6_LUNA, "GPT-6 Luna", "OpenAI", "OpenAI via OpenRouter",
                    AiStrength.MEDIUM, OPENAI_CONTEXT_WINDOW, true, LUNA_STRENGTHS),
            openRouter(OR_GPT_6_1_SOL, "GPT-6.1 Sol", "OpenAI", "OpenAI via OpenRouter",
                    AiStrength.MEDIUM, OPENAI_CONTEXT_WINDOW, true, NO_NONE_STRENGTHS),
            openRouter(OR_CLAUDE_SONNET_5_5, "Claude Sonnet 5.5", "Anthropic",
                    "Anthropic via OpenRouter", AiStrength.HIGH, 1_000_000, true,
                    NO_NONE_STRENGTHS),
            openRouter(OR_CLAUDE_OPUS_5_5, "Claude Opus 5.5", "Anthropic",
                    "Anthropic via OpenRouter", AiStrength.HIGH, 1_000_000, true,
                    NO_NONE_STRENGTHS),
            openRouter(OPENROUTER_AUTO, "OpenRouter Auto", "OpenRouter",
                    "OpenRouter picks a model for each request", null, 0, true)));

    private static volatile List<AiModelSpec> dynamicChatGpt = Collections.emptyList();
    private static volatile List<AiModelSpec> dynamicAnthropic = Collections.emptyList();
    private static volatile List<AiModelSpec> dynamicXai = Collections.emptyList();
    private static volatile List<AiModelSpec> dynamicOpenRouter = Collections.emptyList();

    /** One OpenRouter catalog entry. Tools and web search stay off: Orbit sends neither there. */
    static AiModelSpec openRouter(String id, String name, String family, String description,
                                  AiStrength defaultStrength, int context, boolean vision,
                                  AiStrength... strengths) {
        return new AiModelSpec(id, name, family, Prefs.PROVIDER_OPENROUTER, description,
                defaultStrength, true, context, vision, false, true, false, false, true,
                "static_official", "active", strengths);
    }

    private static AiModelSpec cloud(String id, String name, String family, String provider,
                                     String description, AiStrength defaultStrength, int context,
                                     boolean vision, boolean nativeFiles, boolean tools,
                                     boolean webSearch, AiStrength... strengths) {
        return new AiModelSpec(id, name, family, provider, description, defaultStrength, true,
                context, vision, nativeFiles, true, tools, webSearch, true,
                "static_official", "active", strengths);
    }

    /** One Claude baseline entry. Every current Claude model reads images and PDFs. */
    private static AiModelSpec claude(String id, String name, String family, String description,
                                      AiStrength defaultStrength, int context, int maxOutput,
                                      AiStrength... strengths) {
        return new AiModelSpec(id, name, family, Prefs.PROVIDER_ANTHROPIC, description,
                defaultStrength, true, context, true, true, true, true, false, true,
                "static_official", "active", maxOutput, strengths);
    }

    /** Static catalog entry whose availability is not described as account-discovered metadata. */
    private static AiModelSpec fixedCloud(String id, String name, String family, String provider,
                                          String description, AiStrength defaultStrength, int context,
                                          boolean vision, boolean nativeFiles, boolean tools,
                                          boolean webSearch, AiStrength... strengths) {
        return new AiModelSpec(id, name, family, provider, description, defaultStrength, false,
                context, vision, nativeFiles, true, tools, webSearch, true,
                "static_official", "active", strengths);
    }

    private OrbitModelCatalog() {}

    /**
     * The trusted built-in entries for ChatGPT, whatever live catalog is installed. Discovery merges
     * them in, so a model chats and Auto already use never vanishes because one response omitted it.
     */
    static List<AiModelSpec> chatGptBaseline() { return CHATGPT; }

    /** A Claude model's output ceiling from its live entry, else the baseline's; zero if unknown. */
    static int claudeMaxOutput(String modelId) {
        AiModelSpec live = spec(Prefs.PROVIDER_ANTHROPIC, modelId);
        if (live != null && live.maxOutputTokens > 0) return live.maxOutputTokens;
        for (AiModelSpec known : ANTHROPIC) if (known.id.equals(modelId)) return known.maxOutputTokens;
        return 0;
    }

    /** xAI's window for a model Orbit knows, for a live entry that does not state one. */
    static int xaiBaselineContext(String modelId) {
        for (AiModelSpec known : XAI) if (known.id.equals(modelId)) return known.contextWindowTokens;
        return 0;
    }

    /** The models a provider offers, in picker order. Empty for a provider with no chat yet. */
    public static List<AiModelSpec> modelsFor(String providerId) {
        if (Prefs.PROVIDER_CHATGPT.equals(providerId)) return dynamicChatGpt.isEmpty()
                ? CHATGPT : dynamicChatGpt;
        if (Prefs.PROVIDER_RELAY.equals(providerId)) return RELAY;
        if (Prefs.PROVIDER_LOCAL.equals(providerId)) return LOCAL;
        if (Prefs.PROVIDER_ANTHROPIC.equals(providerId)) return dynamicAnthropic.isEmpty()
                ? ANTHROPIC : dynamicAnthropic;
        if (Prefs.PROVIDER_XAI.equals(providerId)) return dynamicXai.isEmpty() ? XAI : dynamicXai;
        if (Prefs.PROVIDER_OPENROUTER.equals(providerId)) return dynamicOpenRouter.isEmpty()
                ? OPENROUTER : dynamicOpenRouter;
        return Collections.emptyList();
    }

    /** Installs a validated cached/discovered catalog atomically; an empty refresh changes nothing. */
    static void installDynamic(String providerId, List<AiModelSpec> models) {
        if (models == null || models.isEmpty()) return;
        List<AiModelSpec> copy = Collections.unmodifiableList(new ArrayList<>(models));
        if (Prefs.PROVIDER_CHATGPT.equals(providerId)) dynamicChatGpt = copy;
        if (Prefs.PROVIDER_ANTHROPIC.equals(providerId)) dynamicAnthropic = copy;
        if (Prefs.PROVIDER_XAI.equals(providerId)) dynamicXai = copy;
        if (Prefs.PROVIDER_OPENROUTER.equals(providerId)) dynamicOpenRouter = copy;
    }

    /** True when a live or cached catalog, rather than the trusted baseline, is installed. */
    static boolean hasDynamic(String providerId) {
        if (Prefs.PROVIDER_CHATGPT.equals(providerId)) return !dynamicChatGpt.isEmpty();
        if (Prefs.PROVIDER_ANTHROPIC.equals(providerId)) return !dynamicAnthropic.isEmpty();
        if (Prefs.PROVIDER_XAI.equals(providerId)) return !dynamicXai.isEmpty();
        if (Prefs.PROVIDER_OPENROUTER.equals(providerId)) return !dynamicOpenRouter.isEmpty();
        return false;
    }

    /**
     * Providers whose model list comes from the account's live catalog. A selection naming a model
     * such a catalog does not list right now is kept as it is, so it can be reported unavailable
     * instead of silently becoming a different model.
     */
    public static boolean isDynamicProvider(String providerId) {
        return Prefs.PROVIDER_CHATGPT.equals(providerId)
                || Prefs.PROVIDER_ANTHROPIC.equals(providerId) || Prefs.PROVIDER_XAI.equals(providerId)
                || Prefs.PROVIDER_OPENROUTER.equals(providerId);
    }

    /**
     * Whether a model this catalog does not list is kept as chosen. ChatGPT also keeps only its own
     * GPT ids: older Orbit versions could leave another provider's id or junk beside it.
     */
    static boolean keepsUnlisted(String providerId, String modelId) {
        if (!isDynamicProvider(providerId)) return false;
        return !Prefs.PROVIDER_CHATGPT.equals(providerId)
                || modelId != null && modelId.matches("gpt-[0-9][A-Za-z0-9.-]*");
    }

    static void clearDynamicForTest() {
        dynamicChatGpt = Collections.emptyList();
        dynamicAnthropic = Collections.emptyList();
        dynamicXai = Collections.emptyList();
        dynamicOpenRouter = Collections.emptyList();
    }

    /** The first model a provider offers, or null when it offers none. */
    public static AiModelSpec defaultModel(String providerId) {
        List<AiModelSpec> models = modelsFor(providerId);
        for (AiModelSpec model : models) if (model.selectable()) return model;
        return models.isEmpty() ? null : models.get(0);
    }

    /** This provider's spec for this model, or null when the provider does not offer it. */
    public static AiModelSpec spec(String providerId, String modelId) {
        if (modelId == null) return null;
        for (AiModelSpec spec : modelsFor(providerId)) if (spec.id.equals(modelId)) return spec;
        return null;
    }

    /** Display-only tombstone for a Favorite or old chat absent from the current dynamic catalog. */
    static AiModelSpec unavailableReference(String providerId, String modelId) {
        String id = modelId == null || modelId.trim().isEmpty() ? "Unknown model" : modelId.trim();
        return new AiModelSpec(id, id, "Unavailable", providerId,
                "Not reported by the provider's current catalog", null, true, 0,
                false, false, true, false, false, true,
                "historical_reference", "unavailable");
    }

    /** Whether this provider can be asked for this model at all. */
    public static boolean supports(String providerId, String modelId) {
        return spec(providerId, modelId) != null;
    }

    /** Every current model id across providers, without duplicates. For tests and audits. */
    public static List<String> currentModelIds() {
        List<String> ids = new ArrayList<>();
        for (String provider : new String[]{Prefs.PROVIDER_CHATGPT, Prefs.PROVIDER_ANTHROPIC,
                Prefs.PROVIDER_XAI, Prefs.PROVIDER_RELAY, Prefs.PROVIDER_LOCAL}) {
            for (AiModelSpec spec : modelsFor(provider)) if (!ids.contains(spec.id)) ids.add(spec.id);
        }
        return ids;
    }

    /**
     * The current model a retired id stands for, or the id unchanged when it is current.
     * GPT-5.6 is selectable again, so its three ids deliberately pass through unchanged.
     */
    public static String successorOf(String modelId) {
        if (modelId == null) return "";
        String id = modelId.trim();
        return id;
    }

    /**
     * Orbit's name for a model, or empty for one it has no name for.
     *
     * <p>Never invents one: a status line guessing a friendly name for an unknown id would be Orbit
     * making something up about which model answered.
     */
    public static String displayName(String modelId) {
        if (modelId == null) return "";
        for (String provider : new String[]{Prefs.PROVIDER_CHATGPT, Prefs.PROVIDER_ANTHROPIC,
                Prefs.PROVIDER_XAI, Prefs.PROVIDER_RELAY, Prefs.PROVIDER_LOCAL, Prefs.PROVIDER_OPENROUTER}) {
            AiModelSpec spec = spec(provider, modelId);
            if (spec != null) return spec.displayName;
        }
        return "";
    }

    /**
     * Whether a provider error means "this account cannot reach this model", rather than anything
     * else that can go wrong.
     *
     * <p>Generic across models: any model can be withdrawn or rolled out gradually. Deliberately
     * narrow, because the cost of being wrong runs both ways. A dropped connection reported as an
     * entitlement problem sends somebody to check their subscription; a real entitlement problem
     * reported as a network failure has them retrying forever. So transport failures never match,
     * and the error has to both concern a model and refuse it.
     */
    public static boolean looksUnavailable(String modelId, String error) {
        if (modelId == null || modelId.trim().isEmpty() || error == null) return false;
        String message = error.toLowerCase(Locale.US);
        if (message.contains("timed out") || message.contains("timeout")
                || message.contains("interrupted") || message.contains("network")
                || message.contains("unable to resolve") || message.contains("connection")
                || message.contains("unknownhost") || message.contains("dns")
                || message.contains("could not reach") || message.contains("socket")) {
            return false;
        }
        String id = modelId.toLowerCase(Locale.US);
        String name = displayName(modelId).toLowerCase(Locale.US);
        boolean namesModel = message.contains("model") || message.contains(id)
                || (!name.isEmpty() && message.contains(name));
        boolean refuses = message.contains("did not make") || message.contains("not found")
                || message.contains("does not exist") || message.contains("unsupported")
                || message.contains("not supported") || message.contains("not available")
                || message.contains("no access") || message.contains("not allowed")
                || message.contains("did not allow") || message.contains("unavailable")
                || message.contains("not have access") || message.contains("not entitled");
        return namesModel && refuses;
    }

    /**
     * What Orbit says when an account cannot reach a model. Truthful, keeps the user's choice, and
     * says how to pick another one; Orbit never quietly answers with a different model instead.
     */
    public static String unavailableMessage(String modelId) {
        String name = displayName(modelId);
        if (name.isEmpty()) name = modelId == null || modelId.trim().isEmpty()
                ? "This model" : modelId.trim();
        String account = spec(Prefs.PROVIDER_CHATGPT, modelId) == null
                ? "the selected provider account" : "this ChatGPT account";
        return name + " is not available through " + account + " right now. "
                + "Your selection has not been changed. Choose another model from the AI menu, "
                + "or use Retry with to try this message on a different one.";
    }
}
