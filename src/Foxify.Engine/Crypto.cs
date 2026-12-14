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
using System.Security.Cryptography;
using System.Text;

namespace Foxify.Engine;

/// <summary>
/// Firefox Accounts crypto: quickStretch + HKDF + Hawk request signing.
/// Ported byte-for-byte from the original Go implementation.
/// </summary>
internal static class Crypto
{
    public const string Picl = "identity.mozilla.com/picl/v1/";

    public static byte[] Hmac(byte[] key, byte[] data)
    {
        using var h = new HMACSHA256(key);
        return h.ComputeHash(data);
    }

    public static byte[] Hkdf(byte[] ikm, byte[] salt, string info, int length)
    {
        var prk = Hmac(salt, ikm);
        var output = new byte[length];
        var prev = Array.Empty<byte>();
        var inf = Encoding.UTF8.GetBytes(info);
        byte counter = 1;
        int pos = 0;
        while (pos < length)
        {
            var buf = new byte[prev.Length + inf.Length + 1];
            Buffer.BlockCopy(prev, 0, buf, 0, prev.Length);
            Buffer.BlockCopy(inf, 0, buf, prev.Length, inf.Length);
            buf[^1] = counter;
            prev = Hmac(prk, buf);
            var n = Math.Min(prev.Length, length - pos);
            Array.Copy(prev, 0, output, pos, n);
            pos += n;
            counter++;
        }
        return output;
    }

    public static string AuthPw(string email, string password)
    {
        var salt = Encoding.UTF8.GetBytes(Picl + "quickStretch:" + email);
        var stretched = Rfc2898DeriveBytes.Pbkdf2(
            Encoding.UTF8.GetBytes(password), salt, 1000, HashAlgorithmName.SHA256, 32);
        var authPw = Hkdf(stretched, new byte[] { 0x00 }, Picl + "authPW", 32);
        return Convert.ToHexString(authPw).ToLowerInvariant();
    }

    public static (string id, byte[] key) HawkCredentials(string sessionTokenHex)
    {
        var raw = Convert.FromHexString(sessionTokenHex.Trim());
        var expanded = Hkdf(raw, new byte[32], Picl + "sessionToken", 64);
        var id = Convert.ToHexString(expanded[..32]).ToLowerInvariant();
        return (id, expanded[32..]);
    }

    public static string HawkHeader(string method, string rawUrl, string tokenId, byte[] key, byte[]? body)
    {
        var uri = new Uri(rawUrl);
        var ts = DateTimeOffset.UtcNow.ToUnixTimeSeconds();
        var nonceBytes = RandomNumberGenerator.GetBytes(6);
        var nonce = Convert.ToBase64String(nonceBytes).TrimEnd('=').Replace('+', '-').Replace('/', '_');

        string payloadHash = "";
        if (body is { Length: > 0 })
        {
            var prefix = Encoding.UTF8.GetBytes("hawk.1.payload\napplication/json\n");
            var material = new byte[prefix.Length + body.Length + 1];
            Buffer.BlockCopy(prefix, 0, material, 0, prefix.Length);
            Buffer.BlockCopy(body, 0, material, prefix.Length, body.Length);
            material[^1] = (byte)'\n';
            payloadHash = Convert.ToBase64String(SHA256.HashData(material));
        }

        var path = uri.AbsolutePath;
        if (uri.Query.Length > 0) path += uri.Query;
        var port = uri.IsDefaultPort ? (uri.Scheme == "https" ? "443" : "80") : uri.Port.ToString();
        var normalized = $"hawk.1.header\n{ts}\n{nonce}\n{method.ToUpperInvariant()}\n{path}\n{uri.Host}\n{port}\n{payloadHash}\n\n";
        var mac = Convert.ToBase64String(Hmac(key, Encoding.UTF8.GetBytes(normalized)));
        var header = $"Hawk id=\"{tokenId}\", ts=\"{ts}\", nonce=\"{nonce}\", mac=\"{mac}\"";
        if (payloadHash.Length > 0) header += $", hash=\"{payloadHash}\"";
        return header;
    }

    public static string JwtExpiry(string token)
    {
        try
        {
            var parts = token.Split('.');
            if (parts.Length < 2) return "";
            var payload = parts[1].Replace('-', '+').Replace('_', '/');
            payload += new string('=', (4 - payload.Length % 4) % 4);
            var json = Encoding.UTF8.GetString(Convert.FromBase64String(payload));
            using var doc = System.Text.Json.JsonDocument.Parse(json);
            if (doc.RootElement.TryGetProperty("exp", out var exp)) return exp.GetInt64().ToString();
        }
        catch { }
        return "";
    }
}
