// Local emulator fixtures. Use only MV/MZ engine code, generated noise and
// synthetic test patterns. Never copy game audio, video, saves or plugins.
const fs = require("node:fs");
const path = require("node:path");
const {execFileSync} = require("node:child_process");
const [root, ids] = process.argv.slice(2);
if (!root || !/^M[VZ][1-9]\d*(,M[VZ][1-9]\d*)*$/.test(ids)) throw Error("Supply MV or MZ IDs");
const games = require("./collection.cjs")(root);
for (const id of ids.split(",")) {
    const type = id.slice(0,2);
    const game = games[type].find(g=>g.id===id);
    if (!game) throw Error("Unknown MV/MZ project");
    const dir = path.resolve(__dirname,"../.local/media-probes/Check"+id);
    const src = fs.realpathSync(game.folder);
    for (const child of ["data","js/libs","audio/se","movies"])
        fs.mkdirSync(path.join(dir,child),{recursive:true});
    const core = type==="MV" ? "rpg" : "rmmz";
    const libs = type==="MV" ? ["pixi","pixi-tilemap","pixi-picture","lz-string"] : ["pixi","pako.min"];
    const scripts = libs.map(lib=>"js/libs/"+lib+".js").concat("js/"+core+"_core.js","js/"+core+"_managers.js");
    for (const file of scripts) {
        const source = fs.realpathSync(path.join(src,file));
        if (!source.startsWith(src+path.sep) || !fs.statSync(source).isFile()) throw Error("Engine path invalid");
        fs.copyFileSync(source,path.join(dir,file));
    }
    const generate = (...args) => execFileSync("ffmpeg",["-nostdin","-v","error","-y",...args],
        {cwd:dir,windowsHide:true,stdio:"inherit"});
    generate("-f","lavfi","-i","anoisesrc=d=0.45:c=white:r=44100:a=0.07:s=24",
        "-c:a","libvorbis","audio/se/Test.ogg","-c:a","pcm_s16le","audio/se/Wave.wav",
        "-c:a","libmp3lame","audio/se/Mpeg.mp3");
    generate("-f","lavfi","-i","testsrc2=size=128x96:rate=8:duration=2",
        "-an","-c:v","libvpx","-threads","1","-g","4","movies/Pattern.webm");
    fs.writeFileSync(path.join(dir,"data/System.json"),JSON.stringify({gameTitle:"Media test "+id}));
    fs.copyFileSync(path.join(__dirname,"media-check.js"),path.join(dir,"js/main.js"));
    fs.writeFileSync(path.join(dir,"index.html"),
        '<!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1"></head><body>'+
        [...scripts,"js/main.js"].map(s=>'<script src="'+s+'"></script>').join("")+'</body></html>');
    console.log("Prepared",id,game.version);
}
