// Usage: node tests/report.cjs [--controls|--plugins|--web-mode|--modules] full.log [retest.log ...]
// Keep both the full-run and follow-up results. Do not emit any game text.
const fs = require("node:fs");
const path = require("node:path");
const logs = process.argv.slice(2);
const sample = ["--controls","--plugins","--web-mode","--modules"].includes(logs[0]) ? logs.shift().slice(2) : "";
if (!logs.length) throw new Error("Supply an --all --roundtrip log first.");
function readLog(file) {
    const data = fs.readFileSync(file);
    const lines = data.toString(data[0] === 255 ? "utf16le" : "utf8").replace(/^\uFEFF/,"").split(/\r?\n/);
    const rows = new Map();
    for (const line of lines) {
        const diagnostic = line.match(/^Diagnostics (M[VZ]\d+) ([a-z,-]+)$/);
        if (diagnostic) {
            const record = rows.get(diagnostic[1]);
            if (record) record.categories = diagnostic[2].split(",").join(" ");
            continue;
        }
        const match = line.match(/^((MV|MZ)\d+) ([\d.]+) (\d+) (OK|FAIL) (.*)$/);
        if (!match) continue;
        const [,id,engine,version,count,status,reason] = match;
        const ok = reason.match(/^(?:in-game save|reopen) (direct map|title) messages (\d+)$/);
        if (rows.has(id) || (status === "OK" && !ok)) throw new Error("Unexpected record for " + id);
        rows.set(id,{id,engine,version,count,status,entry:ok?.[1] || "",messages:ok?.[2] || "",
            reopen:reason.startsWith("reopen ") || reason.includes('"phase":"reopen"') ? status : ""});
    }
    const end = lines.find(line=>/^Passed \d+ of \d+$/.test(line));
    const passed = [...rows.values()].filter(r=>r.status === "OK").length;
    if (!rows.size || end !== "Passed " + passed + " of " + rows.size) throw new Error("Incomplete log");
    return rows;
}
const rows = readLog(logs[0]);
for (const log of logs.slice(1)) {
    for (const [id,trial] of readLog(log)) {
        const record = rows.get(id);
        // Focused checks can be run in separate version and plugin samples.
        if (!record && sample) { rows.set(id,trial); continue; }
        if (!record || record.version !== trial.version || record.count !== trial.count)
            throw new Error("Collection mismatch for " + id);
        record.retest = trial;
    }
}
const csv = ["ID,Engine,Version,ActivePlugins,FullRun,Retest,Latest,Entry,ConsoleOrDialogMessages,Categories,Reopen"];
const sorted = [...rows.values()].sort((a,b)=>a.id.localeCompare(b.id,"en",{numeric:true}));
for (const row of sorted) {
    const latest = row.retest || row;
    csv.push([row.id,row.engine,row.version,row.count,row.status,row.retest?.status,
        latest.status,latest.entry,latest.messages,latest.categories,latest.reopen].join(","));
}
for (const engine of ["MV","MZ"]) {
    const results = sorted.filter(r=>r.engine === engine).map(r=>r.retest || r);
    const pass = results.filter(r=>r.status === "OK");
    console.log(engine,pass.length,"of",results.length,"passed,",pass.filter(r=>Number(r.messages)>0).length,
        "with messages,",pass.filter(r=>r.entry === "direct map").length,"direct maps");
}
const build = path.resolve(__dirname,"../build");
fs.mkdirSync(build,{recursive:true});
fs.writeFileSync(path.join(build,(sample || "compatibility")+".csv"),csv.join("\r\n") + "\r\n");
