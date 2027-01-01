// Makes app/src/main/assets/fares.txt: what public transport costs, for Parking. From the files of the companies themselves.
//
//   node tools/fares/make.cjs <folder with the downloads>
//
// Put these in that folder, unpacked:
//   ns.txt        the price list for consumers of NS, as text: pdftotext -layout <pdf> ns.txt (ns.nl, "Prijslijst consumenten")
//   units.tab     ndov_vv_tariefeenheden_v001.tab, from https://data.ndovloket.nl/tarieven/trein/ns/ndov_data_*.zip
//   stations.csv  https://opendata.rijdendetreinen.nl/public/stations/
//   gvb.xml       https://data.ndovloket.nl/tarieven/gvb-netex-ppt/
//   ret.xml       https://data.ndovloket.nl/tarieven/ret/
//   psa.gz and chb.gz  PassengerStopAssignmentExportCHB and ExportCHB, from https://data.ndovloket.nl/haltes/
//
// Needed again when the prices change: NS on 1 June 2027, the others on 1 January 2028. Until when they are right is
// below. After that day the app calls them an estimate by itself.
const fs = require("fs"), zlib = require("zlib"), path = require("path")
const NS_UNTIL = "2027-05-31", CITY_UNTIL = "2027-12-31"
const dir = process.argv[2], root = path.join(__dirname, "../..")
const read = f => fs.readFileSync(path.join(dir, f), "utf8")
const out = []
const far = (a, b) => Math.hypot((a[0] - b[0]) * 111320, (a[1] - b[1]) * 111320 * Math.cos(a[0] * Math.PI / 180))
/** From the Dutch grid to latitude and longitude, right to about a metre. */
function place(x, y) {
    const p = (x - 155000) / 1e5, q = (y - 463000) / 1e5
    const lat = 3235.65389 * q - 32.58297 * p * p - .2475 * q * q - .84978 * p * p * q - .0655 * q ** 3 - .01709 * p * p * q * q - .00738 * p + .0053 * p ** 4 - .00039 * p * p * q ** 3 + .00033 * p ** 4 * q - .00012 * p * q
    const lon = 5260.52916 * p + 105.94684 * p * q + 2.45656 * p * q * q - .81885 * p ** 3 + .05594 * p * q ** 3 - .05607 * p ** 3 * q + .01199 * q - .00256 * p ** 3 * q * q + .00128 * p * q ** 4
    return [52.15517440 + lat / 3600, 5.38720621 + lon / 3600]
}

// NS: what each number of units costs in second class, without a discount.
const price = [], list = read("ns.txt")
for (const l of list.split("\n")) {
    const m = /^\s*(0 t\/m 8|\d+)\s+(\d+,\d\d)\s+(\d+,\d\d)\s+(\d+,\d\d)\s+(\d+,\d\d)\s*$/.exec(l)
    if (!m) continue
    const cents = +m[2].replace(",", "")
    if (m[1].startsWith("0")) { if (price.length) break; for (let i = 0; i <= 8; i++) price.push(cents) } else if (+m[1] === price.length) price.push(cents); else if (+m[1] < price.length) break; else throw Error("price for " + price.length + " is missing")
}
if (price.length !== 201) throw Error("prices: " + price.length)
out.push("NS " + NS_UNTIL + " " + price.join(" "))
const units = new Map()
for (const l of read("units.tab").split("\n")) { const [who, a, b, , , n] = l.trim().split("|"); if (who === "64" && a !== b) { units.set(a + b, +n); units.set(b + a, +n) } }
const known = new Set([...units.keys()].map(k => k.slice(0, 7)))
const csv = l => [...l.matchAll(/("([^"]*)"|[^,]*)(,|$)/g)].map(m => m[2] ?? m[1])
const stations = read("stations.csv").split(/\r?\n/).slice(1).map(csv).filter(s => s[7] === undefined ? false : known.has(s[2]) && s[7] === "NL")
out.push("STATIONS " + stations.length)
for (const s of stations) out.push([(+s[9]).toFixed(4), (+s[10]).toFixed(4), s[5]].join(" "))
// For each station how many units it is to the ones before it. 255 is not known.
const cells = []
stations.forEach((a, i) => { for (let j = 0; j < i; j++) cells.push(Math.min(units.get(a[2] + stations[j][2]) ?? 255, units.has(a[2] + stations[j][2]) ? 200 : 255)) })
out.push(Buffer.from(cells).toString("base64"))

// The companies of the cities: from each of our P+Rs to where you get without changing.
const quay = {}, spot = {}
for (const m of zlib.gunzipSync(fs.readFileSync(path.join(dir, "psa.gz"))).toString().matchAll(/<quaycode>([^<]+)<\/quaycode>([\s\S]*?)<\/quay>/g))
    for (const u of m[2].matchAll(/<dataownercode>(GVB|RET)<\/dataownercode>\s*<userstopcode>([^<]+)/g)) quay[u[1] + u[2]] = m[1]
const wanted = new Set(Object.values(quay)), name = {}
let all = zlib.gunzipSync(fs.readFileSync(path.join(dir, "chb.gz"))).toString("latin1"), from = 0
for (;;) {
    const i = all.indexOf("<ns1:quaycode>", from); if (i < 0) break
    const end = all.indexOf("</ns1:quay>", i), code = all.slice(i + 14, all.indexOf("<", i + 14)); from = end < 0 ? all.length : end
    if (!wanted.has(code)) continue
    const q = all.slice(i, end), x = /<ns1:rd-x>(\d+)/.exec(q), y = /<ns1:rd-y>(\d+)/.exec(q), n = /<ns1:quayname>([^<]+)/.exec(q)
    if (x && y) { spot[code] = place(+x[1], +y[1]); name[code] = n ? Buffer.from(n[1], "latin1").toString("utf8").replace(/&amp;/g, "&").replace(/&apos;/g, "'").trim() : "" }
}
all = null
const TRAMS = "1 2 3 4 5 7 12 13 14 17 19 24 25 26 27".split(" ")
function city(file, who) {
    const s = read(file), code = {}, rides = []
    for (const m of s.matchAll(/<ScheduledStopPoint id="([^"]+)"[\s\S]*?ProjectedPointRef ref="(?:RET:)?([^"]+)"/g)) code[m[1]] = quay[who + m[2]]
    let now = null
    for (const m of s.matchAll(/<(?:Name>(?:DirectPriceMatrix voor lijn )?([^<]*(?:PTPMatrix|GVB:Line:\w+))<|StartStopPointRef ref="([^"]+)"[\s\S]*?EndStopPointRef ref="([^"]+)"[\s\S]*?<Amount>([\d.]+)<)/g)) {
        if (m[1]) {
            const n = m[1].replace("GVB:Line:", "").replace("PTPMatrix", "").replace(/^0+/, "")
            now = { by: /metro/i.test(n) ? "METRO" : who === "GVB" ? (TRAMS.includes(n) ? "TRAM" : "BUS") : n[0] === "T" ? "TRAM" : "BUS", line: who === "GVB" && /^\d+$/.test(n) ? n : "", rows: [] }
            rides.push(now)
        } else now.rows.push([code[m[2]], code[m[3]], Math.round(+m[4])])
    }
    const start = /EntranceRateWrtCurrency<\/Key>\s*<Value>([\d.]+)/.exec(s)[1] * 100
    // Night lines and trips for groups have one price for everywhere.
    return { start: Math.round(start), rides: rides.filter(r => new Set(r.rows.map(x => x[2]).filter(x => x > 0)).size > 1) }
}
const kt = fs.readFileSync(path.join(root, "app/src/main/java/nl/phonekit/parking/ParkRides.kt"), "utf8")
for (const [who, file, make] of [["GVB", "gvb.xml", "adam"], ["RET", "ret.xml", "rdam"]]) {
    const c = city(file, who)
    for (const m of kt.matchAll(new RegExp(make + `\\("([^"]+)", ([\\d.]+), ([\\d.]+), RideBy\\.(\\w+)[,)]`, "g"))) {
        const here = [+m[2], +m[3]], best = new Map()
        // Most are next to the stop. At the ArenA you walk a bit.
        const near = c.rides.some(r => r.by === m[4] && r.rows.some(x => spot[x[0]] && far(spot[x[0]], here) < 450)) ? 450 : 900
        for (const r of c.rides) for (const ends of [0, 1]) for (const row of r.rows) {
            const a = row[ends], b = row[1 - ends]
            if (!spot[a] || !spot[b] || !row[2] || a === b || far(spot[a], here) > near || far(spot[b], here) < 300) continue
            const key = name[b] + "/" + spot[b].map(v => (v * 200).toFixed(0)).join("/"), cents = c.start + row[2], old = best.get(key)
            // The lowest price, but rather with what the P+R is meant for. The metro from Sloterdijk to the centre goes all the way around.
            const rank = (r.by === m[4] ? 0 : 50) + cents
            if (!old || rank < old.rank) best.set(key, { rank, by: r.by, line: r.line, cents, at: spot[b], name: name[b] })
        }
        out.push(`RIDE ${CITY_UNTIL} ${best.size} P+R ${m[1]}`)
        for (const v of best.values()) out.push([v.by + (v.line ? "/" + v.line : ""), v.cents, v.at[0].toFixed(4), v.at[1].toFixed(4), v.name].join(" "))
        console.log(who, m[1], best.size, [...best.values()].filter(v => v.by === m[4]).slice(0, 4).map(v => v.by + v.line + " " + v.name + " " + v.cents).join(", "))
    }
}
const to = path.join(root, "app/src/main/assets/fares.txt")
fs.writeFileSync(to, out.join("\n") + "\n")
console.log(stations.length, "stations,", cells.filter(x => x === 255).length, "of", cells.length, "not known,", fs.statSync(to).size, "bytes")
