package com.qinghe.music163pro.util;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * OpenAI 格式 Chat Completions 的最小客户端（HTTP 直连，不引第三方库）。
 *
 * <p>2026-12-11 改造：</p>
 * <ul>
 *   <li><b>服务可换</b>：接口地址 / Key / 模型全部来自 {@link AiLyricSettings}，
 *       支持 DeepSeek 官方与任意 OpenAI 兼容服务（{@code baseUrl + /chat/completions}）；</li>
 *   <li><b>流式</b>：{@code stream=true} 走 SSE（{@code data: {...}}），逐块把累积文本
 *       通过 {@link Callback#onDelta}（默认空实现）回吐给 UI；服务不支持流式时
 *       自动退回一次性请求；</li>
 *   <li><b>兼容</b>：非 DeepSeek 服务不强制 {@code response_format=json_object}
 *       （很多兼容服务不认这个字段，会直接 400）。</li>
 * </ul>
 *
 * <p>设置页「测试连接」与歌词分析（{@link AiLyricAnalyzer}）共用本类，保证密钥、模型、
 * 超时、用量统计只有一处实现。</p>
 */
public final class AiLyricApi {

    private static final String TAG = "AiLyricApi";
    private static final int CONNECT_TIMEOUT_MS = 15_000;
    private static final int READ_TIMEOUT_MS = 120_000;
    /** 流式增量回调的最小间隔，避免每个 token 都切一次主线程。 */
    private static final long DELTA_THROTTLE_MS = 80L;

    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private AiLyricApi() {
    }

    /** 一次对话的结果。 */
    public static final class Reply {
        public final String content;
        public final int totalTokens;

        Reply(String content, int totalTokens) {
            this.content = content;
            this.totalTokens = totalTokens;
        }
    }

    public interface Callback {
        void onResult(Reply reply);

        void onError(String message);

        /**
         * 流式增量（可选覆盖）：参数是**累积到当前**的文本，不是增量片段，
         * 方便 UI 直接 setText。
         */
        default void onDelta(String accumulated) {
        }
    }

    /** 单轮请求。 */
    public static void chatOnce(Context context, String systemPrompt, String userPrompt,
                                Callback callback) {
        chat(context, systemPrompt, new String[]{userPrompt}, callback);
    }

    /**
     * 多轮请求（分批分析时，后一批把前面的术语/风格记忆放进前面的对话轮次里）。
     *
     * @param userTurns 依次发送的用户消息；最后一条是本次要处理的内容
     */
    public static void chat(final Context context, final String systemPrompt,
                            final String[] userTurns, final Callback callback) {
        final Context appContext = context.getApplicationContext();
        final String apiKey = AiLyricSettings.getActiveApiKey(appContext);
        if (apiKey == null || apiKey.trim().isEmpty()) {
            MAIN.post(() -> callback.onError(AiLyricSettings.isCustomProvider(appContext)
                    ? "未填写自定义服务的 API Key" : "未填写 DeepSeek API Key"));
            return;
        }

        EXECUTOR.execute(() -> {
            final String model = AiLyricSettings.getActiveModel(appContext);
            final String endpoint = AiLyricSettings.getEndpoint(appContext);
            boolean wantStream = AiLyricSettings.isStreamEnabled(appContext);

            String[] result = new String[2];   // [0]=content, [1]=error
            int[] tokens = new int[1];

            boolean ok;
            if (wantStream) {
                ok = request(appContext, endpoint, apiKey.trim(), model,
                        systemPrompt, userTurns, true, callback, result, tokens);
                if (!ok) {
                    // 有些兼容服务直接 400 拒绝 stream，重试一次非流式
                    MusicLog.w(TAG, "流式请求失败，回退非流式: " + result[1]);
                    result[1] = null;
                    ok = request(appContext, endpoint, apiKey.trim(), model,
                            systemPrompt, userTurns, false, callback, result, tokens);
                }
            } else {
                ok = request(appContext, endpoint, apiKey.trim(), model,
                        systemPrompt, userTurns, false, callback, result, tokens);
            }

            if (!ok) {
                final String message = result[1] == null ? "请求失败" : result[1];
                MAIN.post(() -> callback.onError(message));
            } else {
                AiLyricSettings.addUsage(appContext, tokens[0]);
                final String content = result[0] == null ? "" : result[0];
                final int finalTokens = tokens[0];
                MAIN.post(() -> callback.onResult(new Reply(content, finalTokens)));
            }
        });
    }

    /**
     * 发一次请求。
     *
     * @return true = 拿到内容（写回 result[0] / tokens[0]）；false = 失败，原因在 result[1]
     */
    private static boolean request(Context appContext, String endpoint, String apiKey, String model,
                                   String systemPrompt, String[] userTurns, boolean stream,
                                   Callback callback, String[] result, int[] tokens) {
        HttpURLConnection conn = null;
        try {
            JSONArray messages = new JSONArray();
            if (systemPrompt != null && !systemPrompt.isEmpty()) {
                messages.put(new JSONObject().put("role", "system").put("content", systemPrompt));
            }
            if (userTurns != null) {
                for (String turn : userTurns) {
                    messages.put(new JSONObject().put("role", "user").put("content", turn));
                }
            }

            JSONObject body = new JSONObject();
            body.put("model", model);
            body.put("messages", messages);
            body.put("temperature", 0.2);
            body.put("stream", stream);
            if (!AiLyricSettings.isCustomProvider(appContext)) {
                // DeepSeek 支持 JSON 模式；自定义服务不一定支持，交给提示词约束
                body.put("response_format", new JSONObject().put("type", "json_object"));
            }
            if (stream) {
                body.put("stream_options", new JSONObject().put("include_usage", true));
            }

            byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);

            conn = (HttpURLConnection) new URL(endpoint).openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            conn.setRequestProperty("Authorization", "Bearer " + apiKey);
            conn.setRequestProperty("Accept", stream ? "text/event-stream" : "application/json");
            try (OutputStream os = conn.getOutputStream()) {
                os.write(payload);
                os.flush();
            }

            int code = conn.getResponseCode();
            InputStream is = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();

            if (code < 200 || code >= 300) {
                result[1] = "HTTP " + code + errorDetail(readAll(is));
                return false;
            }

            if (stream) {
                String content = readStream(is, callback);
                result[0] = content;
                if (content == null || content.isEmpty()) {
                    result[1] = "流式响应为空";
                    return false;
                }
                return true;
            }

            String response = readAll(is);
            JSONObject json = new JSONObject(response);
            JSONArray choices = json.optJSONArray("choices");
            String content = "";
            if (choices != null && choices.length() > 0) {
                JSONObject msg = choices.getJSONObject(0).optJSONObject("message");
                if (msg != null) {
                    content = msg.optString("content", "");
                }
            }
            JSONObject usage = json.optJSONObject("usage");
            if (usage != null) {
                tokens[0] = usage.optInt("total_tokens", 0);
            }
            result[0] = content;
            return true;
        } catch (Exception e) {
            MusicLog.w(TAG, "AI 请求失败", e);
            result[1] = e.getMessage() == null ? e.toString() : e.getMessage();
            return false;
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    /**
     * 读 SSE 流，累积 choices[0].delta.content；每 {@link #DELTA_THROTTLE_MS} 回调一次。
     *
     * @return 累积文本
     */
    private static String readStream(InputStream is, Callback callback) throws Exception {
        StringBuilder content = new StringBuilder();
        if (is == null) {
            return "";
        }
        BufferedReader reader = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8));
        String line;
        long lastPost = 0L;
        while ((line = reader.readLine()) != null) {
            if (line.isEmpty() || !line.startsWith("data:")) {
                continue;
            }
            String payload = line.substring(5).trim();
            if ("[DONE]".equals(payload)) {
                break;
            }
            try {
                JSONObject chunk = new JSONObject(payload);
                JSONArray choices = chunk.optJSONArray("choices");
                if (choices != null && choices.length() > 0) {
                    JSONObject delta = choices.getJSONObject(0).optJSONObject("delta");
                    if (delta != null) {
                        String piece = delta.optString("content", "");
                        if (!piece.isEmpty()) {
                            content.append(piece);
                            long now = System.currentTimeMillis();
                            if (now - lastPost >= DELTA_THROTTLE_MS) {
                                lastPost = now;
                                final String snapshot = content.toString();
                                MAIN.post(() -> callback.onDelta(snapshot));
                            }
                        }
                    }
                }
            } catch (Exception ignored) {
                // 个别服务会插入心跳/注释行，跳过即可
            }
        }
        final String snapshot = content.toString();
        if (!snapshot.isEmpty()) {
            MAIN.post(() -> callback.onDelta(snapshot));
        }
        return snapshot;
    }

    /** 设置页「测试连接」：一次最小请求，验证地址 / Key / 模型 / 网络。 */
    public static void testConnection(Context context, Callback callback) {
        chatOnce(context,
                "你是连通性测试助手，只按要求返回 JSON。",
                "请只返回 {\"ok\":true}，不要任何解释。",
                callback);
    }

    private static String errorDetail(String response) {
        if (response == null || response.isEmpty()) {
            return "";
        }
        try {
            JSONObject err = new JSONObject(response);
            JSONObject error = err.optJSONObject("error");
            if (error != null) {
                String message = error.optString("message", "");
                if (!message.isEmpty()) {
                    return ": " + message;
                }
            }
        } catch (Exception ignored) {
        }
        return "";
    }

    private static String readAll(InputStream is) {
        if (is == null) {
            return "";
        }
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = is.read(buf)) != -1) {
                bos.write(buf, 0, n);
            }
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        } finally {
            try {
                is.close();
            } catch (Exception ignored) {
            }
        }
    }
}
