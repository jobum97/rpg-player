// A disposable WebView test. Only stage the selected MV/MZ engine scripts.
const fs = require("node:fs");
const path = require("node:path");
const [root, ids] = process.argv.slice(2);
if (!root || !/^M[VZ][1-9]\d*(,M[VZ][1-9]\d*)*$/.test(ids)) throw Error("Supply MV or MZ IDs");
const games = require("./collection.cjs")(root);
for (const id of ids.split(",")) {
    const type = id.slice(0,2), mv = type==="MV";
    const game = games[type].find(g=>g.id===id);
    if (!game) throw Error("Unknown MV/MZ project");
    const dir = path.resolve(__dirname,"../.local/storage-probes/Check"+id);
    const src = fs.realpathSync(game.folder);
    const prefix = mv ? "rpg" : "rmmz";
    const libs = mv ? ["pixi","pixi-tilemap","pixi-picture","lz-string"] :
        ["pixi","pako.min","localforage.min"];
    const scripts = libs.map(lib=>"js/libs/"+lib+".js").concat("js/"+prefix+"_core.js","js/"+prefix+"_managers.js");
    for (const file of scripts) {
        const source = fs.realpathSync(path.join(src,file));
        if (!source.startsWith(src+path.sep) || !fs.statSync(source).isFile()) throw Error("Engine path invalid");
        const output = path.join(dir,file);
        fs.mkdirSync(path.dirname(output),{recursive:true});
        fs.copyFileSync(source,output);
    }
    fs.mkdirSync(path.join(dir,"data"),{recursive:true});
    fs.writeFileSync(path.join(dir,"data/System.json"),
        JSON.stringify({gameTitle:"Storage "+id+"\u3000edition",advanced:{gameId:700}}));
    fs.copyFileSync(path.join(__dirname,"storage-check.js"),path.join(dir,"js/main.js"));
    fs.writeFileSync(path.join(dir,"index.html"),
        '<!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1"></head>'+
        '<body style="margin:0"><canvas width="320" height="240" style="display:block;width:100vw;height:100vh"></canvas>'+
        [...scripts,"js/main.js"].map(s=>'<script src="'+s+'"></script>').join("")+'</body></html>');
    console.log("Prepared",id,game.version);
}
