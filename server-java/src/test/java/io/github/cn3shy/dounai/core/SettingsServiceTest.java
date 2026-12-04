package io.github.cn3shy.dounai.core;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import io.github.cn3shy.dounai.TestDb;

class SettingsServiceTest {

    @Test
    void initialValuesAreSeededOnlyOnce() throws Exception {
        try (TestDb db = new TestDb()) {
            SettingsService settings = new SettingsService(db.jdbc());
            settings.initSettings(5000);
            settings.initSettings(9999);
            assertThat(settings.getDefaultTimeoutMs()).isEqualTo(5000);
            assertThat(settings.getPageRateLimit()).isEqualTo(SettingsService.DEFAULT_PAGE_RATE_LIMIT);

            settings.setSetting(SettingsService.DEFAULT_TIMEOUT_MS, "7000");
            assertThat(settings.getDefaultTimeoutMs()).isEqualTo(7000);
            settings.setSetting(SettingsService.DEFAULT_TIMEOUT_MS, "not-a-number");
            assertThat(settings.defaultTimeoutMs(1234)).isEqualTo(1234);
        }
    }

    @Test
    void adminPasswordBootstrapAndVerify() throws Exception {
        try (TestDb db = new TestDb()) {
            SettingsService settings = new SettingsService(db.jdbc());
            var first = settings.ensureAdminPassword("from-env");
            assertThat(first.source()).isEqualTo("env");
            assertThat(first.password()).isNull();
            assertThat(settings.verifyAdminPassword("from-env")).isTrue();

            var second = settings.ensureAdminPassword("another");
            assertThat(second.source()).isNull();
            assertThat(settings.verifyAdminPassword("another")).isFalse();
            assertThat(settings.verifyAdminPassword("from-env")).isTrue();
        }
        try (TestDb db = new TestDb()) {
            SettingsService settings = new SettingsService(db.jdbc());
            var generated = settings.ensureAdminPassword(null);
            assertThat(generated.source()).isEqualTo("generated");
            assertThat(generated.password()).isNotNull();
            assertThat(settings.verifyAdminPassword(generated.password())).isTrue();
        }
    }

    @Test
    void callerKeyBootstrapAndRegenerate() throws Exception {
        try (TestDb db = new TestDb()) {
            SettingsService settings = new SettingsService(db.jdbc());
            assertThat(settings.getCallerKey()).isNull();

            var first = settings.ensureCallerKey("sk-dounai-from-env");
            assertThat(first.source()).isEqualTo("env");
            assertThat(settings.getCallerKey()).isEqualTo("sk-dounai-from-env");

            var second = settings.ensureCallerKey("other");
            assertThat(second.source()).isEqualTo("existing");
            assertThat(settings.getCallerKey()).isEqualTo("sk-dounai-from-env");

            String fresh = settings.regenerateCallerKey();
            assertThat(fresh).startsWith("sk-dounai-");
            assertThat(settings.getCallerKey()).isEqualTo(fresh);
            assertThat(settings.callerKeyMatches(fresh, "sk-dounai-from-env")).isFalse();
            assertThat(settings.callerKeyMatches(fresh, fresh)).isTrue();
            assertThat(settings.callerKeyMatches(null, fresh)).isFalse();
        }
    }

    @Test
    void providerProtocolAndMaxTokensHaveAnthropicDefaults() throws Exception {
        try (TestDb db = new TestDb()) {
            SettingsService settings = new SettingsService(db.jdbc());
            assertThat(settings.getProviderProtocol()).isEqualTo("anthropic");
            assertThat(settings.getProviderMaxTokens()).isEqualTo(8192);

            settings.setProviderProtocol("openai");
            assertThat(settings.getProviderProtocol()).isEqualTo("openai");
            settings.setSetting(SettingsService.PROVIDER_PROTOCOL, "bogus");
            assertThat(settings.getProviderProtocol()).isEqualTo("anthropic");

            settings.setProviderMaxTokens(4096);
            assertThat(settings.getProviderMaxTokens()).isEqualTo(4096);
            settings.setSetting(SettingsService.PROVIDER_MAX_TOKENS, "0");
            assertThat(settings.getProviderMaxTokens()).isEqualTo(8192);
        }
    }

    @Test
    void defaultProviderAndRateLimitPersist() throws Exception {
        try (TestDb db = new TestDb()) {
            SettingsService settings = new SettingsService(db.jdbc());
            assertThat(settings.getDefaultProviderId()).isEmpty();
            settings.setDefaultProviderId("provider-1");
            assertThat(settings.getDefaultProviderId()).isEqualTo("provider-1");

            assertThat(settings.getPageRateLimit()).isEqualTo(SettingsService.DEFAULT_PAGE_RATE_LIMIT);
            settings.setPageRateLimit(0);
            assertThat(settings.getPageRateLimit()).isZero();
            settings.setPageRateLimit(-5);
            assertThat(settings.getPageRateLimit()).isEqualTo(SettingsService.DEFAULT_PAGE_RATE_LIMIT);
        }
    }
}
