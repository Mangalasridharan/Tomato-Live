package com.tomato_live.backend.config;

import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

import java.util.Map;

/**
 * Prevents Spring AI Google GenAI auto-configuration from failing application startup
 * when AI support is disabled or when no Gemini API key (or Vertex AI config) is provided.
 * When AI support is enabled with a valid API key, Google GenAI auto-configuration runs normally.
 */
public class GeminiAutoConfigurationGuard implements EnvironmentPostProcessor {

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        boolean aiEnabled = environment.getProperty("app.ai.support.enabled", Boolean.class, true);
        String apiKey = environment.getProperty("spring.ai.google.genai.api-key", "");
        String projectId = environment.getProperty("spring.ai.google.genai.project-id", "");
        String location = environment.getProperty("spring.ai.google.genai.location", "");

        boolean hasApiKey = apiKey != null && !apiKey.isBlank();
        boolean hasVertex = projectId != null && !projectId.isBlank()
                && location != null && !location.isBlank();

        if (!aiEnabled || (!hasApiKey && !hasVertex)) {
            environment.getPropertySources().addFirst(
                    new MapPropertySource(
                            "geminiAutoConfigurationGuard",
                            Map.of("spring.ai.model.chat", "none")
                    )
            );
        }
    }
}
