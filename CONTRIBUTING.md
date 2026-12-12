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

The interface lives in `ui/src` and is plain HTML/CSS/JS — no framework, no build step.
Open `ui/src/index.html` in a browser to work on it: when the desktop bridge is missing, the
page falls back to an offline mock host so you can click through every screen.

Design rules the project holds itself to:

- **One accent.** Dark orange only, on near-black surfaces. No second brand colour.
- **Motion is feedback, not decoration.** Transform/opacity only, 120–320 ms, eased.
  Everything respects `prefers-reduced-motion`.
- **No fake state.** If a capability is not implemented, the UI says so instead of showing a
  green toggle. This is why *Kill switch* reads “Not implemented”.
- **Tabler Icons** for iconography, **Inter** for type.

After changing the interface, regenerate the snapshots used in the README:

```bash
npm install --no-save playwright@1.49.1
npx playwright install chromium
node ui/tools/screenshot.mjs
```

## Engine changes

- Never log access tokens, proxy passes, passwords or full proxy URLs.
- Keep the loopback controller secret random per run (the core is rejected otherwise).
- New network behaviour needs a test in `tests/Foxify.Tests` and a line in the README's
  *Limitations* section when it cannot be verified on real hardware.

## Commit style

Short imperative subject (`ui: keep the settings hint on its own line`), a body that explains
*why* when it is not obvious, and one logical change per commit.
