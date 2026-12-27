package com.tomato_live.backend.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.mock.env.MockEnvironment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class GeminiAutoConfigurationGuardTest {

    private final GeminiAutoConfigurationGuard guard = new GeminiAutoConfigurationGuard();

    @Test
    void disablesChatAutoConfigWhenGeminiApiKeyMissing() {
        MockEnvironment env = new MockEnvironment()
                .withProperty("app.ai.support.enabled", "true")
                .withProperty("app.ai.support.fallback-enabled", "true")
                .withProperty("spring.ai.google.genai.api-key", "");

        guard.postProcessEnvironment(env, new SpringApplication());

        assertEquals("none", env.getProperty("spring.ai.model.chat"));
    }

    @Test
    void disablesChatAutoConfigWhenAiSupportDisabled() {
        MockEnvironment env = new MockEnvironment()
                .withProperty("app.ai.support.enabled", "false")
                .withProperty("spring.ai.google.genai.api-key", "dummy-key");

        guard.postProcessEnvironment(env, new SpringApplication());

        assertEquals("none", env.getProperty("spring.ai.model.chat"));
    }

    @Test
    void keepsChatAutoConfigActiveWhenEnabledWithApiKey() {
        MockEnvironment env = new MockEnvironment()
                .withProperty("app.ai.support.enabled", "true")
                .withProperty("spring.ai.google.genai.api-key", "dummy-key");

        guard.postProcessEnvironment(env, new SpringApplication());

        assertNull(env.getProperty("spring.ai.model.chat"));
    }
}
