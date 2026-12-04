package io.github.cn3shy.dounai.core;

import java.util.List;

import org.springframework.stereotype.Service;

import io.github.cn3shy.dounai.core.ProviderStore.Provider;

/**
 * 模型路由：把请求里的模型别名解析成厂商配置。
 *
 * <p>别名即厂商的 {@code name}，是访客与外部客户端唯一看得到的模型标识。
 * 未命中、或豆奶页请求的别名已失效 / 未开放时，静默回落默认厂商。
 */
@Service
public class ModelRouter {
    /** 选中的厂商 + 它是否就是请求点名的那个（回落时为 false）。 */
    public record Route(Provider provider, boolean exact) {
    }

    private final ProviderStore providers;
    private final SettingsService settings;

    public ModelRouter(ProviderStore providers, SettingsService settings) {
        this.providers = providers;
        this.settings = settings;
    }

    /** 外部网关（/v1）用：任意厂商都可以按别名点到，不看 page_visible。 */
    public Route forGateway(String alias) {
        return route(alias, false);
    }

    /** 豆奶页用：只能点到对豆奶页开放的厂商。 */
    public Route forPage(String alias) {
        return route(alias, true);
    }

    /** 豆奶页可选模型：对豆奶页开放的厂商，按创建顺序。 */
    public List<Provider> pageModels() {
        return providers.listPageVisible();
    }

    /**
     * @param alias 请求点名的别名；null / 空 = 直接走默认厂商
     * @param pageOnly true = 只认 page_visible 的厂商（豆奶页）
     * @return 选中的厂商；默认厂商也未配置时 provider 为 null
     */
    private Route route(String alias, boolean pageOnly) {
        String wanted = alias == null ? "" : alias.trim();
        if (!wanted.isEmpty()) {
            for (Provider provider : providers.listProviders()) {
                if (wanted.equals(provider.name()) && (!pageOnly || provider.pageVisible())) {
                    return new Route(provider, true);
                }
            }
        }
        // 未命中 / 已失效 / 未开放：静默回落默认厂商
        return new Route(defaultProvider(), false);
    }

    /** 默认厂商；未配置或已被删除时返回 null。 */
    public Provider defaultProvider() {
        String id = settings.getDefaultProviderId();
        if (id.isEmpty()) return null;
        return providers.getProvider(id);
    }

    /** 是否一个厂商都没配。此时豆奶页与 /v1 都返回明确错误而不是 500。 */
    public boolean hasAnyProvider() {
        return !providers.listProviders().isEmpty();
    }
}
