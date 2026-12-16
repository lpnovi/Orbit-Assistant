package com.orbit.assistant;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.graphics.Bitmap;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Deterministic protocol fixtures for Anthropic Messages and xAI Chat Completions. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = {29, 35})
public final class ProviderRequestMapperTest {

    @Test public void anthropicMapsSystemHistoryExtractedTextImageAndEffort() throws Exception {
        Bitmap image = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888);
        List<AssistantClient.History> history = Arrays.asList(
                new AssistantClient.History("user", "Earlier question", true, "", "pdf",
                        "notes.pdf", "Extracted PDF text"),
                new AssistantClient.History("assistant", "Earlier answer"));
        AiRequest request = AiRequest.builder().prompt("Current question")
                .screenText("Current extracted text").images(Arrays.asList(image))
                .history(history).selection(AiSelection.of(Prefs.PROVIDER_ANTHROPIC,
                        OrbitModelCatalog.CLAUDE_OPUS_5_5, AiStrength.MEDIUM)).build();
        JSONObject root = ProviderRequestMapper.anthropic(null, request, true);
        assertEquals(OrbitModelCatalog.CLAUDE_OPUS_5_5, root.getString("model"));
        assertTrue(root.getBoolean("stream"));
        assertTrue(root.getString("system").startsWith("You are Orbit"));
        assertEquals("adaptive", root.getJSONObject("thinking").getString("type"));
        assertEquals("medium", root.getJSONObject("output_config").getString("effort"));
        JSONArray messages = root.getJSONArray("messages");
        assertEquals("user", messages.getJSONObject(0).getString("role"));
        assertTrue(messages.getJSONObject(0).getJSONArray("content").getJSONObject(0)
                .getString("text").contains("Extracted PDF text"));
        JSONArray current = messages.getJSONObject(messages.length() - 1).getJSONArray("content");
        assertTrue(current.getJSONObject(0).getString("text").contains("Current extracted text"));
        assertEquals("image", current.getJSONObject(1).getString("type"));
    }

    @Test public void xaiUsesSystemRoleOpenAiImagesAndOnlyValidReasoningEffort() throws Exception {
        Bitmap image = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888);
        AiRequest request = AiRequest.builder().prompt("Describe it").images(Arrays.asList(image))
                .selection(AiSelection.of(Prefs.PROVIDER_XAI, OrbitModelCatalog.GROK_4_7,
                        AiStrength.XHIGH)).build();
        JSONObject root = ProviderRequestMapper.xai(null, request, true);
        assertEquals("xhigh", root.getString("reasoning_effort"));
        JSONArray messages = root.getJSONArray("messages");
        assertEquals("system", messages.getJSONObject(0).getString("role"));
        JSONArray content = messages.getJSONObject(1).getJSONArray("content");
        assertEquals("image_url", content.getJSONObject(1).getString("type"));
        assertTrue(content.getJSONObject(1).getJSONObject("image_url").getString("url")
                .startsWith("data:image/jpeg;base64,"));
    }

    @Test public void streamReadersNormalizeCumulativeDeltas() throws Exception {
        List<String> anthropicDeltas = new ArrayList<>();
        String anthropic = "data: {\"type\":\"content_block_delta\",\"delta\":{\"type\":\"text_delta\",\"text\":\"Hello\"}}\n"
                + "data: {\"type\":\"content_block_delta\",\"delta\":{\"type\":\"text_delta\",\"text\":\" world\"}}\n";
        String a = ApiKeyProviderClient.readAnthropicStream(bytes(anthropic), callback(anthropicDeltas));
        assertEquals("Hello world", a);
        assertEquals(Arrays.asList("Hello", "Hello world"), anthropicDeltas);

        List<String> xaiDeltas = new ArrayList<>();
        String xai = "data: {\"choices\":[{\"delta\":{\"content\":\"One\"}}]}\n"
                + "data: {\"choices\":[{\"delta\":{\"content\":\" two\"}}]}\n"
                + "data: [DONE]\n";
        assertEquals("One two", ApiKeyProviderClient.readXaiStream(bytes(xai), callback(xaiDeltas)));
        assertEquals(Arrays.asList("One", "One two"), xaiDeltas);
    }

    private static JSONObject claude(String model, AiStrength strength, int earlier) throws Exception {
        List<AssistantClient.History> history = new ArrayList<>();
        for (int i = 0; i < earlier; i++) {
            history.add(new AssistantClient.History(i % 2 == 0 ? "user" : "assistant", "Turn " + i));
        }
        return ProviderRequestMapper.anthropic(null, AiRequest.builder().prompt("Now")
                .history(history).selection(AiSelection.of(Prefs.PROVIDER_ANTHROPIC, model, strength))
                .build(), true);
    }

    @Test public void claudeHasRoomToThinkAndAnswerWithinEachModelsLimit() throws Exception {
        assertEquals(64_000, claude(OrbitModelCatalog.CLAUDE_OPUS_5_5, AiStrength.MAX, 0).getInt("max_tokens"));
        assertEquals(16_000, claude(OrbitModelCatalog.CLAUDE_HAIKU_4_5, null, 0).getInt("max_tokens"));
        assertEquals("an unknown model gets a limit every Claude accepts", 8_192,
                claude("claude-unknown", null, 0).getInt("max_tokens"));
        OrbitModelCatalog.installDynamic(Prefs.PROVIDER_ANTHROPIC, ProviderCatalogRepository.parseAnthropic(
                "{\"data\":[{\"id\":\"claude-small\",\"max_tokens\":4096}]}"));
        try {
            assertEquals(4_096, claude("claude-small", null, 0).getInt("max_tokens"));
        } finally { OrbitModelCatalog.clearDynamicForTest(); }
    }

    @Test public void claudeCachesOnlyTheStableStartOfAChat() throws Exception {
        JSONObject root = claude(OrbitModelCatalog.CLAUDE_OPUS_5_5, AiStrength.LOW, 4);
        assertFalse("a clock in the instructions would defeat every cache hit",
                root.getString("system").contains("Current local time"));
        JSONArray messages = root.getJSONArray("messages");
        assertEquals("ephemeral", messages.getJSONObject(3).getJSONArray("content")
                .getJSONObject(0).getJSONObject("cache_control").getString("type"));
        assertEquals("exactly one mark", 2, root.toString().split("cache_control", -1).length);
        JSONObject current = messages.getJSONObject(4).getJSONArray("content").getJSONObject(0);
        assertTrue(current.getString("text").startsWith("Now"));
        assertTrue(current.getString("text").contains("Current local time"));

        // The next turn must repeat everything up to the mark exactly, or nothing is reused.
        JSONArray next = claude(OrbitModelCatalog.CLAUDE_OPUS_5_5, AiStrength.LOW, 6).getJSONArray("messages");
        for (int i = 0; i < 4; i++) {
            messages.getJSONObject(i).getJSONArray("content").getJSONObject(0).remove("cache_control");
            assertEquals(messages.getJSONObject(i).toString(), next.getJSONObject(i).toString());
        }
        assertFalse(claude(OrbitModelCatalog.CLAUDE_OPUS_5_5, AiStrength.LOW, 0).toString()
                .contains("cache_control"));
        assertFalse("a sliding window is never read back, so it is not stored",
                claude(OrbitModelCatalog.CLAUDE_OPUS_5_5, AiStrength.LOW, 24).toString()
                        .contains("cache_control"));
    }

    @Test public void internalClaudeJobsAreSentExactlyAsWritten() throws Exception {
        JSONObject root = ProviderRequestMapper.simple(Prefs.PROVIDER_ANTHROPIC,
                AiSelection.of(Prefs.PROVIDER_ANTHROPIC, OrbitModelCatalog.CLAUDE_OPUS_5_5, AiStrength.LOW),
                "Make a title", "The text");
        assertEquals("Make a title", root.getString("system"));
        assertEquals("The text", root.getJSONArray("messages").getJSONObject(0)
                .getJSONArray("content").getJSONObject(0).getString("text"));
    }

    private static String claudeStop(String reason, String[] stop) throws Exception {
        return ApiKeyProviderClient.readAnthropicStream(bytes(
                "data: {\"type\":\"content_block_delta\",\"delta\":{\"type\":\"text_delta\",\"text\":\"Part\"}}\n"
                + (reason == null ? "" : "data: {\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\""
                + reason + "\",\"stop_sequence\":null}}\n")), callback(new ArrayList<>()), stop);
    }

    @Test public void cutOffAndDeclinedAnswersAreNeverShownAsComplete() throws Exception {
        String provider = Prefs.PROVIDER_ANTHROPIC, model = OrbitModelCatalog.CLAUDE_OPUS_5_5;
        String[] stop = {""};
        String text = claudeStop("end_turn", stop);
        assertEquals("Part", ApiKeyProviderClient.withStopNote(text, stop[0]));

        for (String reason : new String[]{"max_tokens", "model_context_window_exceeded"}) {
            stop = new String[]{""};
            text = claudeStop(reason, stop);
            assertEquals(null, ApiKeyProviderClient.stopProblem(provider, model, stop[0], text));
            String shown = ApiKeyProviderClient.withStopNote(text, stop[0]);
            assertTrue(reason, shown.startsWith("Part") && shown.contains("cut off"));
            assertTrue(ApiKeyProviderClient.stopProblem(provider, model, stop[0], "")
                    .contains("output limit before writing"));
        }

        stop = new String[]{""};
        text = claudeStop("refusal", stop);
        String declined = ApiKeyProviderClient.stopProblem(provider, model, stop[0], text);
        assertTrue("a partial answer does not hide a refusal", declined.contains("Claude Opus 5.5 declined"));

        stop = new String[]{""};
        text = claudeStop(null, stop);
        assertTrue(ApiKeyProviderClient.withStopNote(text, stop[0]).contains("may be incomplete"));
    }

    @Test public void openAiStyleStreamsReportWhyTheyStopped() throws Exception {
        String[] stop = {""};
        ApiKeyProviderClient.readXaiStream(bytes("data: {\"choices\":[{\"delta\":{\"content\":\"A\"},"
                + "\"finish_reason\":null}]}\ndata: {\"choices\":[{\"delta\":{},\"finish_reason\":\"length\"}]}\n"
                + "data: [DONE]\n"), callback(new ArrayList<>()), stop);
        assertEquals(ApiKeyProviderClient.STOP_LENGTH, stop[0]);
        stop = new String[]{""};
        ApiKeyProviderClient.readOpenRouterStream(bytes("data: {\"choices\":[{\"delta\":{\"content\":\"A\"}}]}\n"
                + "data: [DONE]\n"), callback(new ArrayList<>()), () -> false, new String[]{""}, stop);
        assertEquals(ApiKeyProviderClient.STOP_DONE, stop[0]);
    }

    @Test public void theRelaysOwnExplanationIsShown() {
        assertEquals("Relay error 400: This relay does not offer the model x.",
                RelayProvider.relayError(400, "{\"detail\":\"This relay does not offer the model x.\"}"));
        assertEquals("Relay error 502: plain", RelayProvider.relayError(502, "plain"));
    }

    @Test public void errorMappingIsUsefulAndNeverReturnsRawPayload() {
        String secretPayload = "{\"error\":\"secret-provider-payload\"}";
        assertTrue(ApiKeyProviderClient.error(Prefs.PROVIDER_ANTHROPIC, 401, secretPayload,
                OrbitModelCatalog.CLAUDE_OPUS_5_5).contains("API key is invalid"));
        assertTrue(ApiKeyProviderClient.error(Prefs.PROVIDER_XAI, 429, secretPayload,
                OrbitModelCatalog.GROK_4_7).contains("rate limit"));
        assertTrue(ApiKeyProviderClient.error(Prefs.PROVIDER_ANTHROPIC, 413, secretPayload,
                OrbitModelCatalog.CLAUDE_OPUS_5_5).contains("too large"));
        assertTrue(ApiKeyProviderClient.error(Prefs.PROVIDER_ANTHROPIC, 529, secretPayload,
                OrbitModelCatalog.CLAUDE_OPUS_5_5).contains("overloaded"));
        assertFalse(ApiKeyProviderClient.error(Prefs.PROVIDER_XAI, 500, secretPayload,
                OrbitModelCatalog.GROK_4_7).contains("secret-provider-payload"));
    }

    private static ByteArrayInputStream bytes(String value) {
        return new ByteArrayInputStream(value.getBytes(StandardCharsets.UTF_8));
    }

    private static AssistantClient.Callback callback(List<String> deltas) {
        return new AssistantClient.Callback() {
            @Override public void onDelta(String text) { deltas.add(text); }
            @Override public void onSuccess(AssistantReply reply) {}
            @Override public void onError(String message) {}
        };
    }
}
