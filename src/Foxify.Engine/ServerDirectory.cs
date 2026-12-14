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
using System.IO;
using System.Linq;
using System.Net.Http;
using System.Text.Json;
using System.Threading.Tasks;

namespace Foxify.Engine;

/// <summary>Mozilla's Remote Settings VPN edge directory, with a cached + offline fallback.</summary>
public sealed class ServerDirectory
{
    private const string Url =
        "https://firefox.settings.services.mozilla.com/v1/buckets/main/collections/vpn-serverlist/records";

    private readonly string _dataDir;
    private readonly HttpClient _http = new() { Timeout = TimeSpan.FromSeconds(30) };
    private readonly object _gate = new();
    private List<VpnCountry> _countries = new();

    public ServerDirectory(string dataDir, bool allowDemo = false)
    {
        _dataDir = dataDir;
        LoadCached();
        // Offline demo data only for UI preview / screenshots; a real client
        // always uses the cached or freshly downloaded Mozilla directory.
        if (allowDemo && _countries.Count == 0)
            _countries = DemoCountries();
    }

    public IReadOnlyList<VpnCountry> Countries { get { lock (_gate) return _countries; } }

    /// <summary>
    /// Fills the directory with the bundled sample set. Only the offline showcase renderer
    /// calls this; the shipping client always uses the cached or freshly downloaded
    /// Mozilla directory, so no invented location is ever shown to a user.
    /// </summary>
    public void SeedDemoDirectory()
    {
        lock (_gate) { if (_countries.Count == 0) _countries = DemoCountries(); }
    }
    public string LastError { get; private set; } = "";

    public async Task<bool> RefreshAsync(string userAgent)
    {
        try
        {
            using var req = new HttpRequestMessage(HttpMethod.Get, Url);
            req.Headers.TryAddWithoutValidation("User-Agent", userAgent);
            req.Headers.TryAddWithoutValidation("Accept", "application/json");
            using var resp = await _http.SendAsync(req).ConfigureAwait(false);
            if (!resp.IsSuccessStatusCode) throw new Exception($"server directory request failed with HTTP {(int)resp.StatusCode}");
            var json = await resp.Content.ReadAsStringAsync().ConfigureAwait(false);
            var parsed = Parse(json);
            if (parsed.Count == 0) throw new Exception("the server directory contains no locations");
            lock (_gate) _countries = parsed;
            try { File.WriteAllText(Path.Combine(_dataDir, "serverlist.json"), JsonSerializer.Serialize(new { fetched_at = DateTime.UtcNow, countries = parsed })); } catch { }
            LastError = "";
            return true;
        }
        catch (Exception ex) { LastError = ex.Message; return false; }
    }

    private void LoadCached()
    {
        try
        {
            var path = Path.Combine(_dataDir, "serverlist.json");
            if (!File.Exists(path)) return;
            using var doc = JsonDocument.Parse(File.ReadAllText(path));
            if (!doc.RootElement.TryGetProperty("countries", out var arr)) return;
            var list = JsonSerializer.Deserialize<List<VpnCountry>>(arr.GetRawText(),
                new JsonSerializerOptions { PropertyNameCaseInsensitive = true });
            if (list is { Count: > 0 }) _countries = list;
        }
        catch { }
    }

    private static List<VpnCountry> Parse(string json)
    {
        using var doc = JsonDocument.Parse(json);
        if (!doc.RootElement.TryGetProperty("data", out var data)) return new();
        var byCode = new Dictionary<string, VpnCountry>(StringComparer.OrdinalIgnoreCase);
        var seen = new Dictionary<string, HashSet<string>>();

        foreach (var rec in data.EnumerateArray())
        {
            var body = rec;
            if (rec.TryGetProperty("country", out var country) && country.ValueKind == JsonValueKind.Object)
                body = country;
            var code = Str(body, "code").Trim().ToUpperInvariant();
            var name = Str(body, "name").Trim();
            if (name is "Recomended" or "Recommended") name = "Recommended";
            if (code.Length == 0 || name == "CatchAll Anycast") continue;
            if (!byCode.TryGetValue(code, out var c))
            {
                c = new VpnCountry { Name = name, Code = code };
                byCode[code] = c;
                seen[code] = new HashSet<string>();
            }
            if (!body.TryGetProperty("cities", out var cities)) continue;
            foreach (var cityEl in cities.EnumerateArray())
            {
                var cityCode = Str(cityEl, "code").Trim().ToUpperInvariant();
                if (cityCode.Length == 0) continue;
                var city = c.Cities.FirstOrDefault(x => x.Code == cityCode);
                if (city is null)
                {
                    city = new VpnCity { Name = Str(cityEl, "name"), Code = cityCode };
                    c.Cities.Add(city);
                }
                if (!cityEl.TryGetProperty("servers", out var servers)) continue;
                foreach (var srv in servers.EnumerateArray())
                {
                    var host = Str(srv, "hostname");
                    var port = Num(srv, "port");
                    var key = host.ToLowerInvariant() + ":" + port;
                    if (!seen[code].Add(key)) continue;
                    var node = new VpnServer
                    {
                        Hostname = host, Port = port,
                        Quarantined = srv.TryGetProperty("quarantined", out var q) && q.GetBoolean()
                    };
                    if (srv.TryGetProperty("protocols", out var protos))
                        foreach (var p in protos.EnumerateArray())
                            node.Protocols.Add(new VpnProtocol { Name = Str(p, "name"), Host = Str(p, "host"), Port = Num(p, "port") });
                    city.Servers.Add(node);
                }
            }
        }

        var result = byCode.Values.Where(c => c.Cities.Count > 0).ToList();
        foreach (var c in result) c.Cities = c.Cities.OrderBy(x => x.Name).ToList();
        return result.OrderBy(c => c.Code == "REC" ? 0 : 1).ThenBy(c => c.Name).ToList();
    }

    public async Task<Candidate?> PickAsync(string countryCode, string cityCode) =>
        (await PickCandidatesAsync(countryCode, cityCode)).FirstOrDefault();

    public static async Task<List<Candidate>> RankCandidatesAsync(List<Candidate> candidates, Func<string, int, Task<long>> probe)
    {
        var sample = candidates.Take(8).ToList();
        var measurements = await Task.WhenAll(sample.Select(async (candidate, index) =>
            (candidate, index, ms: await probe(candidate.Host, candidate.Port))));
        return measurements.OrderBy(x => x.ms < 0 ? long.MaxValue : x.ms).ThenBy(x => x.index).Select(x => x.candidate).ToList();
    }

    public async Task<List<Candidate>> PickCandidatesAsync(string countryCode, string cityCode)
    {
        var candidates = new List<Candidate>();
        foreach (var c in Countries)
        {
            if (!string.Equals(c.Code, countryCode, StringComparison.OrdinalIgnoreCase)) continue;
            foreach (var city in c.Cities)
            {
                if (cityCode.Length > 0 && !string.Equals(city.Code, cityCode, StringComparison.OrdinalIgnoreCase)) continue;
                foreach (var s in city.Servers)
                {
                    if (s.Quarantined) continue;
                    var (host, port, ok) = ConnectTarget(s);
                    if (!ok) continue;
                    candidates.Add(new Candidate
                    {
                        Host = host, Port = port, CountryCode = c.Code, CountryName = c.Name,
                        CityCode = city.Code, CityName = city.Name
                    });
                }
            }
        }
        if (candidates.Count == 0) return candidates;
        if (Environment.GetEnvironmentVariable("FOXY_PREVIEW") == "1") return candidates.Take(8).ToList();
        // Concurrent TCP measurements are only a heuristic, not proof the VPN works.
        return await RankCandidatesAsync(candidates, Latency.TcpAsync).ConfigureAwait(false);
    }

    public static (string host, int port, bool ok) ConnectTarget(VpnServer s)
    {
        foreach (var p in s.Protocols)
        {
            if (p.Name != "connect") continue;
            var host = string.IsNullOrEmpty(p.Host) ? s.Hostname : p.Host;
            var port = p.Port == 0 ? s.Port : p.Port;
            if (host.Length > 0 && port is > 0 and < 65536) return (host, port, true);
        }
        if (s.Protocols.Count == 0 && s.Hostname.Length > 0 && s.Port > 0) return (s.Hostname, s.Port, true);
        return ("", 0, false);
    }

    public List<ServerRow> Rows()
    {
        var rows = new List<ServerRow>
        {
            new() { Id = "auto", Name = "Fastest available", Sub = "", Code = "AUTO", Ping = "—", IsAuto = true }
        };
        // The REC record is covered by "Fastest available", and a country whose only city has
        // the same name gets a single row. Rows carry no captions.
        foreach (var c in Countries)
        {
            if (c.Code == CoreConfig.RecommendedCode) continue;
            var nodes = c.Cities.Sum(city => city.Servers.Count(s => !s.Quarantined && ConnectTarget(s).ok));
            if (nodes == 0) continue;
            rows.Add(new ServerRow
            {
                Id = c.Code, Name = c.Name, Sub = "", Code = c.Code.Length > 3 ? c.Code[..3] : c.Code,
                CountryCode = c.Code, Nodes = nodes
            });
            foreach (var city in c.Cities)
            {
                if (string.Equals(city.Name, c.Name, StringComparison.OrdinalIgnoreCase)) continue;
                var n = city.Servers.Count(s => !s.Quarantined && ConnectTarget(s).ok);
                if (n == 0) continue;
                rows.Add(new ServerRow
                {
                    Id = c.Code + "/" + city.Code, Name = city.Name, Sub = "",
                    Code = string.Concat(city.Name.Split(' ').Where(w => w.Length > 0).Select(w => w[0])).ToUpperInvariant(),
                    CountryCode = c.Code, CityCode = city.Code, IsCity = true, Nodes = n
                });
            }
        }
        return rows;
    }

    private static List<VpnCountry> DemoCountries()
    {
        string[] names = { "United States", "Germany", "Netherlands", "France", "United Kingdom", "Japan", "Canada", "Sweden", "Australia" };
        string[] codes = { "USA", "DEU", "NLD", "FRA", "GBR", "JPN", "CAN", "SWE", "AUS" };
        string[] cities = { "New York", "Frankfurt", "Amsterdam", "Paris", "London", "Tokyo", "Toronto", "Stockholm", "Sydney" };
        var list = new List<VpnCountry>();
        for (int i = 0; i < names.Length; i++)
        {
            var servers = new List<VpnServer>();
            for (int j = 0; j < 4 + i % 5; j++)
                servers.Add(new VpnServer
                {
                    Hostname = $"edge-{i + 1}-{j + 1}.example.net", Port = 443,
                    Protocols = new List<VpnProtocol> { new() { Name = "connect", Host = $"edge-{i + 1}-{j + 1}.example.net", Port = 443 } }
                });
            list.Add(new VpnCountry
            {
                Name = names[i], Code = codes[i],
                Cities = new List<VpnCity> { new() { Name = cities[i], Code = cities[i][..3].ToUpperInvariant(), Servers = servers } }
            });
        }
        return list;
    }

    private static string Str(JsonElement e, string n) =>
        e.TryGetProperty(n, out var v) && v.ValueKind == JsonValueKind.String ? v.GetString() ?? "" : "";

    private static int Num(JsonElement e, string n) =>
        e.TryGetProperty(n, out var v) && v.ValueKind == JsonValueKind.Number ? v.GetInt32() : 0;
}

internal static class Latency
{
    public static async Task<long> TcpAsync(string host, int port)
    {
        try
        {
            using var client = new System.Net.Sockets.TcpClient();
            var sw = System.Diagnostics.Stopwatch.StartNew();
            var task = client.ConnectAsync(host, port);
            if (await Task.WhenAny(task, Task.Delay(1200)) != task) return -1;
            await task;
            sw.Stop();
            return sw.ElapsedMilliseconds;
        }
        catch { return -1; }
    }
}
