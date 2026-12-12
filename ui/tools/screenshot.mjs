// Renders the interface against its offline mock host and writes PNGs to ui/snapshots.
// The mock lives in app.js, so no network and no desktop runtime are needed.
import { chromium } from "playwright";
import { mkdirSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath, pathToFileURL } from "node:url";

const here = dirname(fileURLToPath(import.meta.url));
const page_url = pathToFileURL(join(here, "..", "src", "index.html")).href;
const out = join(here, "..", "snapshots");
mkdirSync(out, { recursive: true });

const browser = await chromium.launch();
const page = await browser.newPage({ viewport: { width: 1240, height: 800 }, deviceScaleFactor: 1.5 });

const problems = [];
page.on("pageerror", (e) => problems.push("pageerror: " + e.message));
page.on("console", (m) => { if (m.type() === "error") problems.push("console: " + m.text()); });

await page.goto(page_url);
await page.waitForTimeout(1000);
await page.screenshot({ path: join(out, "01-connection.png") });

await page.click("#powerBtn");
await page.waitForTimeout(4000);
await page.screenshot({ path: join(out, "02-connected.png") });

for (const [tab, file] of [["locations", "03-locations.png"], ["activity", "04-activity.png"], ["settings", "05-settings.png"]]) {
  await page.click(`[data-page="${tab}"]`);
  await page.waitForTimeout(700);
  await page.screenshot({ path: join(out, file) });
}

await page.click("#accountCard");
await page.waitForTimeout(600);
await page.screenshot({ path: join(out, "06-account.png") });

if (problems.length) {
  console.error("Interface problems:\n" + problems.join("\n"));
  process.exitCode = 1;
} else {
  console.log("Interface snapshots written to ui/snapshots");
}

await browser.close();
