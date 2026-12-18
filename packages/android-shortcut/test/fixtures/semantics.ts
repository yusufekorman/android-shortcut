// Exercises the language features. The Kotlin interpreter test runs this and
// compares `log` output with the expected lines below (same output as Node).
import { shortcut, log, storage } from "android-shortcut";

const BASE = 10;

function fib(n: number): number {
  if (n < 2) return n;
  return fib(n - 1) + fib(n - 2);
}

function describe(x: unknown): string {
  return `${typeof x}:${String(x)}`;
}

export default shortcut({
  name: "Semantics",
  run(event) {
    log("event", event.type);
    // arithmetic & strings
    let total = 0;
    for (let i = 1; i <= 5; i++) total += i;
    log("sum", total, BASE * 2, 7 % 3, 2 ** 10, 1 / 4);
    log("concat", "a" + 1 + 2, 1 + 2 + "a", `t=${total}`);
    log("cmp", 3 < 10, "3" < "10", total === 15, total !== 15, null ?? "def", 0 || "or", 0 ?? "nn");
    // arrays & objects
    const list = [3, 1, 2];
    list.push(5);
    list.sort();
    log("list", list.join("-"), list.length, list.includes(5), list.indexOf(2), list.slice(-2).join(","));
    const obj: any = { a: 1, nested: { b: [1, 2, 3] } };
    obj.c = "x";
    obj.nested.b[3] = 4;
    log("obj", JSON.stringify(obj), Object.keys(obj).join(","), obj.missing?.deep ?? "none");
    // control flow
    let n = 0;
    while (true) {
      n++;
      if (n % 2 === 0) continue;
      if (n > 7) break;
    }
    log("while", n);
    const words: string[] = [];
    for (const w of "Merhaba Dünya Kısayol".split(" ")) {
      if (w.startsWith("D")) continue;
      words.push(w.toUpperCase());
    }
    log("forOf", words.join("|"));
    let d = 3;
    do { d--; } while (d > 0);
    log("doWhile", d);
    // switch
    for (const day of ["sat", "mon", "xyz"]) {
      switch (day) {
        case "sat":
        case "sun":
          log("switch", day, "weekend");
          break;
        case "mon":
          log("switch", day, "weekday");
          break;
        default:
          log("switch", day, "unknown");
      }
    }
    // functions & recursion
    log("fib", fib(15), describe(42), describe(true), describe(null));
    // destructuring
    const { a, nested: { b } } = obj;
    const [first, , third = 99] = b;
    log("destructure", a, b.length, first, third);
    // try / catch / finally
    try {
      log("try");
      throw { code: 7 };
    } catch (e: any) {
      log("catch", e.code);
    } finally {
      log("finally");
    }
    try {
      const x: any = null;
      log(x.prop);
    } catch (e: any) {
      log("runtime error caught", typeof e.message);
    }
    // numbers & methods
    log("num", Math.round(2.5), Math.round(-2.5), Math.max(1, 9, 3), (3.14159).toFixed(2), parseInt("42px"), Number("x"), 0.1 + 0.2);
    log("str", "  pad ".trim().padStart(5, "*"), "a,b,c".replaceAll(",", ";"), "abc".at(-1), "x".repeat(3));
    // ternary & optional
    const level = 15;
    log("ternary", level < 20 ? "low" : "ok", !level, -level);
    // storage
    storage.set("counter", (storage.get("counter", 0) as number) + 1);
    log("storage", storage.get("counter"), storage.get("missing", "fallback"));
    return "done";
  },
});
