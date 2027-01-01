// Checks the words of Parking: node tools/words/check.cjs
// Every text in the code has to be in en.json, and the other way around. When there is an nl.json, that one is checked too.
const fs = require("fs"), path = require("path")
const main = path.join(__dirname, "../../app/src/main")
const code = fs.readdirSync(path.join(main, "java/nl/phonekit/parking")).filter(f => f.endsWith(".kt") && f !== "ParkWords.kt")
    .map(f => fs.readFileSync(path.join(main, "java/nl/phonekit/parking", f), "utf8")).join("\n")
    + fs.readFileSync(path.join(main, "../../../parking-app/src/main/java/nl/phonekit/ParkSources.kt"), "utf8")
const flat = name => { const all = new Map(); for (const [g, l] of Object.entries(JSON.parse(fs.readFileSync(path.join(main, "assets/parking", name), "utf8")))) if (typeof l === "object") for (const [k, v] of Object.entries(l)) all.set(g + "." + k, v); return all }
const braces = s => (s.match(/\{\w+\}/g) || []).sort().join()
const en = flat("en.json")
let wrong = 0
const say = (...a) => { wrong++; console.log(...a) }
const seen = new Map()
for (const [k, v] of en) {
    if (seen.has(v)) say("twice:", k, seen.get(v), v)
    seen.set(v, k)
    // A way to travel gets its capital in the code.
    if (!code.includes('"' + v + '"') && !(k.startsWith("public_transport.") && code.includes('"' + v.toLowerCase() + '"'))) say("not in the code:", k, v)
}
for (const m of code.matchAll(/\bsay\((?:if \([^"]*\) )?"((?:[^"\\]|\\.)*)"/g)) if (!seen.has(m[1])) say("not in en.json:", m[1])
if (fs.existsSync(path.join(main, "assets/parking/nl.json"))) {
    const nl = flat("nl.json")
    for (const [k, v] of en) if (!nl.get(k)) say("no Dutch for:", k, v); else if (braces(v) !== braces(nl.get(k))) say("other braces:", k, nl.get(k))
    for (const k of nl.keys()) if (!en.has(k)) say("unknown in nl.json:", k)
}
console.log(en.size + " texts, " + wrong + " wrong")
process.exit(wrong ? 1 : 0)
