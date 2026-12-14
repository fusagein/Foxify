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
using System.IO;
using System.Linq;
using System.Net;
using System.Security.Cryptography;
using System.Text.Json;
using System.Threading;
using System.Threading.Tasks;

namespace Foxify.Engine;

// A future publisher must ship its own authenticated endpoint and pinned public
// key. No repository, key, network access, install or replacement is enabled yet.
public static class UpdateAvailability
{
    public static bool IsConfigured => false;
    public static string CurrentVersion => typeof(UpdateAvailability).Assembly.GetName().Version?.ToString(3) ?? "unknown";
}

public sealed record VerifiedUpdate(Version Version, Uri DownloadUri, long Size, byte[] Sha256);

public static class UpdateSecurity
{
    public const int MaxManifestBytes = 32 * 1024;
    public const long MaxExecutableBytes = 300L * 1024 * 1024;

    // Sign the raw UTF-8 payload bytes using RSA-PSS/SHA256. Parsing happens only
    // after signature verification. The pinned key is supplied by the application,
    // never by the update server. Hosts are an exact application-owned allowlist.
    public static VerifiedUpdate VerifyManifest(byte[] payload, byte[] signature, RSA trustedKey, Version current, string[] allowedHosts)
    {
        if (payload is null || payload.Length == 0 || payload.Length > MaxManifestBytes) throw new InvalidDataException("Invalid manifest size.");
        if (trustedKey is null || trustedKey.KeySize < 2048) throw new InvalidDataException("A pinned RSA key of at least 2048 bits is required.");
        if (signature is null || signature.Length != trustedKey.KeySize / 8 || !trustedKey.VerifyData(payload, signature, HashAlgorithmName.SHA256, RSASignaturePadding.Pss))
            throw new InvalidDataException("Update signature is invalid.");
        using var doc = JsonDocument.Parse(payload, new JsonDocumentOptions { MaxDepth = 4 });
        if (doc.RootElement.ValueKind != JsonValueKind.Object) throw new InvalidDataException("Manifest must be an object.");
        var props = doc.RootElement.EnumerateObject().ToArray();
        var names = new[] { "version", "platform", "url", "size", "sha256" };
        if (props.Length != names.Length || props.Select(p => p.Name).Distinct(StringComparer.Ordinal).Count() != names.Length || props.Any(p => !names.Contains(p.Name, StringComparer.Ordinal)))
            throw new InvalidDataException("Unexpected or duplicate manifest fields.");
        var root = doc.RootElement;
        var versionText = root.GetProperty("version").GetString();
        if (versionText is null || versionText.Length > 32 || !Version.TryParse(versionText, out var version) || version.Build < 0 || version.Revision >= 0 || version <= current)
            throw new InvalidDataException("Version is invalid or not newer.");
        if (root.GetProperty("platform").GetString() != "win-x64") throw new InvalidDataException("Incorrect platform.");
        var url = root.GetProperty("url").GetString();
        if (url is null || url.Length > 2048 || !Uri.TryCreate(url, UriKind.Absolute, out var uri) || uri.Scheme != Uri.UriSchemeHttps || !uri.IsDefaultPort || uri.UserInfo.Length != 0 || uri.Fragment.Length != 0 || IPAddress.TryParse(uri.Host, out _) || !allowedHosts.Any(h => string.Equals(h, uri.IdnHost, StringComparison.OrdinalIgnoreCase)))
            throw new InvalidDataException("Untrusted download URL.");
        if (!root.GetProperty("size").TryGetInt64(out var size) || size < 1 || size > MaxExecutableBytes) throw new InvalidDataException("Invalid update size.");
        var hash = root.GetProperty("sha256").GetString();
        if (hash is null || hash.Length != 64 || !hash.All(Uri.IsHexDigit)) throw new InvalidDataException("Invalid update digest.");
        return new VerifiedUpdate(version, uri, size, Convert.FromHexString(hash));
    }

    // Stages a candidate, but deliberately never starts, replaces, or installs it.
    // The transport must enforce HTTPS, allowlisted redirects and bounded timeouts.
    public static async Task<string> StageAsync(Stream source, VerifiedUpdate update, string stagingDirectory, CancellationToken cancellationToken)
    {
        if (update.Size is < 1 or > MaxExecutableBytes || update.Sha256.Length != 32) throw new InvalidDataException("Invalid update metadata.");
        Directory.CreateDirectory(stagingDirectory);
        var path = Path.Combine(stagingDirectory, "foxify-" + Guid.NewGuid().ToString("N") + ".download");
        try
        {
            await using var output = new FileStream(path, FileMode.CreateNew, FileAccess.Write, FileShare.None, 81920, true);
            using var hash = IncrementalHash.CreateHash(HashAlgorithmName.SHA256);
            var buffer = new byte[81920]; long total = 0;
            while (true)
            {
                var count = await source.ReadAsync(buffer.AsMemory(), cancellationToken);
                if (count == 0) break;
                total += count;
                if (total > update.Size) throw new InvalidDataException("Download exceeds declared size.");
                hash.AppendData(buffer, 0, count);
                await output.WriteAsync(buffer.AsMemory(0, count), cancellationToken);
            }
            if (total != update.Size || !CryptographicOperations.FixedTimeEquals(hash.GetHashAndReset(), update.Sha256)) throw new InvalidDataException("Update size or SHA-256 mismatch.");
            await output.FlushAsync(cancellationToken);
            return path;
        }
        catch { try { File.Delete(path); } catch { } throw; }
    }
}
