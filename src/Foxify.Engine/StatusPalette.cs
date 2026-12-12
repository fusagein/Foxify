namespace Foxify.Engine;

// Colour is a visual reflection of backend state, not proof of traffic protection.
public static class StatusPalette
{
    public static string ResourceKey(ConnState state) => state switch
    {
        ConnState.Connected => "Ok", ConnState.Connecting => "Warn",
        ConnState.Error => "Err", _ => "TextDim"
    };
}
