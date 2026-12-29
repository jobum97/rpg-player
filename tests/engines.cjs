/* Run with a local collection. No titles, screenshots or game files are written. */
const { chromium } = require("playwright");
const fs = require("node:fs");
const path = require("node:path");
const http = require("node:http");
const {randomUUID} = require("node:crypto");
const root = process.argv[2];
if (!root) throw new Error("node tests/engines.cjs <collection> [per-engine]");
const runtime = fs.readFileSync(path.join(__dirname, "../app/src/main/assets/runtime.js"), "utf8");
const games = require("./collection.cjs")(root);
const read = p => fs.readFileSync(p,"utf8");
// Keep local emulator copies small. Only stage the resources actually served
// on a successful launch from this verified engine. Never include PC saves.
function stageLaunch(game, files) {
    const rootDir = path.resolve(__dirname,"../.local/launch-probes");
    const dir = path.join(rootDir,"Check"+game.id);
    const leaf = path.basename(game.folder).toLowerCase();
    const base = ["package.nw","www"].includes(leaf) ? path.join(dir,leaf) : dir;
    if (![...files].some(f=>/^index\.html$/i.test(path.relative(game.folder,f)))) throw Error("Missing startup file");
    fs.mkdirSync(rootDir,{recursive:true});
    if (path.relative(rootDir,fs.realpathSync(rootDir))!=="") throw Error("Invalid staging directory");
    fs.mkdirSync(dir);
    let count=0, bytes=0;
    for (const file of files) {
        const rel=path.relative(game.folder,file);
        if (path.isAbsolute(rel) || rel.startsWith("..") ||
                !/^(?:(?:js|css|data|fonts|icon|audio|movies|img|effects)[\\/]|cheat[\\/].+\.(?:js|css)$|index\.html$|package\.json$)/i.test(rel) ||
                /(?:^|[\\/])save[\\/]|\.(?:rpgsave|rmmzsave|exe|dll)$/i.test(rel)) continue;
        const dest = path.join(base,rel);
        fs.mkdirSync(path.dirname(dest),{recursive:true});
        fs.copyFileSync(file,dest,fs.constants.COPYFILE_EXCL);
        count++;
        bytes+=fs.statSync(dest).size;
    }
    console.log("Staged",game.id,count,"files",Math.ceil(bytes/1048576),"MiB");
}
// Read only the selected game's global index and one slot. All subsequent
// writes are to the isolated in-memory bridge. Never print save contents.
function pcSlot(game,slot) {
    let base = game.folder;
    if (game.type === "MV" && game.container &&
            fs.existsSync(path.join(base,"js/plugins/SavePathRelocation.js"))) {
        const list = read(path.join(base,"js/plugins.js")).match(/\b(?:var|let|const)\s+\$plugins\s*=\s*(\[[\s\S]*\])\s*;?\s*$/);
        const relocation = list && JSON.parse(list[1]).find(p=>p.name==="SavePathRelocation" && p.status===true);
        const settings = relocation?.parameters;
        if (settings?.BaseAt === "exe" && /^save\/*$/i.test(settings.RelatedName) &&
                fs.existsSync(path.join(path.dirname(base),"save"))) base = path.dirname(base);
    }
    const dir = path.resolve(base,"save");
    if (!fs.existsSync(dir) || fs.realpathSync(dir) !== dir || !fs.lstatSync(dir).isDirectory()) return null;
    if (slot === "auto") {
        const pattern = game.type==="MV" ? /^file([1-9]\d*)\.rpgsave$/i : /^file(0|[1-9]\d*)\.rmmzsave$/i;
        const slots = fs.readdirSync(dir).map(name=>name.match(pattern)).filter(Boolean)
            .map(match=>Number(match[1])).filter(Number.isSafeInteger).sort((a,b)=>a-b);
        slot = slots.includes(1) ? 1 : slots[0];
        if (slot === undefined) return null;
    }
    const files = [];
    for (const stem of ["global","file"+slot]) {
        const name = stem+(game.type==="MV"?".rpgsave":".rmmzsave");
        const file = path.join(dir,name);
        if (!fs.existsSync(file)) return null;
        const info = fs.lstatSync(file);
        if (!info.isFile() || !info.size || info.size > (32<<20) || fs.realpathSync(file)!==file) return null;
        files.push(["save/"+name,fs.readFileSync(file).toString("base64")]);
    }
    return {files,dirs:["save"],slot,source:base===game.folder?"index":"launcher"};
}
function mockHost(www, simulateEffectFailure, web) {
    if (web) {
        window.PocketHost = {desktop:()=>false,exitGame(){},io:()=>'{"error":"EACCES"}'};
        return;
    }
    if (simulateEffectFailure) {
        document.addEventListener("load", event => {
            if (event.target.tagName !== "SCRIPT" || !window.effekseer || window.__testEffectHook) return;
            window.__testEffectHook = true;
            effekseer.createContext = () => ({ init() {
                window.__testEffectsFailed = true;
                throw new Error("test particle failure");
            } });
        },true);
    }
    const state = window.__pcResaved || window.__testImport;
    delete window.__testImport;
    delete window.__pcResaved;
    const files = new Map(state?.files || []);
    const dirs = new Set(state?.dirs || ["save"]);
    Object.defineProperty(window,"__testExport",{value:()=>({files:[...files],dirs:[...dirs]})});
    const clean = p => {
        let parts = p.replace(/\\/g,"/").split("/").filter(s => s && s !== ".");
        if (parts.some(x=>x === ".." || /[:\0]/.test(x))) throw new Error("EACCES");
        if (www && parts[0]?.toLowerCase() === "www") parts.shift();
        return parts.join("/");
    };
    const key = p => clean(p).normalize("NFC").toLowerCase();
    window.PocketHost = {
        desktop: () => true, exitGame() {},
        menuVisible(visible) { (window.__menuStates ||= []).push(visible); },
        io(op, name, value) {
            const p = key(name);
            const save = k => k === "save" || k.startsWith("save/");
            const writable = k => k !== "save" && (save(k) ||
                    /\.(json(?:\.unfinished)?|txt|log|ini|csv|dat|sav|rpgsave|rmmzsave|png|jpg|jpeg|webp|bak|tmp)$/.test(k));
            function addDirs(dir) {
                while (dir) {
                    dirs.add(dir);
                    dir = dir.split("/").slice(0,-1).join("/");
                }
            }
            function put(name, bytes) {
                addDirs(name.split("/").slice(0,-1).join("/"));
                files.set(name,bytes);
            }
            let source;
            if (!save(p) && !files.has(p) && ["exists","read","stat","list"].includes(op)) {
                const xhr = new XMLHttpRequest();
                xhr.open("GET", "/__fs_probe?op="+op+"&name="+encodeURIComponent(clean(name)), false);
                try { xhr.send(); } catch {}
                if (xhr.status === 200) source = JSON.parse(xhr.responseText);
                if (source && op !== "list") return xhr.responseText;
            }
            if (["write","remove","rename"].includes(op) && !writable(p)) return '{"error":"EACCES"}';
            const data = (() => {
                switch (op) {
                    case "exists": return dirs.has(p) || files.has(p);
                    case "mkdir": addDirs(p); return true;
                    case "list": {
                        if (!source && !dirs.has(p)) return undefined;
                        const names = new Set(source?.data || []);
                        for (const name of [...dirs, ...files.keys()]) {
                            const parts = name.split("/");
                            const leaf = parts.pop();
                            if (parts.join("/") === p) names.add(leaf);
                        }
                        return [...names];
                    }
                    case "read": return files.get(p);
                    case "stat": return dirs.has(p) || files.has(p) ?
                        {dir:dirs.has(p), size:atob(files.get(p) || "").length,mtimeMs:Date.now()} : undefined;
                    case "write": put(p, value); return true;
                    case "remove": return files.delete(p) || undefined;
                    case "rename":
                        if (!writable(key(value)) || !files.has(p)) return undefined;
                        put(key(value), files.get(p));
                        return files.delete(p);
                }
            })();
            return JSON.stringify(data === undefined ? {error:"ENOENT"} : {data});
        }
    };
}
// Large JSON maps and videos can overflow the browser automation transport
// when encoded in a single message. Only stream files already authorized by
// the route handler. Each request uses a new single-use ticket on loopback.
async function streams() {
    const pending = new Map();
    const server = http.createServer((req, res) => {
        const token = req.headers["x-player-test"];
        const file = pending.get(token);
        if (!file || req.method !== "GET") return res.writeHead(403).end();
        pending.delete(token);
        const length = fs.statSync(file).size;
        const mime = {".json":"application/json",".js":"application/javascript",
            ".webm":"video/webm",".mp4":"video/mp4",".ogg":"audio/ogg",".png":"image/png",
            ".mp3":"audio/mpeg",".wav":"audio/wav",".m4a":"audio/mp4"};
        res.setHeader("Content-Type", mime[path.extname(file).toLowerCase()] || "application/octet-stream");
        res.setHeader("Cache-Control", "no-store");
        res.setHeader("Accept-Ranges","bytes");
        let start = 0, end = length - 1;
        const range = req.headers.range?.match(/^bytes=(\d+)-(\d*)$/);
        if (range) {
            start = Number(range[1]);
            if (range[2]) end = Math.min(end, Number(range[2]));
            if (start > end) return res.writeHead(416).end();
            res.statusCode = 206;
            res.setHeader("Content-Range","bytes " + start + "-" + end + "/" + length);
        }
        res.setHeader("Content-Length",end - start + 1);
        const input = fs.createReadStream(file, {start,end});
        res.on("close", () => input.destroy());
        input.on("error", () => res.destroy());
        input.pipe(res);
    });
    await new Promise((resolve,reject) => server.once("error", reject).listen(0,"127.0.0.1",resolve));
    return {
        origin:"http://127.0.0.1:" + server.address().port,
        send(route, file) {
            const token = randomUUID();
            pending.set(token, file);
            setTimeout(() => pending.delete(token), 30000).unref();
            return route.continue({headers:{...route.request().headers(), "x-player-test":token}});
        },
        close() { server.close(); server.closeAllConnections(); }
    };
}
// Match GameTree.webResource when the engine chooses a mobile extension.
function mediaPath(root,relative) {
    const exact = path.join(root,relative);
    if (!/^(?:audio|movies)[\\/]/i.test(relative) || fs.existsSync(exact)) return exact;
    const extensions = /^movies[\\/]/i.test(relative) ? {
        ".webm":[".mp4"],".mp4":[".webm"]
    } : {
        ".ogg":[".m4a",".mp3",".wav"],".m4a":[".ogg",".mp3",".wav"],
        ".rpgmvm":[".rpgmvo"],".rpgmvo":[".rpgmvm"],".m4a_":[".ogg_"],".ogg_":[".m4a_"]
    };
    const suffix = path.extname(relative).toLowerCase();
    for (const alt of extensions[suffix] || []) {
        const candidate = exact.slice(0,-suffix.length)+alt;
        if (fs.existsSync(candidate) && fs.lstatSync(candidate).isFile()) return candidate;
    }
    return exact;
}
async function test(browser, game, stream) {
    const {version, type, count, id} = game;
    const fromPc = process.argv.includes("--pc-save");
    const launchFiles = process.argv.includes("--stage-launch") ? new Set() : null;
    const web = process.argv.includes("--web-mode");
    if (web && (fromPc || process.argv.includes("--simulate-effect-error") || process.argv.includes("--plugin-check")))
        throw Error("Select Windows mode for PC saves, plugin or graphics checks");
    const effectsOnly = process.argv.includes("--effects");
    const storageOnly = process.argv.includes("--storage-probe");
    if (storageOnly && (!web || effectsOnly)) throw Error("Use --storage-probe with --web-mode only");
    if (effectsOnly && type !== "MZ") throw new Error("Select only prepared MZ IDs");
    const fixture = effectsOnly ? "effect-probes" : storageOnly ? "storage-probes" : "";
    if (launchFiles && (fromPc || fixture || !process.argv.includes("--reopen")))
        throw Error("Use --stage-launch with --reopen on an original game");
    const folder = fixture ? path.resolve(__dirname,"../.local",fixture,"Check" + id) : game.folder;
    const www = path.basename(folder).toLowerCase() === "www" && !fs.existsSync(path.join(folder, "www"));
    const packageDir = path.basename(folder).toLowerCase()==="package.nw" && !fs.existsSync(path.join(folder,"package.nw"));
    const legacySyntax = process.argv.includes("--legacy-syntax");
    const legacy = legacySyntax || process.argv.includes("--legacy-ua");
    const parser = legacySyntax && require("../.local/js-checks/node_modules/acorn");
    const rejected = new Set(), retried = new Set();
    const webPlatform = legacy ? "Android 9; wv" : "Android 14; wv";
    const webChrome = legacy ? "69.0.3497.100" : "125.0.0.0";
    const ctx = await browser.newContext({viewport: {width: 900, height: 430}, hasTouch: true,
        isMobile:web,
        userAgent:web ? "Mozilla/5.0 (Linux; "+webPlatform+") AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/"+webChrome+" Mobile Safari/537.36" :
            legacy ? "Mozilla/5.0 Chrome/69.0.3497.100 Safari/537.36" : undefined,
        serviceWorkers: "block", acceptDownloads: false});
    const page = await ctx.newPage();
    const errors = [];
    const diagnostics = new Set();
    const details = new Set();
    const tracing = process.argv.includes("--trace-resources") && !fromPc;
    const trace = new Set();
    function notice(message) {
        let kind;
        if (/Content Security Policy|violates the following|Refused to (?:load|connect)/i.test(message))
            kind = "blocked-resource";
        else if (/^dialog /.test(message)) kind = "dialog";
        else if (/Unsupported module|MODULE_NOT_FOUND|ENOSYS/.test(message)) kind = "unsupported-api";
        else if (/ENOENT|EACCES|EFBIG|ENOTDIR/.test(message)) kind = "file-access";
        else if (/SyntaxError|Unexpected token/.test(message)) kind = "syntax";
        else if (/TypeError|ReferenceError|RangeError/.test(message)) kind = "javascript";
        else if (/WebGL|shader|canvas/i.test(message)) kind = "graphics";
        else if (/audio|media/i.test(message)) kind = "media";
        else kind = "other";
        diagnostics.add(kind);
        if (process.argv.includes("--details") && !["dialog","blocked-resource"].includes(kind)) {
            // Keep local debug output separate from the title-free report.
            const text = message.split("\n")[0].replace(/https?:\/\/[^\s]+/g,"[resource]").slice(0,130);
            details.add(text);
        }
        if (tracing && trace.size<40) {
            const at = message.match(/\/js\/(?:plugins\/)?[\w.+-]+\.js:\d+/);
            if (at) trace.add(kind+" "+at[0]);
        }
        errors.push(message.slice(0,450));
    }
    let missed = 0;
    const missing = new Set();
    const reopen = process.argv.includes("--reopen");
    const failEffects = process.argv.includes("--simulate-effect-error");
    if (failEffects && game.type !== "MZ") throw new Error("Select only MZ fixtures for the particle failure test");
    const deadline = setTimeout(() => ctx.close().catch(() => {}), reopen || fromPc ? 250000 : 160000);
    let phase = "title";
    const origin = stream.origin;
    await ctx.route("**/*", async route => {
        try {
            const url = new URL(route.request().url());
            if (url.origin !== origin) return await route.abort();
            if (legacySyntax && url.pathname === "/__pocket__/babel.min.js")
                return await route.fulfill({path:path.join(__dirname,"../app/build/generated/legacyAssets/babel/babel.min.js")});
            const probe = !web && url.pathname === "/__fs_probe";
            let file = probe ? url.searchParams.get("name") : decodeURIComponent(url.pathname).replace(/^\/+/, "");
            if (www && !probe) file = file.replace(/^www\//i,"");
            if (packageDir) file = file.replace(/^package\.nw(?:[\\/]|$)/i,"");
            if (!file && !probe) return await route.abort();
            const requested = path.resolve(folder, file);
            const relative = path.relative(folder, requested);
            if (relative.startsWith("..") || path.isAbsolute(relative) || relative.includes(":")) return await route.abort();
            let scope = folder;
            const first = relative.split(path.sep)[0];
            if (!fixture && game.container && /^(html|assets|resources|config|settings\.json|package\.json)$/i.test(first)
                    && !fs.existsSync(path.join(folder,first))) {
                scope = path.dirname(folder);
            }
            const target = fs.realpathSync(probe ? path.join(scope,relative) : mediaPath(scope,relative));
            const rel = path.relative(scope, target);
            if (rel.startsWith("..") || path.isAbsolute(rel)) return await route.abort();
            if (launchFiles && scope===folder && (!probe || url.searchParams.get("op")==="read") &&
                    fs.statSync(target).isFile()) launchFiles.add(target);
            if (probe) {
                const stat = fs.statSync(target);
                const dir = stat.isDirectory();
                let data;
                switch (url.searchParams.get("op")) {
                    case "stat": data = {dir, size:stat.size, mtimeMs:stat.mtimeMs}; break;
                    case "list": data = fs.readdirSync(target); break;
                    case "read":
                        if (!stat.isFile() || stat.size > (32 << 20)) return await route.fulfill({json:{error:"EFBIG"}});
                        data = fs.readFileSync(target).toString("base64"); break;
                    case "exists": data = true; break;
                    default: return await route.abort();
                }
                return await route.fulfill({json:{data}});
            }
            if (/^index.html$/i.test(rel)) {
                const shim = legacySyntax ? "const NativeFunction=Function;window.Function=new Proxy(Function,{apply(t,o,a){" +
                    "if(a.length===1 && a[0].startsWith('/*es2018*/')) throw new SyntaxError();return Reflect.apply(t,o,a);}});" : "";
                const script = "<script>(" + mockHost.toString() + ")(" + www + "," + failEffects + "," + web + ");\n" + shim + runtime +
                    (legacySyntax ? ";window.Function=NativeFunction;" : "") + "</script>";
                return await route.fulfill({contentType:"text/html; charset=utf-8",
                    headers:{"Content-Security-Policy":"default-src 'self' data: blob: 'unsafe-inline' 'unsafe-eval'; frame-src 'none'; object-src 'none'; base-uri 'self'; form-action 'none'; worker-src 'self' blob:"},
                    body:read(target).replace(/<head[^>]*>/i, m => m + script)});
            }
            if (route.request().method() === "HEAD") return await route.fulfill({status:200,body:""});
            if (legacySyntax && /^\/(?:js\/.+|cheat\/cheat)\.js$/i.test(url.pathname)) {
                const src=read(target);
                if (route.request().resourceType()==="script") {
                    try { parser.parse(src,{ecmaVersion:2018}); }
                    catch {
                        rejected.add(url.href);
                        return await route.fulfill({contentType:"application/javascript",body:"=;"});
                    }
                } else if (rejected.has(url.href)) {
                    retried.add(url.href);
                    return await route.fulfill({contentType:"application/javascript",body:"/*es2018*/"+src});
                }
            }
            if (fs.statSync(target).size > (8 << 20)) return await stream.send(route, target);
            await route.fulfill({path:target});
        } catch {
            missed++;
            const url = new URL(route.request().url());
            if (url.origin === origin && missing.size < 6) missing.add(url.pathname.slice(0,140));
            if (tracing && url.origin===origin && trace.size<40) {
                const name = url.searchParams.get("name") || url.pathname;
                const scope = /^(?:js|audio|movies|img|data|config|fonts|html|assets|resources|www)\//i.exec(name.replace(/^\//,""));
                const ext = name.match(/\.[a-z0-9_]{1,12}$/i)?.[0] || "(none)";
                const safe = /^(?:game\.exe|package\.json|settings\.json|index\.html|www|nw\.exe)$/i.test(name)
                    ? name : (scope?.[0] || "")+"*"+ext;
                trace.add((url.searchParams.get("op") || "fetch")+" missing "+safe);
            }
            await route.fulfill({status:404, body:""}).catch(() => {});
        }
    });
    page.on("pageerror", e => notice(e.stack || e.message));
    page.on("dialog", async dialog => {
        notice("dialog " + dialog.message().slice(0,140));
        await dialog.dismiss().catch(()=>{});
    });
    page.on("console", msg => { if (msg.type() === "error" && !msg.text().startsWith("Failed to load"))
        notice(msg.text()); });
    async function boot() {
        await page.goto(origin + "/index.html", {timeout:25000, waitUntil:"domcontentloaded"});
        await page.waitForFunction(() => {
            const scene = window.SceneManager?._scene;
            if (!scene || !(SceneManager._sceneStarted || scene.isStarted?.())) return false;
            // Some launches open a volume panel before the splash screen.
            // Navigate to its confirmation button without changing the volume.
            if (scene.constructor.name==="Scene_VolumeCheck" && scene._dcpPanelWindow &&
                    Array.isArray(scene._dcpRows) && !SceneManager.isSceneChanging() && !scene.isBusy()) {
                const panel = scene._dcpPanelWindow;
                const key = panel._dcpFocusIdx!==scene._dcpRows.length ? 40 :
                    panel._dcpBottomAction==="reset" ? 39 : 13;
                pocketKey(key,true);
                setTimeout(()=>pocketKey(key,false),130);
            }
            if (scene.constructor.name === "Scene_SplashScreen" && !Input._currentState.ok) {
                pocketKey(13,true);
                setTimeout(() => pocketKey(13,false),160);
            }
            return /^Scene_(Custom)?Title\d*$/.test(scene.constructor.name) ||
                (window.Scene_Map && scene instanceof Scene_Map);
        },null,{timeout:60000, polling:350});
        if (failEffects && !await page.evaluate(() => !!window.__testEffectsFailed &&
            !!Graphics._app?.renderer?.gl && !Graphics._effekseer))
            throw new Error("Particle fallback was not exercised");
    }
    try {
        if (fromPc) {
            phase = "source";
            const request = process.argv.find(arg=>arg.startsWith("--pc-slot="))?.slice(10) ?? "1";
            if (request!=="auto" && (!/^\d+$/.test(request) || !Number.isSafeInteger(Number(request)) ||
                    (type==="MV" && Number(request)===0))) throw Error("Invalid slot");
            const original = pcSlot(game,request==="auto" ? request : Number(request));
            if (!original) throw Error("No standard slot");
            const slot = original.slot;
            await page.addInitScript(({origin,state})=>{
                if (location.origin===origin && window===top) window.__testImport=state;
            },{origin,state:original});
            phase = "title";
            await boot();
            phase = "load";
            if (process.argv.includes("--pc-diagnose")) {
                const checks = await page.evaluate(async ({slot,type})=>{
                    const status = {};
                    try {
                        const sm = StorageManager, dm = DataManager;
                        const name = type==="MV" ? slot : dm.makeSavename(slot);
                        status.exists = !!(await sm.exists(name));
                        const info = type==="MV" ? dm.loadSavefileInfo(slot) : dm.savefileInfo(slot);
                        status.index = !!info;
                        if (info && typeof info.title==="string") status.sameTitle=info.title===$dataSystem.gameTitle;
                        if (dm.isThisGameFile) status.accepted=!!dm.isThisGameFile(slot);
                        if (type==="MV") {
                            const raw = sm.load(slot);
                            status.decoded = typeof raw==="string" && raw.length>0;
                            const data = JSON.parse(raw);
                            status.structure = !!(data && data.party && data.player && data.map);
                        }
                    } catch { status.incomplete = true; }
                    return Object.fromEntries(Object.entries(status).filter(([,v])=>typeof v==="boolean"));
                },{slot,type});
                console.log("PC checks",id,checks);
            }
            const loadResult = await page.evaluate(async slot => {
                let step = "loadGame";
                try {
                    const before = window.$gameParty;
                    if ((await DataManager.loadGame(slot)) === false) return "load refused";
                    step = "validate";
                    if (!$gameMap.mapId()) return "map not set";
                    if (before === $gameParty) return "party unchanged";
                    if (!($gamePlayer instanceof Game_Player)) return "unexpected player type";
                    if (!($gameParty instanceof Game_Party)) return "unexpected party type";
                    step = "goto";
                    SceneManager.goto(Scene_Map);
                    step = "afterLoad";
                    $gameSystem.onAfterLoad();
                    return "ok";
                } catch (error) {
                    const sources = String(error.stack || "").match(/\/js\/(?:plugins\/)?[\w.-]+\.js:\d+/g) || [];
                    const kind = error instanceof TypeError ? "type" : error instanceof ReferenceError ?
                        "reference" : error instanceof RangeError ? "range" : "other";
                    return [step,kind,...sources.slice(0,4)].join(" ");
                }
            },slot);
            if (loadResult!=="ok") {
                if (process.argv.includes("--pc-diagnose")) console.log("PC error",id,loadResult);
                throw Error("load failed");
            }
            phase = "map";
            await page.waitForFunction(() => SceneManager._scene instanceof Scene_Map &&
                (SceneManager._sceneStarted || SceneManager._scene.isStarted?.()) &&
                $gameMap.mapId()>0, null, {timeout:45000});
            phase = "save";
            const next = await page.evaluate(async slot => {
                const map = $gameMap.mapId();
                $gameSystem.onBeforeSave();
                if (await DataManager.saveGame(slot) === false) throw Error("save failed");
                return {map, state:window.__testExport()};
            },slot);
            const updated = next.state.files.find(([name])=>name===original.files[1][0])?.[1];
            if (!updated || updated === original.files[1][1])
                throw Error("slot did not change");
            phase = "reopen";
            await page.goto("about:blank");
            // The bridge prioritizes the updated copy regardless of init script order.
            await page.addInitScript(({origin,state})=>{
                if (location.origin===origin && window===top) window.__pcResaved=state;
            },{origin,state:next.state});
            await boot();
            const ok = await page.evaluate(async ({slot,map,name,bytes})=>{
                if (window.__testExport().files.find(([path])=>path===name)?.[1] !== bytes) return false;
                const before = window.$gameParty;
                return (await DataManager.loadGame(slot))!==false && $gameMap.mapId()===map &&
                    $gameParty!==before && $gameParty instanceof Game_Party && $gamePlayer instanceof Game_Player;
            },{slot,map:next.map,name:original.files[1][0],bytes:updated});
            if (!ok) throw Error("reload failed");
            console.log(id,version,"PC",original.source,"PASS");
            return true;
        }
        if (storageOnly) {
            for (let revision=0;revision<=2;revision++) {
                phase = "storage revision " + revision;
                await page.goto(origin+"/index.html",{timeout:25000,waitUntil:"domcontentloaded"});
                await page.waitForFunction(()=>window.__storageCheck,null,{timeout:20000});
                const state = await page.evaluate(()=>window.__storageCheck);
                if (state!=="ready") throw Error(state);
                if (revision && !await page.evaluate(i=>window.__readSlot(i),revision)) throw Error("Wrong slot data");
                if (revision<2 && !await page.evaluate(i=>window.__writeSlot(i),revision+1)) throw Error("Save failed");
                await page.goto("about:blank");
            }
            console.log(id,version,"web storage PASS");
            return true;
        }
        if (effectsOnly) {
            await page.goto(origin + "/index.html", {timeout:25000, waitUntil:"domcontentloaded"});
            await page.waitForFunction(() => /^(PASS|FAIL) /.test(window.__effectCheck),null,{timeout:30000});
            const state = await page.evaluate(() => window.__effectCheck);
            console.log(id,version,"effects",state);
            return state.startsWith("PASS ");
        }
        await boot();
        let checkNameBox = false;
        if (process.argv.includes("--plugin-check")) {
            phase = "plugin setup";
            const checks = await page.evaluate(()=>{
                const results = [];
                const active = name => $plugins.find(p=>p && p.status && p.name===name);
                if (active("DCP_Core") && active("DCP_CoreValidate") &&
                        active("DCP_CoreDungeon") && active("DCP_CoreCombat")) {
                    const features = ["validateSaveState","generateFloor","canEscapeBattle"];
                    if (!features.every(name=>typeof window.DCP?.[name]==="function"))
                        throw Error("Missing DCP browser plugin exports");
                    results.push("DCP_CoreValidate","DCP_CoreDungeon","DCP_CoreCombat");
                }
                const speed = active("IncreaseSpeed");
                if (speed) {
                    const walk = Number(speed.parameters["Walking Speed"]);
                    const dash = Number(speed.parameters["Dash Speed"]);
                    const player = Object.create($gamePlayer);
                    player.isDashing = ()=>false;
                    if (player.realMoveSpeed()!==walk) throw Error("walking speed");
                    player.isDashing = ()=>true;
                    if (player.realMoveSpeed()!==walk+dash) throw Error("dash speed");
                    results.push("speed");
                }
                if (active("Patch_YMC_NameBox") && active("YEP_MessageCore")) {
                    if (typeof window.Window_NameBox!=="function") throw Error("name box not defined");
                    results.push("name-box");
                }
                if (active("Hshan_MultipleLineProfile")) {
                    if (!Array.isArray(Hshan.MultipleLineProfile.allActorProfiles)) throw Error("profiles");
                    results.push("profiles");
                }
                if (active("YEP_QuestJournal")) {
                    if (typeof Window_QuestData._questNoDataFmt!=="string" ||
                        typeof JSON.parse(Yanfly.Param.QuestDataWindow["Quest Data Format"])!=="string" ||
                        typeof Window_QuestList.prototype.makeExtraListC!=="function") throw Error("quest data");
                    results.push("quest");
                }
                return results;
            });
            if (!checks.length) throw Error("No tested plugin found");
            checkNameBox = checks.includes("name-box");
            console.log("Plugins",id,checks.join(","));
        }
        async function checkControls(sceneName) {
            phase = sceneName+" mouse + keyboard";
            const problem = await page.evaluate(() => {
                const keys = [], events = [];
                const canvas = Graphics._canvas;
                const bounds = canvas.getBoundingClientRect();
                const x = (bounds.left + bounds.width/2) / innerWidth;
                const y = (bounds.top + bounds.height/2) / innerHeight;
                const keyboard = event=>keys.push([event.code,event.which,event.location,event.altKey]);
                const mouse = event=>events.push([event.type,event.button,event.buttons,event.deltaY]);
                const types = ["mousedown","mouseup","mousemove","contextmenu","wheel"];
                window.addEventListener("keydown",keyboard,true);
                types.forEach(type=>window.addEventListener(type,mouse,true));
                try {
                    for (const code of [18,103,219,118]) pocketKey(code,true);
                    pocketRelease();
                    if (keys.map(k=>k[0]).join()!=="AltLeft,Numpad7,BracketLeft,F7" ||
                        keys[1][1]!==103 || keys[1][2]!==3 || !keys[1][3]) return "extended keyboard";
                    // F7 opens the game's manual report dialog. Use its normal
                    // close key before inspecting mouse input on the canvas.
                    if (document.getElementById("dcpErrorOverlay")?.dataset.mode==="manual") {
                        pocketKey(27,true);
                        pocketKey(27,false);
                        if (document.getElementById("dcpErrorOverlay")) return "report dialog still open";
                        Input.clear();
                    }
                    TouchInput.clear();
                    pocketMouse("down",x,y,0);
                    TouchInput.update();
                    if (!TouchInput.isPressed() || !TouchInput.isTriggered()) {
                        const layers=document.elementsFromPoint(x*innerWidth,y*innerHeight);
                        return "left press "+JSON.stringify([TouchInput.isPressed(),TouchInput.isTriggered(),
                            layers.slice(0,6).map(node=>[node.tagName,node.id,node.className].join(".").slice(0,32))]);
                    }
                    pocketMouse("move",x+0.04,y,0);
                    TouchInput.update();
                    if (!TouchInput.isPressed() || TouchInput.x<=Graphics.width/2) return "drag";
                    pocketMouse("up",x+0.04,y,0);
                    TouchInput.update();
                    if (!TouchInput.isReleased() || TouchInput.isPressed()) return "left release";
                    pocketMouse("down",x,y,2);
                    pocketMouse("up",x,y,2);
                    TouchInput.update();
                    if (!TouchInput.isCancelled()) return "right press";
                    pocketMouse("down",x,y,1);
                    pocketMouse("up",x,y,1);
                    if (!events.some(e=>e[0]==="mousedown" && e[1]===1 && e[2]===4)) return "middle press";
                    const pos = events.length;
                    pocketMouse("down",x,y,3);
                    pocketMouse("move",x+0.02,y,3);
                    pocketMouse("up",x+0.02,y,3);
                    if (events.length!==pos+2 || events.slice(pos).some(e=>e[0]!=="mousemove" || e[2]!==0))
                        return "hover";
                    for (const sign of [-1,1]) {
                        pocketMouse("wheel",sign);
                        TouchInput.update();
                        if (TouchInput.wheelY*sign<=0) return "wheel";
                    }
                    return "";
                } finally {
                    pocketRelease();
                    TouchInput.clear();
                    Input.clear();
                    window.removeEventListener("keydown",keyboard,true);
                    types.forEach(type=>window.removeEventListener(type,mouse,true));
                }
            });
            if (problem) throw Error(problem);
            console.log("Controls",id,sceneName,"PASS");
        }
        if (process.argv.includes("--controls")) await checkControls("entry");
        if (process.argv.includes("--tap")) {
            phase = "short tap";
            const received = await page.evaluate(async () => {
                const action = Input.keyMapper[37];
                if (!action || !Input._previousState) return false;
                let observed = false;
                const onRelease = event => {
                    if (event.keyCode === 37) observed = !!Input._previousState[action];
                };
                document.addEventListener("keyup",onRelease,true);
                try {
                    pocketTouchKey(37,true);
                    pocketTouchKey(37,false);
                    const until = performance.now()+1200;
                    while (Input._currentState[action] && performance.now()<until)
                        await new Promise(resolve=>setTimeout(resolve,16));
                    return observed && !Input._currentState[action];
                } finally {
                    document.removeEventListener("keyup",onRelease,true);
                    pocketRelease();
                }
            });
            if (!received) throw new Error("Engine missed a short tap");
        }
        phase = "input + save";
        const ok = await page.evaluate(async ({type,web}) => {
            const payload = {test: "저장 テスト 🎲", n: 73};
            const sm = window.StorageManager;
            pocketKey(37, true);
            const pressed = Input._currentState.left;
            pocketKey(37, false);
            if (!pressed || Input._currentState.left || !!sm.isLocalMode()===web) return false;
            if (type === "MV") {
                sm.save(91, JSON.stringify(payload));
                const valid = JSON.parse(sm.load(91)).test === payload.test;
                sm.remove(91);
                return valid;
            }
            await sm.saveObject("test", payload);
            await sm.saveObject("test", payload);
            const valid = (await sm.loadObject("test")).test === payload.test;
            await sm.remove("test");
            return valid;
        }, {type,web});
        if (!ok) throw new Error("input/save");
        phase = "map";
        const direct = await page.evaluate(() => {
            if (SceneManager._scene instanceof Scene_Map) return true;
            const scene = SceneManager._scene;
            if (!SceneManager.isSceneChanging() && scene._commandWindow && scene.commandNewGame) {
                scene._commandWindow.selectSymbol?.("newGame");
                scene.commandNewGame();
            }
            return false;
        });
        // Walk visible setup screens using the same input paths as a player.
        let skipRequested = false;
        for (let i=0; i<38; i++) {
            await page.waitForTimeout(850);
            const next = await page.evaluate(skipRequested => {
                const scene = SceneManager._scene;
                if (scene instanceof Scene_Map) return "map";
                if (!scene || SceneManager.isSceneChanging()) return;
                // An opening demo can return to the title after the first command.
                if (scene instanceof Scene_Title && scene._commandWindow && scene.commandNewGame &&
                    scene.isActive() && !scene.isBusy() && scene._commandWindow.currentSymbol?.() !== undefined) {
                    scene._commandWindow.selectSymbol?.("newGame");
                    if (scene._commandWindow.currentSymbol() === "newGame") {
                        scene.commandNewGame();
                        return;
                    }
                }
                const button = scene._ctl?.find?.(entry => entry.id === "next" && !entry.disabled);
                if (button) {
                    const rect = Graphics._canvas.getBoundingClientRect();
                    return [rect.x + (button.x + button.w/2) * rect.width/Graphics.width,
                        rect.y + (button.y + button.h/2) * rect.height/Graphics.height];
                }
                // Use the in-game skip prompt when a prologue offers one.
                const key = scene.constructor.name === "Scene_WWOpening" && !skipRequested ? 88 : 13;
                pocketKey(key,true);
                setTimeout(() => pocketKey(key,false),180);
                if (key === 88) return "skip";
            }, skipRequested);
            if (next === "map") break;
            if (next === "skip") skipRequested = true;
            if (Array.isArray(next)) await page.touchscreen.tap(...next);
        }
        await page.waitForFunction(() => SceneManager._scene instanceof Scene_Map &&
            (SceneManager._sceneStarted || SceneManager._scene.isStarted?.()) &&
            $gameMap.mapId() > 0, null, {timeout:35000, polling:200});
        if (process.argv.includes("--map-controls")) await checkControls("map");
        if (process.argv.includes("--overlay-check")) {
            phase = "Ctrl+C menu";
            const toggle = () => page.evaluate(() => {
                pocketKey(17,true); pocketKey(67,true); pocketKey(67,false); pocketKey(17,false);
            });
            await toggle();
            const panel = page.locator("#cheat-root .cheat-window");
            await panel.waitFor({state:"visible",timeout:5000});
            await page.waitForTimeout(550);
            const nav=panel.locator("button.navigation-item");
            await nav.nth(1).tap({timeout:3000});
            await page.waitForTimeout(350);
            await nav.first().tap({timeout:3000});
            await page.waitForTimeout(350);
            for (let i=0;i<2;i++) {
                await panel.locator("button.navigation-toggle").tap({timeout:3000});
                await page.waitForTimeout(450);
            }
            const field=panel.locator(".field-input:visible").first();
            await field.tap({timeout:3000});
            if (!await field.evaluate(n=>document.activeElement===n)) throw Error("Missing field focus");
            const palette=panel.locator(".palette-input").first();
            await palette.tap({timeout:3000});
            if (!await palette.evaluate(n=>document.activeElement===n)) throw Error("Missing search focus");
            await page.keyboard.insertText("입력검사");
            if (!await palette.evaluate(n=>n.value.includes("입력검사"))) throw Error("Input not accepted");
            await palette.fill("");
            await page.keyboard.press("Escape");
            await page.evaluate(()=>document.activeElement.blur());
            if (await panel.isVisible()) await toggle();
            await panel.waitFor({state:"hidden",timeout:4000});
            if (!await page.evaluate(()=>window.__menuStates.join(",")==="true,false"))
                throw Error("Native touch mode was not restored");
            const stored=await page.evaluate(()=>{
                const files=new Map(window.__testExport().files);
                const name="www/cheat-settings/kv-storage.json";
                if (files.has(name+".unfinished") || !files.has(name)) return false;
                return !!JSON.parse(new TextDecoder().decode(Uint8Array.from(atob(files.get(name)),c=>c.charCodeAt(0))));
            });
            if (!stored || diagnostics.has("file-access")) throw Error("Overlay settings write failed");
            console.log("Overlay",id,"PASS touch, focus, Korean text, settings and close");
        }
        if (checkNameBox) {
            // Popup plugins route this method through the owning message
            // window. Use the actual map window, never call its prototype.
            const valid = await page.evaluate(()=>{
                const box = SceneManager._scene._messageWindow?._nameWindow;
                if (!(box instanceof Window_NameBox)) return false;
                const expected = Number(PluginManager.parameters("Patch_YMC_NameBox").StandardPadding);
                return box.standardPadding()===expected && typeof box.updateBackground==="function";
            });
            if (!valid) throw Error("name box padding");
        }
        if (reopen || process.argv.includes("--roundtrip")) {
            phase = "in-game save";
            if (await page.evaluate(() => !$gameParty.members().length)) {
                // Some intros start with an empty party. Advance dialogue before
                // asking plugins for metadata about the party leader.
                for (let i=0; i<25; i++) {
                    await page.waitForTimeout(700);
                    if (await page.evaluate(() => {
                        if ($gameParty.members().length && SceneManager._scene instanceof Scene_Map) return true;
                        pocketKey(13,true);
                        setTimeout(() => pocketKey(13,false),150);
                    })) break;
                }
            }
            const savedState = await page.evaluate(async () => {
                let slot = 1;
                const before = $gameMap.mapId();
                const previous = DataManager._globalInfo?.slice() || [];
                $gameSystem.onBeforeSave();
                const saved = await DataManager.saveGame(slot);
                if (saved === false) throw new Error("save returned false");
                // Run-based plugins choose the actual slot themselves. Look up
                // the newly written entry rather than assuming it was slot 1.
                if (Array.isArray(DataManager._globalInfo)) {
                    const changed = DataManager._globalInfo.reduce((ids,info,i) => {
                        if (info && info.timestamp !== previous[i]?.timestamp) ids.push(i);
                        return ids;
                    },[]);
                    if (changed.length === 1) slot = changed[0];
                }
                return {slot,before};
            });
            if (reopen) {
                phase = "reopen";
                // Recreate the document, classes and game globals. Carry only the
                // private test files, never a serialized live engine object.
                const snapshot = web ? null : await page.evaluate(() => window.__testExport());
                await page.goto("about:blank");
                if (snapshot) await page.addInitScript(state => { window.__testImport = state; }, snapshot);
                await boot();
            }
            if (web && type==="MV" && process.argv.includes("--diagnostics")) {
                const checks = await page.evaluate(slot=>{
                    const sm = StorageManager, dm = DataManager;
                    const info = dm.loadGlobalInfo()?.[slot];
                    return {file:!!sm.exists(slot),index:!!info,
                        gameId:info?.globalId===dm._globalId,title:info?.title===$dataSystem.gameTitle,
                        accepted:!!dm.isThisGameFile(slot)};
                },savedState.slot);
                console.log("Web checks",id,JSON.stringify(checks));
            }
            if (web && type==="MZ" && reopen) {
                const listed = await page.evaluate(slot=>!!DataManager.savefileInfo(slot) &&
                    StorageManager.exists(DataManager.makeSavename(slot)), savedState.slot);
                if (!listed) throw Error("Missing web save index or slot");
            }
            const result = await page.evaluate(async ({slot,before}) => {
                const originalParty = window.$gameParty;
                const loaded = await DataManager.loadGame(slot);
                if (loaded === false) return "load returned false";
                if ($gameMap.mapId() !== before || $gameParty === originalParty ||
                    !($gameParty instanceof Game_Party) || !($gamePlayer instanceof Game_Player))
                    return "game state was not restored";
                return "ok";
            },savedState);
            if (result !== "ok") throw new Error(result);
        }
        if (legacySyntax) {
            console.log("Legacy syntax",id,rejected.size,retried.size);
            if (!rejected.size || retried.size!==rejected.size || diagnostics.has("syntax"))
                throw Error("Missing legacy fallback");
        }
        if (launchFiles) stageLaunch(game,launchFiles);
        console.log(id, version, count, "OK", failEffects ? "simulated failure " + phase : phase,
            direct ? "direct map" : "title", "messages", errors.length);
        return true;
    } catch (e) {
        if (fromPc) {
            console.log(id,version,"PC FAIL",phase);
            return false;
        }
        const state = await page.evaluate(() => [window.SceneManager?._scene?.constructor?.name,
            window.SceneManager?._stopped, window.SceneManager?._sceneStarted, window.Graphics?.frameCount,
            document.visibilityState, document.querySelector("#ErrorPrinter")?.innerText?.slice(0,120),
            Object.values(window.ImageManager?._imageCache?._items || {}).filter(x=>!x.bitmap?.isReady()).length,
            window.SceneManager?._scene?._step, window.$gameParty?.members?.().length,
            document.readyState, window.SceneManager?._nextScene?.constructor?.name,
            window.SceneManager?._scene?.constructor?.name ? null : String(window.onload).slice(0,120)])
            .catch(() => "-");
        console.log(id, version, count, "FAIL", JSON.stringify({phase, state, missed, missing:[...missing],
            errors:Array.from(new Set(errors)).filter(msg=>!msg.includes("Content Security Poli")).slice(-6), reason:e.message.slice(0,180)}));
        return false;
    } finally {
        if (process.argv.includes("--diagnostics")) console.log("Diagnostics", id,
            [...diagnostics].sort().join(",") || "none");
        if (!fromPc && details.size) console.log("Details",id,JSON.stringify([...details].slice(0,6)));
        if (tracing) console.log("Trace",id,JSON.stringify([...trace]));
        clearTimeout(deadline);
        await ctx.close();
    }
}
(async () => {
    const n = process.argv.includes("--all") ? Infinity : Number(process.argv[3] ?? 2);
    const selected = [];
    for (const [type, list] of Object.entries(games)) {
        const sorted = list.sort((a,b) => a.count-b.count);
        const versions = new Map();
        for (const game of sorted) if (!versions.has(game.version)) versions.set(game.version, game);
        console.log(type, list.length, "games,", versions.size, "versions");
        const pool = process.argv.includes("--heavy") ? sorted.reverse() :
            Array.from(new Set([...versions.values(), ...sorted]));
        selected.push(...pool.slice(0,n));
        if (process.argv.includes("--extra")) selected.push(...sorted.slice(-5).reverse());
    }
    if (!n) return;
    const ids = process.argv.find(arg => arg.startsWith("--ids="))?.slice(6).split(",");
    let passed = 0;
    const cases = new Set(selected.filter(g => (!ids || ids.includes(g.id)) &&
        (!process.env.PLUGIN_COUNT || g.count === Number(process.env.PLUGIN_COUNT))));
    if (!cases.size) throw new Error("No MV/MZ projects found");
    if (process.argv.includes("--stage-launch") && (cases.size!==1 || !ids || ids.length!==1))
        throw Error("Select a single verified MV/MZ ID for the disposable test copy");
    const queue = cases.values();
    async function worker() {
        const browser = await chromium.launch({executablePath:process.env.CHROMIUM_PATH,
            chromiumSandbox:true, args:["--mute-audio","--enable-unsafe-swiftshader"]});
        const stream = await streams();
        try {
            for (const game of queue) {
                if (await test(browser, game, stream)) passed++;
                else process.exitCode = 1;
            }
        } finally { stream.close(); await browser.close(); }
    }
    await Promise.all(Array.from({length:process.argv.includes("--parallel") ? 2 : 1}, worker));
    console.log("Passed", passed, "of", cases.size);
})().catch(e => {console.error(e); process.exitCode = 1;});
