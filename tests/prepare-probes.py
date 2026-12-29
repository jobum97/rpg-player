"""Stage only the local MV/MZ scripts needed to exercise Android WebView. No game data or saves."""
import re
import shutil
import sys
from pathlib import Path

root = Path(sys.argv[1])
base = Path(__file__).resolve().parents[1] / ".local" / "probes"

def find_engine(prefix, engine, libs):
    for folder in root.iterdir():
        if not folder.is_dir() or folder.is_symlink():
            continue
        for game in (folder, folder / "www"):
            files = [f"js/libs/{lib}.js" for lib in libs] + [
                f"js/{prefix}_core.js", f"js/{prefix}_managers.js"]
            if not all((game / f).is_file() for f in files + ["index.html", "js/main.js", "data/System.json"]):
                continue
            boot = (game / "index.html").read_text("utf-8-sig") + (game / "js/main.js").read_text("utf-8-sig")
            if f"{prefix}_core.js" not in boot:
                continue
            core = (game / f"js/{prefix}_core.js").read_text("utf-8-sig")
            if not re.search(r"""RPGMAKER_NAME\s*=\s*['"]""" + engine + """['"]""", core):
                continue
            return game, files
    raise FileNotFoundError(engine)

for engine, prefix, libs in (("MV", "rpg", ["pixi", "pixi-tilemap", "pixi-picture", "lz-string"]),
                             ("MZ", "rmmz", ["pixi", "pako.min"])):
    game, files = find_engine(prefix, engine, libs)
    dest = base / ("Probe" + engine)
    if engine == "MV":
        dest /= "www"
    for f in files:
        (dest / f).parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(game / f, dest / f)
    (dest / "data").mkdir(exist_ok=True)
    (dest / "save").mkdir(exist_ok=True)
    (dest / "save/Seed.txt").write_text("seed", encoding="utf8")
    (dest / "data/System.json").write_text('{"gameTitle":"Probe ' + engine + '"}', encoding="utf8")
    html = '<!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1"></head>'
    html += '<body style="background:#121824;color:white;font:24px sans-serif"><p id="status">Loading</p>'
    html += '<script>window.onerror = m => document.querySelector("#status").textContent = m</script>'
    for f in files + ["js/main.js"]:
        html += '<script src="' + f + '"></script>'
    (dest / "index.html").write_text(html + "</body></html>", encoding="utf8")
    (dest / "js/main.js").write_text("""
(async () => {
    const status = document.querySelector('#status');
    try {
        const fs = require('fs'), mv = Utils.RPGMAKER_NAME === 'MV';
        if (!StorageManager.isLocalMode() || fs.readFileSync('/save/seed.TXT','utf8') !== 'seed')
            throw Error('seed or NW mode');
        const r = await fetch('DATA/system.JSON');
        if (!r.ok) throw Error('case insensitive resource load');
        const payload = {test:'한국어 保存 🎲', title:(await r.json()).gameTitle};
        const old = await StorageManager.exists(mv ? 1 : 'file1');
        for (let i=0; i<2; i++) {
            if (mv) StorageManager.save(1, JSON.stringify(payload));
            else await StorageManager.saveObject('file1', payload);
        }
        if (mv) {
            const data = LZString.compressToBase64(JSON.stringify(payload));
            const saved = fs.readFileSync(StorageManager.localFilePath(1), 'utf8');
            if (data !== saved || !StorageManager.load(1)) {
                const encoded = Buffer.from(data).toString('base64');
                throw Error([data.length, saved.length, data.slice(-8), saved.slice(-8),
                    Buffer.from(data).length, atob(encoded).length, (LZString.decompressFromBase64(data)||"").length].join('/'));
            }
        }
        const result = mv ? JSON.parse(StorageManager.load(1)) : await StorageManager.loadObject('file1');
        if (result.test !== payload.test) throw Error('save mismatch');
        status.textContent = result.title + ' PASS ' + (old ? 'REOPEN' : 'NEW');
        document.addEventListener('keydown', e => status.textContent += ' DOWN ' + e.keyCode);
        document.addEventListener('keyup', e => status.textContent += ' UP ' + e.keyCode);
    } catch (e) { status.textContent = 'FAIL ' + e.message; console.error(e.stack); }
})();
""", encoding="utf8")
    print("Staged", engine)
