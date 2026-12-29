const fs = require("node:fs");
const path = require("node:path");

// Shared identification gate for browser and device tests.
module.exports = function identify(root) {
    const games = {MV: [], MZ: []};
    const read = p => fs.readFileSync(p, "utf8");
    for (const entry of fs.readdirSync(root, {withFileTypes: true})) {
        if (!entry.isDirectory() || entry.isSymbolicLink()) continue;
        for (const part of ["", "www"]) {
            const folder = path.resolve(root, entry.name, part);
            for (const [type, engine] of [["MV", "rpg"], ["MZ", "rmmz"]]) {
                const core = "js/" + engine + "_core.js";
                if (![core, "index.html", "js/" + engine + "_managers.js", "js/main.js", "js/plugins.js", "data/System.json"]
                    .every(f => fs.existsSync(path.join(folder, f)))) continue;
                const src = read(path.join(folder, core));
                const boot = read(path.join(folder, "index.html")) + read(path.join(folder, "js/main.js"));
                if (!boot.toLowerCase().includes(engine + "_core.js")) continue;
                if (!new RegExp("RPGMAKER_NAME\\s*=\\s*['\"]" + type + "['\"]").test(src)) continue;
                const version = src.match(/RPGMAKER_VERSION\s*=\s*['"]([\d.]+)/)?.[1];
                const count = (read(path.join(folder, "js/plugins.js")).match(/"status"\s*:\s*true/g) || []).length;
                games[type].push({folder, container:part === "www", version, count, type, id:type + (games[type].length+1)});
                break;
            }
        }
    }
    return games;
};
