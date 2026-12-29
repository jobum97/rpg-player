// node tests/report-pc.cjs <full --pc-save log> [follow-ups on the same collection ...]
const fs = require("node:fs");
const path = require("node:path");
const logs = process.argv.slice(2);
if (!logs.length) throw Error("Supply an --all --pc-save log");
function read(file, full) {
    const bytes = fs.readFileSync(file);
    const lines = bytes.toString(bytes[0]===255 ? "utf16le" : "utf8").replace(/^\uFEFF/,"").split(/\r?\n/);
    const rows = new Map();
    let expected = 0;
    for (const line of lines) {
        const count = line.match(/^M[VZ] (\d+) games,/);
        if (count) expected += Number(count[1]);
        const match = line.match(/^((MV|MZ)\d+) ([\d.]+) PC (?:(index|launcher) PASS|FAIL (source|title|load|map|save|reopen))$/);
        if (!match) continue;
        const [,id,engine,version,source,stage] = match;
        if (rows.has(id)) throw Error("Duplicate ID "+id);
        const result = source ? "PASS" : stage==="source" ? "NO_SOURCE" : "FAIL";
        rows.set(id,{id,engine,version,source,stage,result});
    }
    const passed = [...rows.values()].filter(row=>row.result==="PASS").length;
    if (!rows.size || (full && rows.size!==expected) || !lines.includes("Passed "+passed+" of "+rows.size))
        throw Error("Incomplete PC save log");
    return rows;
}
const rows = read(logs[0],true);
for (const file of logs.slice(1)) {
    for (const [id,trial] of read(file,false)) {
        const first = rows.get(id);
        if (!first || first.version!==trial.version) throw Error("Collection mismatch "+id);
        first.latest = trial;
    }
}
const sorted = [...rows.values()].sort((a,b)=>a.id.localeCompare(b.id,"en",{numeric:true}));
const csv = ["ID,Engine,Version,Initial,FollowUp,Latest,SaveLocation,StoppedAt"];
for (const row of sorted) {
    const last = row.latest || row;
    csv.push([row.id,row.engine,row.version,row.result,row.latest?.result,last.result,last.source,last.stage].join(","));
}
for (const engine of ["MV","MZ"]) {
    const group = sorted.filter(row=>row.engine===engine).map(row=>row.latest || row);
    const count = result => group.filter(row=>row.result===result).length;
    console.log(engine,count("PASS"),"passed,",count("FAIL"),"failed,",count("NO_SOURCE"),"without eligible source");
}
const build = path.resolve(__dirname,"../build");
fs.mkdirSync(build,{recursive:true});
fs.writeFileSync(path.join(build,"pc-saves.csv"),csv.join("\r\n")+"\r\n");
