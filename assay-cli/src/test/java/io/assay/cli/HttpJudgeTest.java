package io.assay.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.sun.net.httpserver.HttpServer;
import io.assay.json.Json;
import io.assay.llm.OpenAiCompatibleJudge;
import io.assay.metrics.LlmJudge;
import org.junit.jupiter.api.Test;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.function.Function;

/** End-to-end coverage for the OpenAI-compatible judge. */
class HttpJudgeTest {

    @Test
    void judgeParsesContentAndUsageFromACustomEndpoint() throws Exception {
        HttpServer server = start(body -> "{\"score\": 9, \"reason\": \"clear\"}");
        try {
            LlmJudge judge = OpenAiCompatibleJudge.from(baseUrl(server), "", "stub-model", 5);

            LlmJudge.Response response = judge.evaluate("hello");

            assertEquals(9, ((Number) response.result().get("score")).intValue());
            assertEquals(10, response.inputTokens());
            assertEquals(5, response.outputTokens());
            assertEquals("stub-model", response.model());
        } finally {
            server.stop(0);
        }
    }

    private static String baseUrl(HttpServer server) {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
    }

    private static HttpServer start(Function<String, String> responder) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            String content = responder.apply(body);
            String response = "{\"choices\":[{\"message\":{\"content\":" + Json.write(content)
                    + "}}],\"usage\":{\"prompt_tokens\":10,\"completion_tokens\":5}}";
            byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream output = exchange.getResponseBody()) {
                output.write(bytes);
            }
        });
        server.start();
        return server;
    }
}
