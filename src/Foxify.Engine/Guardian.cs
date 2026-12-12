using System;
using System.Net.Http;
using System.Text.Json;
using System.Threading.Tasks;

namespace Foxify.Engine;

/// <summary>Guardian: turns a Firefox Account token into a MASQUE proxy pass.</summary>
public sealed class Guardian
{
    private const string Endpoint = "https://vpn.mozilla.org";
    private readonly FirefoxAccounts _fxa;

    public Guardian(FirefoxAccounts fxa) => _fxa = fxa;

    private async Task<(string body, int status, HttpResponseMessage resp)> DoAsync(string method, string url, string token)
    {
        using var req = new HttpRequestMessage(new HttpMethod(method), url);
        req.Headers.TryAddWithoutValidation("User-Agent", _fxa.UserAgent);
        req.Headers.TryAddWithoutValidation("Accept", "application/json");
        req.Headers.TryAddWithoutValidation("Accept-Encoding", "identity");
        req.Headers.TryAddWithoutValidation("Cache-Control", "max-age=0");
        req.Headers.TryAddWithoutValidation("Content-Type", "application/json");
        req.Headers.TryAddWithoutValidation("Authorization", "Bearer " + token);
        if (method == "POST") req.Content = new StringContent("", System.Text.Encoding.UTF8, "application/json");
        var resp = await _fxa.Http.SendAsync(req).ConfigureAwait(false);
        try { var body = await resp.Content.ReadAsStringAsync().ConfigureAwait(false); return (body, (int)resp.StatusCode, resp); }
        catch { resp.Dispose(); throw; }
    }

    public async Task<ProxyPass> FetchProxyPassAsync()
    {
        var token = await _fxa.AccessTokenAsync().ConfigureAwait(false);
        try { return await FetchPassAsync(token).ConfigureAwait(false); }
        catch (TokenRejectedException)
        {
            token = await _fxa.AccessTokenAsync(true).ConfigureAwait(false);
            try { return await FetchPassAsync(token).ConfigureAwait(false); }
            catch (TokenRejectedException)
            {
                await ActivateAsync(token).ConfigureAwait(false);
                try { return await FetchPassAsync(token).ConfigureAwait(false); }
                catch (TokenRejectedException) { throw new GuardianAuthorizationException("Guardian rejected the refreshed account token."); }
            }
        }
    }

    private async Task<ProxyPass> FetchPassAsync(string token)
    {
        var (body, status, resp) = await DoAsync("GET", Endpoint + "/api/v1/fpn/token", token).ConfigureAwait(false);
        using var response = resp;
        if (status is 401 or 403) throw new TokenRejectedException();
        if (status == 429)
        {
            var remaining = HeaderLong(resp, "X-Quota-Remaining", "Quota-Remaining");
            var retry = resp.Headers.RetryAfter?.Delta;
            if (retry is null && resp.Headers.RetryAfter?.Date is DateTimeOffset date) retry = date - DateTimeOffset.UtcNow;
            throw new GuardianRequestException(remaining == 0 ? "Firefox VPN data allowance may be exhausted or Guardian rate-limited the request." : "Guardian rate-limited the request.", status, retry);
        }
        if (status != 200) throw new GuardianRequestException($"Could not obtain a proxy pass (HTTP {status})", status);

        using var doc = JsonDocument.Parse(body);
        var root = doc.RootElement;
        var jwt = Str(root, "token");
        if (string.IsNullOrWhiteSpace(jwt)) throw new Exception("The proxy pass response contained an empty token.");
        var expires = Num(root, "expires_at");
        if (expires > 100_000_000_000L) expires /= 1000;
        if (long.TryParse(Crypto.JwtExpiry(jwt), out var jwtExpiry) && jwtExpiry > 0) expires = jwtExpiry;
        return new ProxyPass { Token = jwt, ExpiresAt = expires };
    }

    private async Task ActivateAsync(string token)
    {
        var (_, status, resp) = await DoAsync("POST", Endpoint + "/api/v1/fpn/activate", token).ConfigureAwait(false);
        using var response = resp;
        if (status is 401 or 403) throw new GuardianAuthorizationException("Guardian activation was rejected.");
        if (status != 200) throw new GuardianRequestException($"Activation failed (HTTP {status})", status);
    }

    public async Task<Entitlement> EntitlementAsync()
    {
        var ent = new Entitlement();
        try
        {
            var token = await _fxa.AccessTokenAsync().ConfigureAwait(false);
            try { await FetchProxyPassAsync().ConfigureAwait(false); ent.HasQuota = true; } catch { }
            var (body, status, resp) = await DoAsync("GET", Endpoint + "/api/v1/fpn/status", token).ConfigureAwait(false);
            using var response = resp;
            if (status != 200) return ent;
            using var doc = JsonDocument.Parse(body);
            ent.MaxBytes = Num(doc.RootElement, "max_bytes");
            ent.QuotaRemaining = Num(doc.RootElement, "quota_remaining");
            ent.LimitedBandwidth = doc.RootElement.TryGetProperty("limited_bandwidth", out var lb) && lb.GetBoolean();
            ent.HasQuota = doc.RootElement.TryGetProperty("has_quota", out var hq) && hq.GetBoolean();
        }
        catch { }
        return ent;
    }

    private static long HeaderLong(HttpResponseMessage resp, params string[] names)
    {
        foreach (var n in names)
            if (resp.Headers.TryGetValues(n, out var vals))
                foreach (var v in vals)
                    if (long.TryParse(v.Trim(), out var x)) return x;
        return -1;
    }

    private static string Str(JsonElement e, string n) =>
        e.TryGetProperty(n, out var v) && v.ValueKind == JsonValueKind.String ? v.GetString() ?? "" : "";

    private static long Num(JsonElement e, string n) =>
        e.TryGetProperty(n, out var v) && v.ValueKind == JsonValueKind.Number ? v.GetInt64() : 0;

    private sealed class TokenRejectedException : Exception { }
}
