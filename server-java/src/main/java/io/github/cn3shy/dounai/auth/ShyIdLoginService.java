package io.github.cn3shy.dounai.auth;

import java.net.URI;
import java.text.ParseException;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import com.fasterxml.jackson.databind.JsonNode;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.jwk.source.RemoteJWKSet;
import com.nimbusds.jose.proc.JWSVerificationKeySelector;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.nimbusds.jwt.proc.DefaultJWTProcessor;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import io.github.cn3shy.dounai.core.Json;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;

/**
 * ShyID OIDC 登录：授权码 + PKCE + id_token 验签（RS256）+ userinfo。
 * state / 会话存内存（单实例部署，重启需重新登录，语义与管理端一致）。
 */
@Service
public class ShyIdLoginService {

    public static final String SESSION_COOKIE = "dounai_chat_session";
    private static final Logger log = LoggerFactory.getLogger(ShyIdLoginService.class);
    private static final Duration STATE_TTL = Duration.ofMinutes(10);
    private static final Duration SESSION_TTL = Duration.ofDays(7);

    public record LoginResult(String sessionToken, ChatUserStore.ChatUser user, String redirectTo) {
    }

    private record PendingLogin(String codeVerifier, String nonce, String redirectTo, long expiresAt) {
    }

    private record SessionEntry(String sub, long expiresAt) {
    }

    private final ShyIdProperties properties;
    private final ChatUserStore users;
    private final HttpClient http = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NEVER)
            .connectTimeout(Duration.ofSeconds(10))
            .build();
    private final SecureRandom random = new SecureRandom();
    private final Map<String, PendingLogin> states = new ConcurrentHashMap<>();
    private final Map<String, SessionEntry> sessions = new ConcurrentHashMap<>();

    public ShyIdLoginService(ShyIdProperties properties, ChatUserStore users) {
        this.properties = properties;
        this.users = users;
    }

    public boolean enabled() {
        return properties.enabled();
    }

    /** 构造 ShyID 授权页跳转地址（scope = openid profile:nickname profile:avatar app_roles，带 PKCE 与 state/nonce）。 */
    public String beginLogin() {
        return beginLogin(null);
    }

    /** redirectTarget：登录成功后回到站内地址（如 /admin），必须是站内相对路径。 */
    public String beginLogin(String redirectTarget) {
        requireEnabled();
        String state = randomToken(24);
        String nonce = randomToken(24);
        String verifier = randomToken(48);
        String challenge = base64Url(sha256(verifier.getBytes(StandardCharsets.US_ASCII)));
        states.put(state, new PendingLogin(verifier, nonce, safeRedirect(redirectTarget),
                System.currentTimeMillis() + STATE_TTL.toMillis()));
        purgeStates();

        String authorize = properties.issuerNormalized() + "/oauth2/authorize";
        return authorize
                + "?response_type=code"
                + "&client_id=" + enc(properties.clientId())
                + "&redirect_uri=" + enc(properties.redirectUri())
                + "&scope=" + enc("openid profile:nickname profile:avatar app_roles")
                + "&state=" + enc(state)
                + "&nonce=" + enc(nonce)
                + "&code_challenge=" + enc(challenge)
                + "&code_challenge_method=S256";
    }

    /** 用 code 换 token、验签 id_token、拉 userinfo、登记用户并建立会话。 */
    public LoginResult completeLogin(String code, String state) {
        requireEnabled();
        if (code == null || code.isBlank() || state == null || state.isBlank()) {
            throw new IllegalArgumentException("登录参数不完整");
        }
        PendingLogin pending = states.remove(state);
        if (pending == null) {
            throw new IllegalArgumentException("登录已过期，请重新登录");
        }
        if (pending.expiresAt() <= System.currentTimeMillis()) {
            throw new IllegalArgumentException("登录已过期，请重新登录");
        }

        JsonNode token = exchangeToken(code, pending.codeVerifier());
        String idToken = token.path("id_token").asText("");
        if (idToken.isBlank()) {
            throw new IllegalStateException("ShyID 未返回 id_token");
        }
        JWTClaimsSet claims = verifyIdToken(idToken, pending.nonce());
        JsonNode userinfo = fetchUserinfo(token.path("access_token").asText(""));

        String sub = firstNonBlank(claims.getSubject(), userinfo.path("sub").asText(""));
        if (sub.isBlank()) {
            throw new IllegalStateException("ShyID 未返回用户标识");
        }
        String username = firstNonBlank(
                claimString(claims, "preferred_username"),
                userinfo.path("preferred_username").asText(""),
                userinfo.path("username").asText(""));
        String nickname = firstNonBlank(
                claimString(claims, "name"),
                userinfo.path("name").asText(""),
                userinfo.path("nickname").asText(""),
                username,
                sub);
        String avatar = firstNonBlank(
                claimString(claims, "picture"),
                userinfo.path("picture").asText(""),
                userinfo.path("avatar").asText(""));
        String email = firstNonBlank(
                claimString(claims, "email"),
                userinfo.path("email").asText(""));
        String roles = appRoles(claims, userinfo);

        ChatUserStore.ChatUser user = users.upsert(sub, username, nickname, avatar, email, roles);
        String sessionToken = createSession(sub);
        return new LoginResult(sessionToken, user, pending.redirectTo());
    }

    public String createSession(String sub) {
        String token = randomToken(32);
        sessions.put(token, new SessionEntry(sub, System.currentTimeMillis() + SESSION_TTL.toMillis()));
        purgeSessions();
        return token;
    }

    public String verifySession(String token) {
        if (token == null || token.isBlank()) return null;
        SessionEntry entry = sessions.get(token);
        if (entry == null) return null;
        if (entry.expiresAt() <= System.currentTimeMillis()) {
            sessions.remove(token);
            return null;
        }
        return entry.sub();
    }

    public void destroy(String token) {
        if (token != null) sessions.remove(token);
    }

    /** 从请求 Cookie 里解析当前登录用户的 sub；未登录返回 null。 */
    public String currentSub(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) return null;
        for (Cookie cookie : cookies) {
            if (SESSION_COOKIE.equals(cookie.getName())) {
                return verifySession(cookie.getValue());
            }
        }
        return null;
    }

    @Scheduled(fixedDelay = 600_000)
    public void purgeExpired() {
        purgeStates();
        purgeSessions();
    }

    // ------------------------------------------------------------------ 内部实现

    private JsonNode exchangeToken(String code, String verifier) {
        try {
            String form = "grant_type=" + enc("authorization_code")
                    + "&code=" + enc(code)
                    + "&redirect_uri=" + enc(properties.redirectUri())
                    + "&code_verifier=" + enc(verifier);
            String basic = Base64.getEncoder().encodeToString(
                    (properties.clientId() + ":" + properties.clientSecret())
                            .getBytes(StandardCharsets.UTF_8));
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(properties.issuerNormalized() + "/oauth2/token"))
                    .header("Authorization", "Basic " + basic)
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(form, StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                log.warn("[shyid] token exchange failed status={} body={}",
                        response.statusCode(), response.body());
                throw new IllegalStateException("ShyID 换取登录凭证失败");
            }
            JsonNode token = Json.tryParse(response.body());
            if (token == null) {
                throw new IllegalStateException("ShyID 换取登录凭证返回异常");
            }
            return token;
        } catch (IllegalStateException exception) {
            throw exception;
        } catch (Exception exception) {
            log.warn("[shyid] token exchange error: {}", exception.getMessage());
            throw new IllegalStateException("登录服务暂时不可用，请稍后再试");
        }
    }

    private JWTClaimsSet verifyIdToken(String idToken, String expectedNonce) {
        try {
            SignedJWT signed = SignedJWT.parse(idToken);
            JWKSource<SecurityContext> jwkSource = new RemoteJWKSet<>(
                    new java.net.URL(properties.issuerNormalized() + "/oauth2/jwks"));
            DefaultJWTProcessor<SecurityContext> processor = new DefaultJWTProcessor<>();
            processor.setJWSKeySelector(new JWSVerificationKeySelector<>(JWSAlgorithm.RS256, jwkSource));
            JWTClaimsSet claims = processor.process(signed, null);

            if (!properties.issuerNormalized().equals(
                    claims.getIssuer() == null ? "" : claims.getIssuer().replaceAll("/+$", ""))) {
                throw new IllegalStateException("id_token issuer 不匹配");
            }
            String nonce = claims.getStringClaim("nonce");
            if (nonce == null || !nonce.equals(expectedNonce)) {
                throw new IllegalStateException("id_token nonce 不匹配");
            }
            if (claims.getExpirationTime() != null
                    && claims.getExpirationTime().toInstant().isBefore(java.time.Instant.now().minusSeconds(60))) {
                throw new IllegalStateException("id_token 已过期");
            }
            return claims;
        } catch (IllegalStateException exception) {
            throw exception;
        } catch (Exception exception) {
            log.warn("[shyid] id_token verification failed: {}", exception.getMessage());
            throw new IllegalStateException("登录凭证校验失败，请重新登录");
        }
    }

    private JsonNode fetchUserinfo(String accessToken) {
        if (accessToken.isBlank()) {
            throw new IllegalStateException("ShyID 未返回访问令牌");
        }
        try {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(properties.issuerNormalized() + "/userinfo"))
                    .header("Authorization", "Bearer " + accessToken)
                    .GET()
                    .build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                log.warn("[shyid] userinfo fetch failed status={} body={}",
                        response.statusCode(), response.body());
                throw new IllegalStateException("获取 ShyID 用户资料失败");
            }
            JsonNode userinfo = Json.tryParse(response.body());
            if (userinfo == null || userinfo.path("sub").asText("").isBlank()) {
                throw new IllegalStateException("ShyID 用户资料返回异常");
            }
            return userinfo;
        } catch (IllegalStateException exception) {
            throw exception;
        } catch (Exception exception) {
            log.warn("[shyid] userinfo fetch error: {}", exception.getMessage());
            throw new IllegalStateException("获取 ShyID 用户资料失败，请稍后再试");
        }
    }

    private static String appRoles(JWTClaimsSet claims, JsonNode userinfo) {
        java.util.LinkedHashSet<String> roles = new java.util.LinkedHashSet<>();
        Object role = claims.getClaim("role");
        if (role != null && !String.valueOf(role).isBlank()) {
            roles.add(String.valueOf(role).trim().toUpperCase());
        }
        Object claim = claims.getClaim("app_roles");
        if (claim instanceof java.util.List<?> values) {
            for (Object value : values) {
                String item = value == null ? "" : String.valueOf(value).trim().toUpperCase();
                if (!item.isBlank()) roles.add(item);
            }
        }
        String textRole = userinfo.path("role").asText("");
        if (!textRole.isBlank()) {
            roles.add(textRole.trim().toUpperCase());
        }
        JsonNode node = userinfo.path("app_roles");
        if (node.isArray()) {
            node.forEach(item -> {
                String value = item.asText("").trim().toUpperCase();
                if (!value.isBlank()) roles.add(value);
            });
        }
        return roles.isEmpty() ? "USER" : String.join(",", roles);
    }
    private void requireEnabled() {
        if (!enabled()) {
            throw new IllegalStateException("ShyID 登录未配置（SHYID_ISSUER / SHYID_CLIENT_ID / SHYID_CLIENT_SECRET）");
        }
        if (!properties.callbackConfigured()) {
            throw new IllegalStateException("ShyID 回调地址未配置（SHYID_REDIRECT_URI）");
        }
    }

    private void purgeStates() {
        long now = System.currentTimeMillis();
        states.entrySet().removeIf(entry -> entry.getValue().expiresAt() <= now);
    }

    private void purgeSessions() {
        long now = System.currentTimeMillis();
        sessions.entrySet().removeIf(entry -> entry.getValue().expiresAt() <= now);
    }

    private static String randomToken(int byteLength) {
        byte[] bytes = new byte[byteLength];
        new SecureRandom().nextBytes(bytes);
        return base64Url(bytes);
    }

    private static String base64Url(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static byte[] sha256(byte[] input) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(input);
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }

    /** 仅允许站内相对路径，防止开放重定向。 */
    private static String safeRedirect(String target) {
        if (target == null || target.isBlank()) return "";
        String value = target.trim();
        if (value.startsWith("//") || !value.matches("^/[A-Za-z0-9/_\\.\\-?=&%]*$")) return "";
        return value;
    }

    private static String enc(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    /** getStringClaim 会抛受检异常，这里统一转空串。 */
    private static String claimString(JWTClaimsSet claims, String name) {
        Object value = claims.getClaim(name);
        return value == null ? "" : String.valueOf(value);
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) return value;
        }
        return "";
    }
}


