// Stage a local MZ renderer fixture, never in the application's assets.
const fs = require("node:fs");
const path = require("node:path");
const [root, ids] = process.argv.slice(2);
if (!root || !/^MZ[1-9]\d*(,MZ[1-9]\d*)*$/.test(ids)) throw Error("Supply a collection and MZ numbers");
const collection = require("./collection.cjs")(root);
for (const id of ids.split(",")) prepare(id);
function prepare(id) {
    const game = collection.MZ.find(g => g.id === id);
    if (!game) throw Error("MZ project not found");
    const scripts = ["js/libs/pixi.js", "js/libs/effekseer.min.js","js/rmmz_core.js","js/rmmz_managers.js"];
    const files = [...scripts,"js/libs/effekseer.wasm","effects/HitPhysical.efkefc","effects/Texture/Particle100.png"];
    const dest = path.resolve(__dirname,"../.local/effect-probes/Check" + id);
    const from = fs.realpathSync(game.folder);
    for (const file of files) {
        const source = fs.realpathSync(path.resolve(from,file));
        if (!source.startsWith(from + path.sep) || !fs.statSync(source).isFile())
            throw Error("Resource outside the game directory");
        const output = path.join(dest,file);
        fs.mkdirSync(path.dirname(output),{recursive:true});
        fs.copyFileSync(source, output);
    }
    fs.mkdirSync(path.join(dest,"data"),{recursive:true});
    fs.writeFileSync(path.join(dest,"data/System.json"), JSON.stringify({gameTitle:"Renderer test " + id}));
    fs.copyFileSync(path.join(__dirname,"effect-check.js"),path.join(dest,"js/main.js"));
    fs.writeFileSync(path.join(dest,"index.html"),
        '<!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1"></head><body>'+
        [...scripts,"js/main.js"].map(s=>'<script src="'+s+'"></script>').join("")+'</body></html>');
    console.log("Prepared",id,game.version);
}
