(() => {
    "use strict";
    const bridge = window.PocketHost;
    if (typeof window.globalThis === "undefined") Object.defineProperty(window,"globalThis",{
        value:window, writable:true, configurable:true
    });
    // Some Windows exports use newer syntax than the installed WebView.
    // Retry a classic script only if the original source cannot even parse.
    const chromeVersion = /Chrome\/(\d+)/.exec(window.navigator && window.navigator.userAgent);
    if (chromeVersion && Number(chromeVersion[1]) < 85) {
        if (!Object.fromEntries) Object.defineProperty(Object,"fromEntries",{
            configurable:true, writable:true, value(iterable) {
                const obj = {};
                for (const entry of iterable) {
                    if (Object(entry) !== entry) throw new TypeError("Expected entry");
                    Object.defineProperty(obj,entry[0],{value:entry[1],writable:true,enumerable:true,configurable:true});
                }
                return obj;
            }
        });
        let compiler;
        const Script = Function;
        const readScript = url => {
            const xhr = new XMLHttpRequest();
            xhr.open("GET",url,false);
            xhr.send();
            if (xhr.status !== 200) throw new Error("Script unavailable");
            return xhr.responseText;
        };
        window.addEventListener("error", event => {
            if (!(event.error instanceof SyntaxError) || !event.filename || !event.isTrusted) return;
            try {
                const url = new URL(event.filename);
                if (url.origin !== location.origin || !/^\/(?:js\/.+|cheat\/cheat)\.js$/i.test(url.pathname)) return;
                const original = Array.from(document.scripts).find(s => s.src === url.href);
                if (!original || original.type === "module" || original.integrity) return;
                const source = readScript(url.href);
                if (source.length > 4 * 1024 * 1024) return;
                try { Script(source); return; }
                catch (e) { if (!(e instanceof SyntaxError)) return; }
                if (!compiler) {
                    const api = {};
                    Script("exports","module","window","require","process",
                        readScript("/__pocket__/babel.min.js"))(api,{exports:api});
                    compiler = api;
                }
                const code = compiler.transform(source,{
                    sourceType:"script", compact:true, comments:false, retainLines:true,
                    plugins:["transform-optional-chaining","transform-nullish-coalescing-operator",
                        "transform-logical-assignment-operators","transform-optional-catch-binding",
                        "transform-class-properties","transform-private-methods","transform-private-property-in-object"]
                }).code;
                Script(code);
                // Inline insertion preserves top-level lexical bindings and
                // finishes before the engine receives the original load event.
                const replacement = document.createElement("script");
                Object.defineProperty(replacement,"src",{value:url.href});
                replacement.text = code + "\n//# sourceURL=" + url.href;
                document.head.appendChild(replacement);
                replacement.remove();
                event.preventDefault();
                event.stopImmediatePropagation();
            } catch (_) { /* Keep the original error and file position. */ }
        },true);
    }
    // The Windows user agent selects desktop audio formats but also changes
    // Pixi's mobile renderer preference. Restore the Android default before
    // the game creates its renderer. Do not replace canvas.getContext.
    if (bridge.desktop() && (!bridge.preferDesktopGraphics || !bridge.preferDesktopGraphics())) {
        document.addEventListener("load", e => {
            if (e.target.tagName !== "SCRIPT") return;
            if (/\/effekseer(?:\.min)?\.js(?:[?#]|$)/i.test(e.target.src) && legacyWebView())
                prepareLegacyEffects(window.effekseer);
            if (/\/rmmz_core\.js(?:[?#]|$)/i.test(e.target.src)) protectRenderer();
            if (!/\/pixi(?:\.min)?\.js(?:[?#]|$)/i.test(e.target.src)) return;
            const pixi = window.PIXI;
            if (pixi && pixi.settings && pixi.ENV && typeof pixi.ENV.WEBGL === "number" &&
                pixi.settings.PREFER_ENV === pixi.ENV.WEBGL2 && typeof pixi.ENV.WEBGL2 === "number")
                pixi.settings.PREFER_ENV = pixi.ENV.WEBGL;
            // A software or low-power adapter can supply a working WebGL
            // context even if the browser considers it slow. Pixi still tests
            // whether the context exists and has the necessary stencil buffer.
            if (pixi && pixi.settings && pixi.settings.FAIL_IF_MAJOR_PERFORMANCE_CAVEAT === true)
                pixi.settings.FAIL_IF_MAJOR_PERFORMANCE_CAVEAT = false;
        },true);
    }
    function legacyWebView() {
        const chrome = /Chrome\/(\d+)/.exec(window.navigator.userAgent);
        return chrome && Number(chrome[1]) <= 69;
    }
    // Effekseer 1.70's single-threaded Emscripten build uses three empty
    // JS stubs for integer imports. WebView 69 aborts during mutex setup
    // unless these return an explicit zero. Scope this to runtime loading.
    function prepareLegacyEffects(engine) {
        const wasm = window.WebAssembly;
        if (!wasm || !engine || typeof engine.initRuntime !== "function") return;
        const init = engine.initRuntime;
        engine.initRuntime = function(path, ready, failed) {
            if (!/(^|\/)effekseer\.wasm(?:[?#]|$)/i.test(path)) return init.apply(this,arguments);
            const instantiate = wasm.instantiate;
            function restore() {
                if (wasm.instantiate === load) wasm.instantiate = instantiate;
            }
            function load(bytes, imports) {
                const env = imports && imports.env;
                const names = ["pthread_mutexattr_init","pthread_mutexattr_settype","pthread_mutexattr_destroy"];
                if (!env || !env.glGetString || !env.alcOpenDevice ||
                    !names.every(name => typeof env[name] === "function" &&
                        /^function\s+\w+\s*\(\s*\)\s*\{\s*\}$/.test(Function.prototype.toString.call(env[name]))))
                    return instantiate.apply(this,arguments);
                restore();
                const fixed = Object.assign({},env);
                for (const name of names) fixed[name] = () => 0;
                return instantiate.call(this,bytes,Object.assign({},imports,{env:fixed}));
            }
            const cleanup = callback => function() {
                restore();
                if (callback) return callback.apply(this,arguments);
            };
            wasm.instantiate = load;
            try { return init.call(this,path,cleanup(ready),cleanup(failed)); }
            catch (e) { restore(); throw e; }
        };
    }
    // MZ drops a working Pixi application if its optional particle renderer
    // throws. Older WebViews have particularly little headroom for its buffers.
    function protectRenderer() {
        const graphics = window.Graphics;
        if (!graphics || typeof graphics._createEffekseerContext !== "function") return;
        const create = graphics._createEffekseerContext;
        graphics._createEffekseerContext = function() {
            const app = this._app, engine = window.effekseer;
            if (!app || !app.renderer || !app.renderer.gl || !engine)
                return create.apply(this,arguments);
            const factory = engine.createContext;
            const limited = legacyWebView() && typeof factory === "function";
            if (limited) engine.createContext = function() {
                const ctx = factory.apply(this,arguments);
                if (!ctx || typeof ctx.init !== "function") return ctx;
                const init = ctx.init;
                ctx.init = function(gl,options) {
                    return init.call(this,gl,Object.assign({
                        instanceMaxCount:1000, squareMaxCount:2500
                    },options));
                };
                return ctx;
            };
            let result;
            try { result = create.apply(this,arguments); }
            finally { if (limited) engine.createContext = factory; }
            if (this._app === null && !app.renderer.gl.isContextLost()) {
                if (typeof app.renderer.reset === "function") app.renderer.reset();
                this._effekseer = null;
                this._app = app;
                console.error("PocketRPG: Effekseer unavailable");
            }
            return result;
        };
    }
    const call = (op, file = "", value = "") => {
        const reply = JSON.parse(bridge.io(op, String(file), String(value)));
        if (reply.error) throw Object.assign(new Error(reply.error + ": " + file), {code: reply.error});
        return reply.data;
    };
    const quiet = () => {};
    const exit = () => bridge.exitGame();
    window.close = exit;
    window.addEventListener("error", e => {
        if (e.message) console.error(e.message + " @" + e.filename + ":" + e.lineno);
    });
    window.addEventListener("unhandledrejection", e => console.error(String(e.reason)));
    // Standard MV/MZ builds use keyCode, while plugins also inspect key and code.
    const keys = {
        8: "Backspace", 9: "Tab", 13: "Enter", 16: "Shift", 17: "Control", 27: "Escape",
        18: "Alt", 32: " ", 33: "PageUp", 34: "PageDown", 35: "End", 36: "Home",
        44: "PrintScreen", 45: "Insert", 46: "Delete", 144: "NumLock",
        37: "ArrowLeft", 38: "ArrowUp", 39: "ArrowRight", 40: "ArrowDown"
    };
    for (let i = 65; i <= 90; i++) keys[i] = String.fromCharCode(i + 32);
    for (let i = 48; i <= 57; i++) keys[i] = String.fromCharCode(i);
    for (let i = 112; i <= 123; i++) keys[i] = "F"+(i-111);
    const physical = {};
    const shifted = {};
    for (let i=0; i<10; i++) {
        keys[96+i] = String(i);
        physical[96+i] = "Numpad"+i;
        shifted[48+i] = ")!@#$%^&*("[i];
    }
    for (const [number,value,code,upper] of [
        [106,"*","NumpadMultiply"],[107,"+","NumpadAdd"],[109,"-","NumpadSubtract"],
        [110,".","NumpadDecimal"],[111,"/","NumpadDivide"],
        [186,";","Semicolon",":"],[187,"=","Equal","+"],[188,",","Comma","<"],
        [189,"-","Minus","_"],[190,".","Period",">"],[191,"/","Slash","?"],
        [192,"\x60","Backquote","~"],[219,"[","BracketLeft","{"],[220,"\\","Backslash","|"],
        [221,"]","BracketRight","}"],[222,"'","Quote",'"']
    ]) {
        keys[number] = value;
        physical[number] = code;
        if (upper) shifted[number] = upper;
    }
    const held = new Set();
    const modifiers = () => ({shiftKey:held.has(16),ctrlKey:held.has(17),altKey:held.has(18)});
    window.pocketKey = (n, down) => {
        if (!keys[n] || down === held.has(n)) return;
        if (down) held.add(n); else held.delete(n);
        const value = keys[n];
        const key = held.has(16) && value.length === 1 ? shifted[n] || value.toUpperCase() : value;
        const modifier = n === 16 || n === 17 || n === 18;
        const numpad = (n>=96 && n<=111) || n===144;
        const location = modifier ? 1 : numpad ? 3 : 0;
        const code = physical[n] || (modifier ? value + "Left" : n === 32 ? "Space" :
            n >= 48 && n <= 57 ? "Digit" + value : value.length === 1 ? "Key" + value.toUpperCase() : value);
        const e = new KeyboardEvent(down ? "keydown" : "keyup", {
            key, code, location, keyCode: n, which: n, bubbles: true, cancelable: true, ...modifiers()
        });
        if (e.keyCode !== n) Object.defineProperty(e, "keyCode", {value: n});
        if (e.which !== n) Object.defineProperty(e, "which", {value: n});
        (document.activeElement || document).dispatchEvent(e);
    };
    // A complete tap can arrive between two Input.update calls on a slow
    // WebView. Wait for the engine to see the press before releasing it.
    // Leave plugin-only keys and already sampled presses on the normal path.
    const pending = new Map();
    function stopWaiting(n) {
        const job = pending.get(n);
        if (!job) return;
        pending.delete(n);
        cancelAnimationFrame(job.frame);
        clearTimeout(job.timeout);
        window.pocketKey(n, false);
    }
    window.pocketTouchKey = (n, down, cancelled) => {
        if (cancelled) {
            stopWaiting(n);
            return window.pocketKey(n, false);
        }
        if (down) {
            stopWaiting(n);
            window.pocketKey(n, true);
            return;
        }
        if (!held.has(n) || pending.has(n)) return;
        const input = window.Input;
        const action = input && input.keyMapper && input.keyMapper[n];
        const state = input && input._currentState;
        const sampled = () => !action || !state || state !== input._currentState ||
            !state[action] || !input._previousState || input._previousState[action];
        if (sampled()) return window.pocketKey(n, false);
        const job = {};
        const poll = () => {
            if (pending.get(n) !== job) return;
            if (sampled()) stopWaiting(n);
            else job.frame = requestAnimationFrame(poll);
        };
        pending.set(n, job);
        job.frame = requestAnimationFrame(poll);
        job.timeout = setTimeout(() => {
            if (pending.get(n) === job) stopWaiting(n);
        }, 500);
    };
    // Android reports the touch as a fraction of the WebView. The CSS
    // viewport can have a different size due to meta viewport and zoom.
    let mouseX = 0.5, mouseY = 0.5, mouseDown = null;
    function mouseEvent(type,button,deltaY) {
        const view = window.visualViewport;
        const x = Math.floor(view ? view.offsetLeft + view.width * mouseX : window.innerWidth * mouseX);
        const y = Math.floor(view ? view.offsetTop + view.height * mouseY : window.innerHeight * mouseY);
        const target = document.elementFromPoint(x,y) || document;
        const EventClass = type === "wheel" ? WheelEvent : MouseEvent;
        const event = new EventClass(type,{
            view:window, bubbles:true, cancelable:true, clientX:x, clientY:y,
            button, buttons:mouseDown ? [1,4,2][mouseDown.button] : 0, deltaY, ...modifiers()
        });
        target.dispatchEvent(event);
        return target;
    }
    function releaseMouse(cancel) {
        if (!mouseDown) return;
        const {button,target} = mouseDown;
        mouseDown = null;
        const end = mouseEvent("mouseup",button);
        if (!cancel && target === end) {
            if (button===2) mouseEvent("contextmenu",button);
            mouseEvent(button===0 ? "click" : "auxclick",button);
        }
    }
    window.pocketMouse = (action,x,y,button) => {
        if (action==="cancel") return releaseMouse(true);
        if (action==="wheel") {
            mouseEvent("wheel",0,x<0 ? -120 : 120);
            return;
        }
        if (!Number.isFinite(x) || !Number.isFinite(y)) return;
        mouseX = Math.max(0,Math.min(0.999999,x));
        mouseY = Math.max(0,Math.min(0.999999,y));
        if (action==="down") {
            releaseMouse(true);
            mouseEvent("mousemove",0);
            if (button===0 || button===1 || button===2) {
                const press = mouseDown = {button};
                press.target = mouseEvent("mousedown",button);
            }
        } else if (action==="move") mouseEvent("mousemove",0);
        else if (action==="up") releaseMouse(false);
    };
    window.pocketRelease = () => {
        releaseMouse(true);
        pending.forEach((_, n) => stopWaiting(n));
        held.forEach(n => window.pocketKey(n, false));
    };
    window.addEventListener("blur", window.pocketRelease);
    const resume = () => {
        const ctx = window.WebAudio && window.WebAudio._context;
        if (ctx && ctx.state === "suspended") ctx.resume().catch(quiet);
    };
    window.addEventListener("touchstart", resume, true);
    window.addEventListener("mousedown", resume, true);
    // RPG Maker's document touch handlers cancel the browser's native click,
    // caret and focus. Keep these gestures inside the HTML menu instead.
    if (typeof MutationObserver !== "undefined") {
        const insideMenu = e => e.target && e.target.closest && e.target.closest("#cheat-root");
        for (const name of ["touchstart","touchmove","touchend","touchcancel"]) {
            window.addEventListener(name, e => {
                if (insideMenu(e)) e.stopPropagation();
            }, {capture:true,passive:true});
        }
        const watchMenu = () => {
            let root, open = false;
            const sync = () => {
                const next = document.getElementById("cheat-root");
                if (root !== next) {
                    menu.disconnect();
                    root = next;
                    if (root) menu.observe(root,{childList:true});
                }
                const visible = !!(root && root.querySelector(".cheat-window"));
                if (visible !== open) {
                    open = visible;
                    if (bridge.menuVisible) bridge.menuVisible(open);
                }
            };
            const menu = new MutationObserver(sync);
            new MutationObserver(sync).observe(document.body,{childList:true});
            sync();
        };
        document.addEventListener("DOMContentLoaded",watchMenu,{once:true});
    }
    window.addEventListener("keydown", resume, true);
    // Only repair known malformed parameter shapes, in memory and before
    // PluginManager.setup consumes them. Do not change the global JSON parser.
    function fixQuestWindow(params) {
        const field = "Quest Data Window";
        if (typeof params[field] !== "string") return;
        try {
            const settings = JSON.parse(params[field]);
            let changed = false;
            // These two note fields are JSON strings inside a JSON object.
            // Some translations drop only the outer quotes of the notes.
            for (const key of ["No Data Text","Quest Data Format"]) {
                const note = settings[key];
                if (typeof note !== "string" || !note || /^"|"$/.test(note)) continue;
                try { JSON.parse(note); } catch {
                    const quoted = '"' + note + '"';
                    if (typeof JSON.parse(quoted) !== "string") continue;
                    settings[key] = quoted;
                    changed = true;
                }
            }
            if (changed) params[field] = JSON.stringify(settings);
        } catch { /* Unknown data is left intact. */ }
    }
    document.addEventListener("load", e => {
        if (e.target.tagName !== "SCRIPT" || !/\/plugins\.js(?:[?#]|$)/i.test(e.target.src) ||
            !Array.isArray(window.$plugins)) return;
        const windows = bridge.desktop();
        if (windows) {
            // The patch references Window_NameBox at script evaluation time.
            const active = name => $plugins.findIndex(p=>p && p.status && p.name===name);
            const patch = active("Patch_YMC_NameBox"), dependency = active("YEP_MessageCore");
            if (patch>=0 && patch<dependency) {
                const [entry] = $plugins.splice(patch,1);
                $plugins.splice(dependency,0,entry);
            }
        }
        for (const plugin of $plugins) {
            if (!plugin || !plugin.status || !plugin.parameters) continue;
            const params = plugin.parameters;
            if (windows && plugin.name==="Hshan_MultipleLineProfile" && params.AllActorProfiles==="")
                params.AllActorProfiles = "[]";
            if (windows && plugin.name==="YEP_QuestJournal") fixQuestWindow(params);
            // This plugin evaluates a boolean directly from translated text.
            if (plugin.name === "TkoolMV_PluginCommandBook") {
                for (const key of ["制御文字の拡張", "スクリプトに制御文字適用", "呼び出し元スキルの記録を使わない"]) {
                    if (params[key] === "네" || params[key] === "예") params[key] = "true";
                    if (params[key] === "아니요" || params[key] === "아니오") params[key] = "false";
                }
            }
            // This optional intro plugin preloads every logo into MV's global
            // readiness queue. Keep all entries except confirmed missing files.
            if (bridge.desktop() && plugin.name === "LL_SprashScreenMV" && params.splashImages) {
                try {
                    const images = JSON.parse(params.splashImages);
                    const present = images.filter(row => {
                        const name = JSON.parse(row).imageName;
                        if (typeof name !== "string" || !name || /[\\/:]/.test(name)) return true;
                        const base = "img/system/" + name;
                        return call("exists", base + ".png") !== false ||
                            call("exists", base + ".rpgmvp") !== false;
                    });
                    if (present.length !== images.length) {
                        params.splashImages = JSON.stringify(present);
                        console.warn("Skipped missing optional intro image");
                    }
                } catch { /* Preserve ambiguous entries and provider errors. */ }
            }
            if (/^YEP_X_MoreQuests\d+$/.test(plugin.name)) {
                for (const name of Object.keys(params)) {
                    if (/^Quest \d+$/.test(name) && /^-{3,}$/.test(params[name])) params[name] = "null";
                }
            }
            if (plugin.name === "LL_MenuScreenCustom" && typeof params.menuHelpTexts === "string") {
                try { JSON.parse(params.menuHelpTexts); } catch {
                    const fixed = params.menuHelpTexts.replace(/([^\\])",\\"helpText\\"/g, '$1\\",\\"helpText\\"');
                    try {
                        const entries = JSON.parse(fixed);
                        if (Array.isArray(entries) && entries.every(item => {
                            const record = JSON.parse(item);
                            return typeof record.symbol === "string" && typeof record.helpText === "string";
                        })) params.menuHelpTexts = fixed;
                    } catch { /* Leave unknown formats for the original plugin. */ }
                }
            }
        }
    }, true);
    function webMZStorage(sm, dm) {
        if (!sm || !dm) return;
        // Early builds pass promises to then() instead of callbacks. A
        // navigation can cancel the real write after the quota probe succeeds.
        if (/\.then\(\s*localforage\.setItem\(/.test(String(sm.saveToForage)) &&
            /\.then\(\s*this\.updateForageKeys\(\)/.test(String(sm.saveToForage))) {
            sm.saveToForage = async function(name, data) {
                const probe = this.forageTestKey(), key = this.forageKey(name);
                await localforage.setItem(probe, data);
                await localforage.removeItem(probe);
                await localforage.setItem(key, data);
                return this.updateForageKeys();
            };
        }
        if (/\.then\(\s*this\.updateForageKeys\(\)/.test(String(sm.removeForage))) {
            sm.removeForage = async function(name) {
                await localforage.removeItem(this.forageKey(name));
                return this.updateForageKeys();
            };
        }
        // The engine starts writing "global" without returning its promise.
        // Keep all engine/plugin hooks, but don't leave the save scene until
        // the slot index has been committed too.
        if (typeof sm.saveObject !== "function" || typeof dm.saveGame !== "function" ||
            !/StorageManager\.saveObject\(["']global["']/.test(String(dm.saveGlobalInfo))) return;
        const saveObject = sm.saveObject, saveGame = dm.saveGame;
        let indexWrite;
        sm.saveObject = function(name) {
            const result = saveObject.apply(this, arguments);
            if (name === "global") indexWrite = result;
            return result;
        };
        dm.saveGame = async function() {
            const previous = indexWrite;
            const result = await saveGame.apply(this, arguments);
            if (indexWrite !== previous) await indexWrite;
            return result;
        };
    }
    let defaultSaveInfo;
    document.addEventListener("load", e => {
        if (e.target.tagName !== "SCRIPT") return;
        const src = e.target.src;
        // Save File Extras reads a leader's level even during prologue maps
        // with no party. Keep the engine's ordinary metadata on those maps.
        if (defaultSaveInfo && /\/Save(?:%20| )File(?:%20| )Extras\.js(?:[?#]|$)/i.test(src)) {
            const extra = DataManager.makeSavefileInfo;
            DataManager.makeSavefileInfo = function() {
                const empty = window.$gameParty && !$gameParty.members().length;
                return (empty ? defaultSaveInfo : extra).apply(this, arguments);
            };
        }
        if (!/\/(?:rpg|rmmz)_managers\.js(?:[?#]|$)/i.test(src)) return;
        // A few MV builds shorten the title at a full-width space when
        // writing the index, but compare the full title when loading from
        // web storage. Keep the engine's original slot validation intact.
        const dm = window.DataManager;
        if (!bridge.desktop() && /\/rmmz_managers\.js(?:[?#]|$)/i.test(src))
            webMZStorage(window.StorageManager, dm);
        if (!bridge.desktop() && /\/rpg_managers\.js(?:[?#]|$)/i.test(src) &&
            dm && typeof dm.makeSavefileInfo === "function" &&
            /savefile\.title\s*===\s*\$dataSystem\.gameTitle\s*[);]/.test(String(dm.isThisGameFile)) &&
            /\$dataSystem\.gameTitle\.replace\(/.test(String(dm.makeSavefileInfo))) {
            const makeInfo = dm.makeSavefileInfo;
            dm.makeSavefileInfo = function() {
                const info = makeInfo.apply(this, arguments);
                const title = window.$dataSystem && $dataSystem.gameTitle;
                if (info && info.globalId === this._globalId && typeof title === "string" &&
                    info.title !== title && info.title === title.replace(/\u3000.+/, "") &&
                    window.StorageManager && !StorageManager.isLocalMode()) info.title = title;
                return info;
            };
        }
        defaultSaveInfo = dm && dm.makeSavefileInfo;
        const manager = window.PluginManager;
        if (!manager) return;
        // Some distributions prefix a plugin filename but keep the original
        // parameter lookup in its code. Only use the executing file as fallback.
        const parameters = manager.parameters;
        if (typeof parameters === "function") manager.parameters = function(name) {
            const original = parameters.apply(this,arguments);
            const current = document.currentScript;
            if (!current || !name || !original || Object.keys(original).length) return original;
            const leaf = current.src.split(/[?#]/)[0].split("/").pop().replace(/\.js$/i, "");
            if (leaf==="IncreaseSpeed" && name==="Walking_Dash_Speed_Plus" && bridge.desktop()) {
                const local = parameters.call(this,leaf);
                if (local && ["Walking Speed","Dash Speed"].every(field=>
                    typeof local[field]==="string" && local[field].trim() &&
                    Number.isFinite(Number(local[field])))) return local;
            }
            if (leaf.toLowerCase().endsWith("_" + name.toLowerCase()))
                return parameters.call(this, leaf);
            return original;
        };
        // A modified MV launcher may explicitly load an entry that's already in
        // plugins.js. Running its prototype hooks twice can cause infinite recursion.
        if (!/\/rpg_managers\.js(?:[?#]|$)/i.test(src) || typeof manager.loadScript !== "function") return;
        const load = manager.loadScript, seen = new Set();
        manager.loadScript = function(name) {
            if (document.readyState !== "complete" && typeof name === "string") {
                // Some launchers add a second, optional copy from outside
                // the selected game. Never request that parent directory.
                if (bridge.desktop() && this._path === "js/plugins/" &&
                    name === "../../../[Cheat]/CheatMenu.js" && Array.isArray(window.$plugins) &&
                    $plugins.some(p => p.status && p.name === "Cheat_Menu") &&
                    window.require("fs").existsSync("js/plugins/Cheat_Menu.js") &&
                    !window.require("fs").existsSync("[Cheat]/CheatMenu.js")) {
                    console.warn("Skipped external duplicate menu script");
                    return;
                }
                const url = new URL(this._path + name, document.baseURI).href.toLowerCase();
                if (seen.has(url)) return;
                seen.add(url);
            }
            return load.apply(this, arguments);
        };
    }, true);
    // The translation plugin reads $dataSystem.gameTitle in a timed callback.
    // SAF loads can outlast that timer. Keep the normal config loader, but run
    // it as soon as MV has processed System.json instead of racing that request.
    window.addEventListener("load", () => {
        const dm = window.DataManager, cm = window.ConfigManager;
        if (!dm || !cm || !window.Utils || Utils.RPGMAKER_NAME !== "MV" ||
            !Array.isArray(window.$plugins) ||
            !$plugins.some(p => p.status && p.name === "Hakubox_Translate")) return;
        const load = cm.load;
        cm.load = function(...args) {
            cm.load = load;
            if (window.$dataSystem) return load.apply(this, args);
            const config = this, onLoad = dm.onLoad;
            let pending = true;
            dm.onLoad = function(data) {
                const result = onLoad.apply(this, arguments);
                if (pending && data && data === window.$dataSystem) {
                    pending = false;
                    load.apply(config, args);
                }
                return result;
            };
        };
    }, true);
    function base64(bytes) {
        let result = "";
        for (let i = 0; i < bytes.length; i += 16384)
            result += String.fromCharCode(...bytes.subarray(i, i + 16384));
        return btoa(result);
    }
    // Older MV LZString builds encode compressed UTF-16 code units as big-endian
    // bytes. Some WebViews drop a character just before the final padding.
    const checked = new WeakSet();
    function guardLegacySaves() {
        const lz = window.LZString;
        if (!lz || lz._keyStr !== "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/=" ||
            typeof lz.compressToBase64 !== "function" || checked.has(lz)) return;
        checked.add(lz);
        const encode = lz.compressToBase64;
        lz.compressToBase64 = function(value) {
            const out = encode.call(this, value);
            if (typeof out !== "string" || out.length % 4 === 0) return out;
            const raw = lz.compress(value);
            const bytes = new Uint8Array(raw.length * 2);
            for (let i = 0; i < raw.length; i++) {
                const unit = raw.charCodeAt(i);
                bytes[i * 2] = unit >>> 8;
                bytes[i * 2 + 1] = unit & 255;
            }
            const recovered = base64(bytes);
            if (lz.decompressFromBase64(recovered) !== value) throw new Error("MV save verification failed");
            return recovered;
        };
    }
    document.addEventListener("load", e => {
        if (e.target.tagName === "SCRIPT") guardLegacySaves();
    }, true);
    window.addEventListener("load", guardLegacySaves);

    if (!bridge.desktop()) return;

    // Some PC plugins save a slot without calling Game_System.onBeforeSave.
    // Stock MV and MZ assume both audio descriptors exist during onAfterLoad.
    // Use the engine's own silence descriptor only for missing entries.
    document.addEventListener("load", e => {
        if (e.target.tagName !== "SCRIPT" ||
            !/\/(?:rpg|rmmz)_objects\.js(?:[?#]|$)/i.test(e.target.src)) return;
        const system = window.Game_System && window.Game_System.prototype;
        const after = system && system.onAfterLoad;
        if (typeof after !== "function") return;
        system.onAfterLoad = function() {
            const audio = window.AudioManager;
            if (audio && typeof audio.makeEmptyAudioObject === "function") {
                if (this._bgmOnSave == null) this._bgmOnSave = audio.makeEmptyAudioObject();
                if (this._bgsOnSave == null) this._bgsOnSave = audio.makeEmptyAudioObject();
            }
            return after.apply(this,arguments);
        };
    }, true);

    const slash = p => String(p).replace(/\\/g, "/");
    function normalize(p) {
        p = slash(p);
        const parts = [];
        for (const item of p.split("/")) {
            if (!item || item === ".") continue;
            if (item === ".." && parts.length && parts[parts.length - 1] !== "..") parts.pop();
            else if (item !== ".." || !p.startsWith("/")) parts.push(item);
        }
        let out = (p.startsWith("/") ? "/" : "") + parts.join("/");
        if (!out) out = ".";
        if (out !== "/" && p.endsWith("/")) out += "/";
        return out;
    }
    const strip = p => slash(p).replace(/\/+$/, "");
    const path = {
        sep: "/", delimiter: ":", normalize,
        isAbsolute: p => slash(p).startsWith("/"),
        join: (...args) => normalize(args.filter(Boolean).join("/")),
        resolve: (...args) => args.reduce((a, p) => path.isAbsolute(p) ? normalize(p) : path.join(a, p), "/"),
        relative(from, to) {
            const a = path.resolve(from).split("/").filter(Boolean), b = path.resolve(to).split("/").filter(Boolean);
            let i = 0;
            while (i < a.length && i < b.length && a[i].toLowerCase() === b[i].toLowerCase()) i++;
            return [...a.slice(i).map(() => ".."), ...b.slice(i)].join("/");
        },
        dirname(p) {
            const s = strip(p), index = s.lastIndexOf("/");
            return index < 0 ? (slash(p).startsWith("/") ? "/" : ".") : s.slice(0, index) || "/";
        },
        basename(p, ext) {
            const name = strip(p).split("/").pop();
            return ext && name.endsWith(ext) ? name.slice(0, -ext.length) : name;
        },
        extname(p) {
            const s = path.basename(p), i = s.lastIndexOf(".");
            return i > 0 ? s.slice(i) : "";
        },
        parse(p) {
            const base = path.basename(p), ext = path.extname(p);
            return {base, ext, name: path.basename(p, ext), dir: path.dirname(p), root: path.isAbsolute(p) ? "/" : ""};
        }
    };
    path.posix = path;
    const encoding = opt => typeof opt === "string" ? opt : opt && opt.encoding;
    class Bytes extends Uint8Array {
        constructor(data, offset, length) {
            if (typeof data === "string") return Bytes.from(data, offset);
            super(data, offset, length);
        }
        static from(data, enc) {
            if (typeof data !== "string") return new Bytes(data);
            if (enc === "base64" || enc === "binary" || enc === "latin1") {
                const raw = enc === "base64" ? atob(data) : data;
                const bytes = new Bytes(raw.length);
                for (let i = 0; i < raw.length; i++) bytes[i] = raw.charCodeAt(i);
                return bytes;
            }
            return new Bytes(new TextEncoder().encode(data));
        }
        static alloc(n) { return new Bytes(n); }
        static isBuffer(data) { return data instanceof Bytes; }
        static byteLength(data, enc) { return typeof data === "string" ? Bytes.from(data,enc).length : data.byteLength; }
        static concat(chunks, size = chunks.reduce((n,b) => n + b.length, 0)) {
            const out = new Bytes(size);
            let pos = 0;
            for (const chunk of chunks) {
                if (pos >= size) break;
                out.set(chunk.subarray(0,size - pos),pos);
                pos += chunk.length;
            }
            return out;
        }
        toString(enc = "utf-8") {
            if (enc === "base64") return base64(this);
            if (enc === "binary" || enc === "latin1") return atob(base64(this));
            return new TextDecoder(enc, {ignoreBOM: true}).decode(this);
        }
    }
    const fs = {
        existsSync: p => call("exists", p),
        mkdirSync: p => call("mkdir", p),
        readdirSync: p => call("list", p),
        unlinkSync: p => call("remove", p),
        renameSync: (p, to) => call("rename", p, to),
        readFileSync(p, opt) {
            const enc = encoding(opt);
            const bytes = Bytes.from(call("read", p), "base64");
            return enc ? bytes.toString(enc) : bytes;
        },
        writeFileSync(p, data, opt) {
            call("write", p, base64(Bytes.from(data, encoding(opt))));
        },
        appendFileSync(p, data, opt) {
            const tail = Bytes.from(data,encoding(opt));
            fs.writeFileSync(p, fs.existsSync(p) ? Bytes.concat([fs.readFileSync(p), tail]) : tail);
        },
        copyFileSync(from,to) { call("write", to, call("read", from)); },
        statSync(p) {
            const s = call("stat", p);
            return {...s, mtime: new Date(s.mtimeMs), isDirectory: () => s.dir, isFile: () => !s.dir};
        }
    };
    // The bridge handles one bounded file per call. Expose the event and pipe
    // interfaces used by plugins that copy databases and append small log files.
    class FileEvents {
        constructor(name) {
            this.path = name;
            this.closed = false;
            this.listeners = new Map();
        }
        on(event, fn) {
            const handlers = this.listeners.get(event) || [];
            handlers.push(fn);
            this.listeners.set(event, handlers);
            return this;
        }
        once(event, fn) {
            const handler = (...args) => { this.removeListener(event,handler); fn.apply(this,args); };
            return this.on(event,handler);
        }
        removeListener(event, fn) {
            this.listeners.set(event,(this.listeners.get(event) || []).filter(f => f !== fn));
            return this;
        }
        emit(event, ...args) {
            const handlers = this.listeners.get(event) || [];
            if (event === "error" && !handlers.length) console.error(args[0]);
            for (const fn of handlers.slice()) fn.apply(this,args);
        }
        destroy(err) {
            if (!this.closed) {
                this.closed = true;
                if (err) this.emit("error",err);
                this.emit("close");
            }
        }
    }
    fs.createReadStream = (name, options = {}) => {
        const reader = new FileEvents(name);
        let enc = encoding(options);
        reader.setEncoding = value => { enc = value; return reader; };
        reader.pipe = (writer, opts = {}) => {
            reader.on("data", chunk => writer.write(chunk));
            reader.once("end", () => { if (opts.end !== false) writer.end(); });
            reader.once("error", err => writer.destroy(err));
            return writer;
        };
        setTimeout(() => {
            if (reader.closed) return;
            try {
                const bytes = fs.readFileSync(name);
                const chunk = bytes.subarray(options.start || 0,
                    options.end === undefined ? bytes.length : options.end + 1);
                reader.emit("open");
                reader.bytesRead = chunk.length;
                if (chunk.length) reader.emit("data", enc ? chunk.toString(enc) : chunk);
                reader.emit("end");
                reader.destroy();
            } catch (err) { reader.destroy(err); }
        },0);
        return reader;
    };
    fs.createWriteStream = (name, options = {}) => {
        const writer = new FileEvents(name);
        let append = !!options.flags && options.flags.startsWith("a");
        writer.bytesWritten = 0;
        writer.write = (value, enc, callback) => {
            if (writer.closed || writer.failed) return false;
            if (typeof enc === "function") { callback = enc; enc = undefined; }
            try {
                const bytes = Bytes.from(value, enc || encoding(options));
                if (append) fs.appendFileSync(name, bytes);
                else fs.writeFileSync(name, bytes);
                append = true;
                writer.bytesWritten += bytes.length;
                if (callback) setTimeout(callback,0);
                return true;
            } catch (err) {
                writer.failed = true;
                setTimeout(() => { writer.destroy(err); if (callback) callback(err); },0);
                return false;
            }
        };
        writer.end = (value, enc, callback) => {
            if (writer.closed || writer.failed) return writer;
            if (typeof value === "function") { callback = value; value = undefined; }
            if (typeof enc === "function") { callback = enc; enc = undefined; }
            if (callback) writer.once("finish", callback);
            if ((value !== undefined || !append) && !writer.write(value === undefined ? "" : value, enc)) return writer;
            setTimeout(() => {
                if (!writer.closed) { writer.emit("finish"); writer.destroy(); }
            },0);
            return writer;
        };
        writer.close = writer.end;
        setTimeout(() => { if (!writer.closed) writer.emit("open"); },0);
        return writer;
    };
    fs.promises = {};
    for (const name of ["mkdir", "readdir", "unlink", "rename", "readFile", "writeFile", "stat", "appendFile", "copyFile"]) {
        fs.promises[name] = async (...args) => fs[name + "Sync"](...args);
        fs[name] = (...args) => {
            const cb = typeof args[args.length - 1] === "function" ? args.pop() : quiet;
            fs.promises[name](...args).then(data => cb(null, data), err => cb(err));
        };
    }
    const win = {
        on() { return this; }, once() { return this; }, close: exit, show: quiet, focus: quiet,
        moveBy: quiet, moveTo: quiet, resizeTo: quiet, resizeBy: quiet, setResizable: quiet,
        enterFullscreen: quiet, leaveFullscreen: quiet, toggleFullscreen: quiet, showDevTools: quiet,
        get width() { return innerWidth; }, get height() { return innerHeight; }, isFullscreen: true
    };
    const nw = {App: {argv: [], startPath: "/", dataPath: "/save", quit: exit, manifest: {window: {}}},
        Window: {get: () => win}, Shell: {openExternal: quiet, openItem: quiet}};
    const process = {platform: "win32", arch: "x64", mainModule: {filename: "/index.html"}, execPath: "/Game.exe",
        cwd: () => "/", versions: {nw: "0.60.0", "node-webkit": "0.60.0"}, env: {}, argv: [], exit};
    const os = {
        platform: () => process.platform, arch: () => process.arch, type: () => "Windows_NT",
        release: () => "10.0.0", homedir: () => "/", tmpdir: () => "/save", EOL: "\r\n"
    };
    const util = {
        TextEncoder, TextDecoder,
        format(format, ...args) {
            const show = arg => typeof arg === "object" ? JSON.stringify(arg) : String(arg);
            if (typeof format !== "string") return [format,...args].map(show).join(" ");
            const out = format.replace(/%[sdifjoO%]/g, token => {
                if (token === "%%") return "%";
                if (!args.length) return token;
                const value = args.shift();
                if (token === "%d") return String(Number(value));
                if (token === "%i") return String(parseInt(value,10));
                if (token === "%f") return String(parseFloat(value));
                if (token === "%j") return JSON.stringify(value);
                return show(value);
            });
            return [out,...args.map(show)].join(" ");
        },
        isArray: Array.isArray, isBuffer: Bytes.isBuffer,
        isString: value => typeof value === "string",
        isObject: value => value !== null && typeof value === "object",
        isNull: value => value === null, isNullOrUndefined: value => value == null,
        promisify(fn) {
            return function(...args) {
                return new Promise((resolve,reject) => {
                    fn.call(this, ...args, (err,value) => err ? reject(err) : resolve(value));
                });
            };
        }
    };
    // Loading a plugin that imports child_process should not run or grant
    // access to a shell. Report the capability error only when actually used.
    const noProcess = () => Object.assign(new Error("External processes are unavailable"), {code:"ENOSYS"});
    const unavailable = () => { throw noProcess(); };
    const childProcess = {
        exec(command, ...args) {
            const callback = args[args.length - 1];
            if (typeof callback === "function") setTimeout(() => callback(noProcess(), "", ""), 0);
            else console.warn(noProcess().message);
        },
        execSync: unavailable, spawn: unavailable, spawnSync: unavailable, fork: unavailable
    };
    const modules = new Map(Object.entries({fs, path, "nw.gui": nw, process, buffer: {Buffer: Bytes},
        os, util, child_process: childProcess}));
    function require(name) {
        name = String(name).replace(/^node:/, "");
        if (modules.has(name)) return modules.get(name);
        if (name === "pixi.js" && window.PIXI) return window.PIXI;
        if (name === "pako" && window.pako) return window.pako;
        if (name.endsWith(".json")) return JSON.parse(fs.readFileSync(name, "utf8"));
        throw Object.assign(new Error("Unsupported module: " + name), {code: "MODULE_NOT_FOUND"});
    }
    // A browser entry point has neither a CommonJS module nor a Node CLI
    // main script. Defining just require.main makes Text2Frame try to compare
    // it with a nonexistent module. NW path users still get process.mainModule.
    Object.assign(window, {process, require, nw, global: window, Buffer: Bytes, __dirname: "/", __filename: "/index.html"});
})();
