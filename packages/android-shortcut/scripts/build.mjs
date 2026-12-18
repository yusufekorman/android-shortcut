// Builds the package:
//   dist/**            ESM + .d.ts (tsc)
//   dist/compiler.global.js   self-contained compiler for browsers / the Android app
// and copies the global bundle into the Android app's assets if the app exists.
import { execFileSync } from "node:child_process";
import { copyFileSync, existsSync, mkdirSync, readFileSync, readdirSync, rmSync, chmodSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import * as esbuild from "esbuild";

const root = join(dirname(fileURLToPath(import.meta.url)), "..");
const pkg = JSON.parse(readFileSync(join(root, "package.json"), "utf8"));

rmSync(join(root, "dist"), { recursive: true, force: true });
execFileSync(process.execPath, [join(root, "node_modules/typescript/bin/tsc"), "-p", join(root, "tsconfig.json")], { stdio: "inherit" });
chmodSync(join(root, "dist/cli.js"), 0o755);

await esbuild.build({
  entryPoints: [join(root, "src/browser.ts")],
  outfile: join(root, "dist/compiler.global.js"),
  bundle: true,
  format: "iife",
  globalName: "AndroidShortcutCompiler",
  platform: "neutral",
  mainFields: ["module", "main"],
  target: "es2019",
  minify: true,
  legalComments: "eof",
  // Make the global explicit so it survives being evaluated inside a function scope.
  footer: { js: "globalThis.AndroidShortcutCompiler = AndroidShortcutCompiler;" },
  define: { __VERSION__: JSON.stringify(pkg.version) },
});

const androidAssets = join(root, "../../android/app/src/main/assets");
if (existsSync(join(root, "../../android/app"))) {
  mkdirSync(androidAssets, { recursive: true });
  copyFileSync(join(root, "dist/compiler.global.js"), join(androidAssets, "compiler.js"));
  mkdirSync(join(androidAssets, "templates"), { recursive: true });
  for (const f of readdirSync(join(root, "templates")).filter((f) => f.endsWith(".ts"))) {
    copyFileSync(join(root, "templates", f), join(androidAssets, "templates", f));
  }
  console.log("→ copied compiler bundle and templates to android/app/src/main/assets/");
}
console.log(`built android-shortcut@${pkg.version}`);
