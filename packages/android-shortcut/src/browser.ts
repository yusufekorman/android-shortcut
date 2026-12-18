/**
 * Entry point of the self-contained compiler bundle (`dist/compiler.global.js`),
 * exposed as the global `AndroidShortcutCompiler`. The Android app loads this
 * bundle into its embedded JavaScript engine.
 */
import { compile } from "./compiler/index.js";
import { FUNCTIONS } from "./registry.js";

declare const __VERSION__: string;

export const version: string = typeof __VERSION__ === "string" ? __VERSION__ : "dev";
export { compile, FUNCTIONS };

/** JSON-in / JSON-out helper for hosts that only pass strings (Android WebView / JavaScriptSandbox). */
export function compileToJson(source: string): string {
  try {
    return JSON.stringify(compile(source));
  } catch (e) {
    return JSON.stringify({
      ok: false,
      errors: [{ message: `Derleyici hatası: ${(e as Error)?.message ?? String(e)}`, line: 1, column: 1 }],
      warnings: [],
    });
  }
}
