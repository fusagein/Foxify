# Third-party notices

Foxify bundles or links the following components. Their licences apply to those
parts; the Foxify source itself is GPL-3.0-or-later (see `LICENSE`).

## Avalonia UI
MIT · https://github.com/AvaloniaUI/Avalonia — desktop shell, window chrome, WebView host.

## Microsoft Edge WebView2
Rendered by the *Microsoft Edge WebView2 Runtime* that is part of Windows.
It is not redistributed with Foxify. See the Microsoft Edge WebView2 licence terms.

## Tabler Icons
MIT · https://github.com/tabler/tabler-icons — the outline icon paths in
`src/Foxify.App/Icons/IconMarkup.cs` and `ui/src/icons.js` are taken from the
Tabler icon set. The full licence text is in `src/Foxify.App/Assets/Fonts/TABLER-LICENSE-ICONS.txt`.

## Inter
SIL Open Font License 1.1 · https://rsms.me/inter/ — bundled as
`src/Foxify.App/Assets/Fonts/Inter-*.ttf` and embedded into the interface stylesheet.

## sing-box
GPL-3.0 · https://github.com/SagerNet/sing-box — the tunnel core. It is bundled as a
separate executable (`Assets/Core/sing-box.exe`, fetched from the `core` release) and
launched as its own process; it is not linked into Foxify.

## Wintun
https://www.wintun.net/ — the TUN driver loaded by the core for TUN mode.
The Wintun licence and prebuilt binaries are distributed by WireGuard LLC.

## Natural Earth
Public domain · https://www.naturalearthdata.com/ — the decorative dotted world map
asset is derived from the Natural Earth 1:110m land polygons.
