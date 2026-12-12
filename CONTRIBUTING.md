# Contributing

Thanks for taking a look at Foxify. It is a small, opinionated client — the fastest way to
contribute is a focused pull request.

## Development setup

1. Install the **.NET 10 SDK**.
2. Fetch the bundled VPN core (not stored in git):

   ```powershell
   ./scripts/fetch-core.ps1        # or ./scripts/fetch-core.sh on Linux/macOS
   ```

3. Build and run:

   ```powershell
   dotnet build Foxify.slnx
   dotnet run --project src/Foxify.App
   ```

4. Run the engine tests before opening a pull request:

   ```powershell
   dotnet run --project tests/Foxify.Tests/Foxify.Tests.csproj -c Release
   ```

## Interface changes

The interface lives in `src/Foxify.UI` and is native Avalonia: XAML views (`Views/`), the theme
(`Theme/Tokens.axaml`, `Theme/Controls.axaml`), custom-drawn controls (`Controls/`) and the
view-model that wraps the engine (`ViewModels/MainViewModel.cs`). No HTML, no WebView, no bridge.

Design rules the project holds itself to:

- **One accent.** Dark orange only, on near-black surfaces. No second brand colour.
- **Dark only.** There is no light theme and no plan for one.
- **Motion is feedback, not decoration.** Short, eased, and only where it explains a state change
  (press ripple, connecting halo, hover).
- **No fake state.** If a capability is unavailable — the kill switch without elevation, the tunnel
  without a signed-in account — the UI says so and the engine logs why, instead of showing a green
  toggle.
- **Tabler Icons** geometry for iconography, **Inter** for type.

Because `Foxify.UI` targets plain `net10.0`, you can render the real screens on any OS:

```bash
dotnet run --project tools/Foxify.Showcase -c Release -- docs/screenshots
```

That writes `docs/screenshots/01-connection.png` … `06-connecting.png`; CI runs the same command and
fails if a screen throws.

## Engine changes

- Never log access tokens, proxy passes, passwords or full proxy URLs.
- Keep the loopback controller secret random per run (the core is rejected otherwise).
- New network behaviour needs a test in `tests/Foxify.Tests` and a line in the README's
  *Limitations* section when it cannot be verified on real hardware.

## Commit style

Short imperative subject (`ui: keep the settings hint on its own line`), a body that explains
*why* when it is not obvious, and one logical change per commit.
