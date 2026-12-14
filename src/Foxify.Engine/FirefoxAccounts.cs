// Foxify — a client for the Firefox VPN network.
// Copyright (C) 2026 fusagein
//
// This program is free software: you can redistribute it and/or modify it under the
// terms of the GNU General Public License as published by the Free Software Foundation,
// either version 3 of the License, or (at your option) any later version.
//
// This program is distributed in the hope that it will be useful, but WITHOUT ANY
// WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A
// PARTICULAR PURPOSE. See the GNU General Public License for more details.
//
// You should have received a copy of the GNU General Public License along with this
// program. If not, see <https://www.gnu.org/licenses/>.

using System;
using System.Collections.Generic;
using System.Net;
using System.Net.Http;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Threading.Tasks;
using System.Threading;

namespace Foxify.Engine;

/// <summary>
/// Firefox Accounts sign-in, verification and OAuth token refresh.
/// Faithful C# port of the original Go client (same endpoints, same crypto).
/// </summary>
public sealed class FirefoxAccounts
{
    private const string ClientId = "5882386c6d801776";
    private const string Scope = "profile https://identity.mozilla.com/apps/vpn";
    private const string LoginUrl = "https://api.accounts.firefox.com/v1/account/login";
    private const string VerifyCodeUrl = "https://api.accounts.firefox.com/v1/session/verify_code";
    private const string TotpUrl = "https://api.accounts.firefox.com/v1/session/verify/totp";
    private const string AuthorizationUrl = "https://api.accounts.firefox.com/v1/oauth/authorization";
    private const string TokenUrl = "https://oauth.accounts.firefox.com/v1/token";
    private const string FallbackTokenUrl = "https://api.accounts.firefox.com/v1/oauth/token";
    private const string SessionDestroyUrl = "https://api.accounts.firefox.com/v1/session/destroy";

    private readonly Store _store;
    private readonly object _gate = new();
    private PendingLogin? _pending;
    private int _authEpoch;
    private readonly SemaphoreSlim _refreshGate = new(1, 1);

    private sealed record PendingLogin(string SessionToken, string Uid, string Email);

    /// <summary>
    /// The control-plane HTTP client, rebuilt when the upstream proxy setting changes.
    ///
    /// <c>UseProxy</c> stays <c>false</c> for a direct request — control-plane traffic
    /// must never go through the local tunnel or the Windows system proxy, which can both
    /// point back at Foxify. But an Iranian network needs one exception: Mozilla answers
    /// the Guardian token request with HTTP 451 while the MASQUE edges are reachable, so
    /// the user can name one upstream proxy (their own v2rayN / sing-box / another
    /// machine). When they do, <c>UseProxy</c> is <c>true</c> with a <see cref="WebProxy"/>
    /// built from that exact address and no other implicit proxy is consulted.
    ///
    /// The client is rebuilt rather than mutated because HttpClientHandler's proxy cannot
    /// be changed once a request has gone through it, and settings can be saved while
    /// the app is running.
    /// </summary>
    private HttpClient? _http;
    private string _httpProxyKey = "\u0000";

    public FirefoxAccounts(Store store)
    {
        _store = store;
    }

    /// <summary>The configured upstream proxy, or empty for a direct control plane.</summary>
    public string UpstreamProxy => _store.Settings.UpstreamProxy ?? "";

    internal HttpClient Http
    {
        get
        {
            var configured = UpstreamProxy.Trim();
            if (_http is not null && _httpProxyKey == configured) return _http;
            lock (_gate)
            {
                if (_http is not null && _httpProxyKey == configured) return _http;
                _http?.Dispose();
                var handler = new HttpClientHandler
                {
                    UseProxy = configured.Length > 0,
                    AllowAutoRedirect = false,
                    CookieContainer = new CookieContainer()
                };
                if (configured.Length > 0)
                {
                    var proxy = ParseProxy(configured);
                    handler.Proxy = proxy;
                }
                _http = new HttpClient(handler) { Timeout = TimeSpan.FromSeconds(60) };
                _httpProxyKey = configured;
                return _http;
            }
        }
    }

    /// <summary>
    /// Settings text -> <see cref="WebProxy"/>. <c>socks5://host:port</c> becomes a
    /// SOCKS5 proxy; <c>http://host:port</c> or bare <c>host:port</c> an HTTP proxy.
    /// Throws for malformed text so a typo is reported instead of being silently ignored.
    /// </summary>
    public static IWebProxy ParseProxy(string text)
    {
        if (!SettingsValidation.TryUpstreamProxy(text, out var uri) || uri is null)
            throw new Exception("Upstream proxy must be http://host:port or socks5://host:port.");
        var native = uri.Scheme == "socks5";
        var host = uri.Host.Trim('[', ']');
        var address = new Uri($"{(native ? "socks5" : "http")}://{host}:{uri.Port}");
        return new WebProxy(address) { BypassProxyOnLocal = false };
    }

    /// <summary>
    /// Invalidates the cached client so the next request picks up a freshly saved
    /// upstream proxy. Called after settings are saved.
    /// </summary>
    public void ReloadProxy()
    {
        lock (_gate)
        {
            _http?.Dispose();
            _http = null;
            _httpProxyKey = "\u0000";
        }
    }
    internal string UserAgent => string.IsNullOrWhiteSpace(_store.Settings.UserAgent)
        ? "MozillaVPN/2.24.0 (sys:windows 10.0)" : _store.Settings.UserAgent;

    private async Task<(string body, int status)> DoJsonAsync(
        string method, string url, object? body, IReadOnlyDictionary<string, string>? extra = null)
    {
        var payload = body is null ? null : JsonSerializer.Serialize(body);
        using var req = new HttpRequestMessage(new HttpMethod(method), url);
        req.Headers.TryAddWithoutValidation("User-Agent", UserAgent);
        req.Headers.TryAddWithoutValidation("Accept", "application/json");
        req.Headers.TryAddWithoutValidation("Accept-Encoding", "identity");
        if (payload is not null)
        {
            req.Content = new StringContent(payload, Encoding.UTF8, "application/json");
        }
        if (extra is not null)
            foreach (var kv in extra) req.Headers.TryAddWithoutValidation(kv.Key, kv.Value);

        using var resp = await Http.SendAsync(req).ConfigureAwait(false);
        var text = await resp.Content.ReadAsStringAsync().ConfigureAwait(false);
        var status = (int)resp.StatusCode;
        if (status >= 400)
        {
            string message = $"HTTP {status} from {new Uri(url).Host}";
            int errno = 0;
            try
            {
                using var doc = JsonDocument.Parse(text);
                if (doc.RootElement.TryGetProperty("message", out var m)) message = m.GetString() ?? message;
                if (doc.RootElement.TryGetProperty("errno", out var e)) errno = e.GetInt32();
            }
            catch { }
            if (status == 406) message = "Mozilla's bot protection rejected the request (HTTP 406). Try again on another network.";
            throw new ApiException(message, status, errno);
        }
        return (text, status);
    }

    // ------------------------------------------------------------------ login

    public async Task LoginAsync(string email, string password)
    {
        email = email.Trim();
        if (email.Length == 0 || password.Length == 0) throw new Exception("Email and password are required.");
        var pw = Crypto.AuthPw(email, password);

        string data;
        try
        {
            data = (await DoJsonAsync("POST", LoginUrl,
                new Dictionary<string, object> { ["email"] = email, ["authPW"] = pw, ["verificationMethod"] = "email-2fa" })).body;
        }
        catch (ApiException ex) when (ex.Errno == 107)
        {
            data = (await DoJsonAsync("POST", LoginUrl,
                new Dictionary<string, object> { ["email"] = email, ["authPW"] = pw })).body;
        }
        catch (ApiException ex) when (ex.Errno is 104 or 138)
        {
            throw new Exception("This Firefox account is not verified yet – confirm the e-mail and try again.");
        }
        catch (ApiException ex) when (ex.Errno == 127 || ex.Status is 401 or 400)
        {
            throw new Exception("Wrong e-mail or password.");
        }

        using var doc = JsonDocument.Parse(data);
        var root = doc.RootElement;
        string session = Str(root, "sessionToken");
        if (session.Length == 0) throw new Exception("Firefox Accounts returned no session token.");

        lock (_gate) _pending = new PendingLogin(session, Str(root, "uid"), email);

        bool verified = root.TryGetProperty("verified", out var v) && v.GetBoolean();
        if (!verified)
        {
            var method = Str(root, "verificationMethod").ToLowerInvariant().Contains("totp") ? "totp" : "email";
            throw new VerificationRequiredException(method);
        }
        await FinishLoginAsync();
    }

    public async Task VerifyEmailCodeAsync(string code) => await VerifyAsync(code, false);
    public async Task VerifyTotpCodeAsync(string code) => await VerifyAsync(code, true);

    private async Task VerifyAsync(string code, bool totp)
    {
        var pending = GetPending();
        if (code.Trim().Length == 0) throw new Exception("Enter the code from the e-mail.");
        var (id, key) = Crypto.HawkCredentials(pending.SessionToken);
        object body = totp
            ? new Dictionary<string, object> { ["code"] = code.Trim(), ["service"] = "sync" }
            : new Dictionary<string, object> { ["code"] = code.Trim() };
        var url = totp ? TotpUrl : VerifyCodeUrl;
        var payload = JsonSerializer.Serialize(body);
        var hawk = Crypto.HawkHeader("POST", url, id, key, Encoding.UTF8.GetBytes(payload));
        try
        {
            await DoJsonAsync("POST", url, body, new Dictionary<string, string> { ["Authorization"] = hawk });
        }
        catch (ApiException ex) { throw new Exception("The code was rejected: " + ex.Message); }
        await FinishLoginAsync();
    }

    private PendingLogin GetPending()
    {
        lock (_gate) return _pending ?? throw new Exception("No sign-in is in progress – start again.");
    }

    private async Task FinishLoginAsync()
    {
        var pending = GetPending();
        var (id, key) = Crypto.HawkCredentials(pending.SessionToken);
        var tokens = await TokensFromSessionAsync(pending.SessionToken, id, key);
        await DestroySessionAsync(id, key);

        _store.SaveAuth(new AuthData
        {
            AccessToken = tokens.AccessToken,
            RefreshToken = tokens.RefreshToken,
            ExpiresAt = DateTimeOffset.UtcNow.ToUnixTimeSeconds() + (tokens.ExpiresIn > 0 ? tokens.ExpiresIn : 86400),
            Email = pending.Email,
            Uid = pending.Uid,
            Unlimited = _store.Auth.Unlimited
        });
        lock (_gate) _pending = null;
    }

    private async Task<TokenResponse> TokensFromSessionAsync(string session, string id, byte[] key)
    {
        var body = new Dictionary<string, object>
        {
            ["client_id"] = ClientId, ["grant_type"] = "fxa-credentials",
            ["scope"] = Scope, ["access_type"] = "offline"
        };
        var payload = JsonSerializer.Serialize(body);
        try
        {
            var hawk = Crypto.HawkHeader("POST", FallbackTokenUrl, id, key, Encoding.UTF8.GetBytes(payload));
            var (text, _) = await DoJsonAsync("POST", FallbackTokenUrl, body,
                new Dictionary<string, string> { ["Authorization"] = hawk });
            var t = ParseTokens(text);
            if (t.AccessToken.Length > 0) return t;
        }
        catch { /* fall back to the browser-style PKCE exchange */ }
        return await ExchangeSessionForTokensAsync(id, key);
    }

    private async Task<TokenResponse> ExchangeSessionForTokensAsync(string id, byte[] key)
    {
        var verifier = B64Url(RandomNumberGenerator.GetBytes(32));
        var challenge = B64Url(SHA256.HashData(Encoding.UTF8.GetBytes(verifier)));
        var state = B64Url(RandomNumberGenerator.GetBytes(16));
        var authBody = new Dictionary<string, object>
        {
            ["client_id"] = ClientId, ["response_type"] = "code", ["scope"] = Scope,
            ["state"] = state, ["access_type"] = "offline",
            ["code_challenge"] = challenge, ["code_challenge_method"] = "S256"
        };
        var payload = JsonSerializer.Serialize(authBody);
        var hawk = Crypto.HawkHeader("POST", AuthorizationUrl, id, key, Encoding.UTF8.GetBytes(payload));
        var (text, _) = await DoJsonAsync("POST", AuthorizationUrl, authBody,
            new Dictionary<string, string> { ["Authorization"] = hawk });
        using var doc = JsonDocument.Parse(text);
        var code = Str(doc.RootElement, "code");
        var gotState = Str(doc.RootElement, "state");
        if (code.Length == 0 || gotState != state) throw new Exception("Invalid OAuth authorization response.");

        return await ExchangeTokenAsync(new Dictionary<string, object>
        {
            ["client_id"] = ClientId, ["grant_type"] = "authorization_code",
            ["code"] = code, ["code_verifier"] = verifier
        });
    }

    private async Task<TokenResponse> ExchangeTokenAsync(Dictionary<string, object> body)
    {
        string text;
        try { text = (await DoJsonAsync("POST", TokenUrl, body)).body; }
        catch (ApiException ex) when (ex.Status == 406 || ex.Status >= 500)
        { text = (await DoJsonAsync("POST", FallbackTokenUrl, body)).body; }
        var t = ParseTokens(text);
        if (t.AccessToken.Length == 0) throw new Exception("OAuth token response is missing the access token.");
        return t;
    }

    private async Task DestroySessionAsync(string id, byte[] key)
    {
        try
        {
            var payload = Encoding.UTF8.GetBytes("{}");
            var hawk = Crypto.HawkHeader("POST", SessionDestroyUrl, id, key, payload);
            using var req = new HttpRequestMessage(HttpMethod.Post, SessionDestroyUrl);
            req.Headers.TryAddWithoutValidation("User-Agent", UserAgent);
            req.Headers.TryAddWithoutValidation("Authorization", hawk);
            req.Content = new StringContent("{}", Encoding.UTF8, "application/json");
            using var resp = await Http.SendAsync(req);
        }
        catch { }
    }

    // ------------------------------------------------------------- token reuse

    public async Task<string> AccessTokenAsync(bool force = false)
    {
        await _refreshGate.WaitAsync();
        try
        {
            string refreshToken;
            int epoch;
            lock (_gate)
            {
                var auth = _store.Auth;
                var now = DateTimeOffset.UtcNow.ToUnixTimeSeconds();
                if (auth.AccessToken.Length == 0 && auth.RefreshToken.Length == 0) throw new AccountSessionException("Not signed in.");
                if (!force && auth.AccessToken.Length > 0 && now < auth.ExpiresAt - 120) return auth.AccessToken;
                if (auth.RefreshToken.Length == 0)
                {
                    if (auth.AccessToken.Length > 0 && now < auth.ExpiresAt) return auth.AccessToken;
                    throw new AccountSessionException("Session expired – sign in again.");
                }
                refreshToken = auth.RefreshToken;
                epoch = _authEpoch;
            }
            try
            {
                var tokens = await ExchangeTokenAsync(new Dictionary<string, object>
                {
                    ["client_id"] = ClientId, ["grant_type"] = "refresh_token",
                    ["refresh_token"] = refreshToken, ["scope"] = Scope
                });
                lock (_gate)
                {
                    if (epoch != _authEpoch) throw new OperationCanceledException("Account changed during token refresh.");
                    var previous = _store.Auth;
                    var refreshed = new AuthData { AccessToken = tokens.AccessToken,
                        RefreshToken = tokens.RefreshToken.Length > 0 ? tokens.RefreshToken : refreshToken,
                        ExpiresAt = DateTimeOffset.UtcNow.ToUnixTimeSeconds() + (tokens.ExpiresIn > 0 ? tokens.ExpiresIn : 86400),
                        Email = previous.Email, Uid = previous.Uid, Unlimited = previous.Unlimited,
                        QuotaMax = previous.QuotaMax, QuotaLeft = previous.QuotaLeft };
                    _store.SaveAuth(refreshed);
                    return refreshed.AccessToken;
                }
            }
            catch (ApiException ex) when (ex.Status is 400 or 401 or 403)
            {
                lock (_gate) { if (epoch == _authEpoch) _store.ClearAuth(); }
                throw new AccountSessionException("The Firefox session was revoked – sign in again.");
            }
        }
        finally { _refreshGate.Release(); }
    }

    public void Logout()
    {
        string refreshToken;
        lock (_gate)
        {
            _authEpoch++;
            refreshToken = _store.Auth.RefreshToken;
            _store.ClearAuth();
        }
        try
        {
            if (refreshToken.Length > 0)
            {
                var body = JsonSerializer.Serialize(new Dictionary<string, object>
                {
                    ["client_id"] = ClientId, ["token_type_hint"] = "refresh_token", ["token"] = refreshToken
                });
                using var req = new HttpRequestMessage(HttpMethod.Post, "https://api.accounts.firefox.com/v1/oauth/destroy");
                req.Headers.TryAddWithoutValidation("User-Agent", UserAgent);
                req.Content = new StringContent(body, Encoding.UTF8, "application/json");
                using var _ = Http.Send(req);
            }
        }
        catch { }
    }

    private sealed record TokenResponse(string AccessToken, string RefreshToken, long ExpiresIn);

    private static TokenResponse ParseTokens(string text)
    {
        using var doc = JsonDocument.Parse(text);
        var r = doc.RootElement;
        return new TokenResponse(Str(r, "access_token"), Str(r, "refresh_token"), Num(r, "expires_in"));
    }

    private static string Str(JsonElement e, string name) =>
        e.TryGetProperty(name, out var v) && v.ValueKind == JsonValueKind.String ? v.GetString() ?? "" : "";

    private static long Num(JsonElement e, string name) =>
        e.TryGetProperty(name, out var v) && v.ValueKind == JsonValueKind.Number ? v.GetInt64() : 0;

    private static string B64Url(byte[] bytes) =>
        Convert.ToBase64String(bytes).TrimEnd('=').Replace('+', '-').Replace('/', '_');
}
