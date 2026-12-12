namespace Foxify.Engine;
public static class SettingsMigration
{
    public static void Apply(Settings settings)
    {
        if (settings.ConnectionSettingsVersion >= 1) return;
        settings.IpMode = "dual_stack";
        settings.Mtu = 1280;
        settings.DnsProvider = "google";
        settings.ConnectionSettingsVersion = 1;
    }
}
