const assert = require("node:assert/strict");
const fs = require("node:fs");
const vm = require("node:vm");
const path = require("node:path");
const listeners = [], windowLoad = [];
const ready = event => listeners.forEach(fn => fn(event));
function script(name) { ready({target:{tagName:"SCRIPT",src:"https://test.invalid/js/" + name}}); }
const store = new Map();
const context = {
    document:{baseURI:"https://test.invalid/index.html",readyState:"interactive",
        addEventListener(type, fn) { if (type === "load") listeners.push(fn); }},
    addEventListener(type,fn){ if (type === "load") windowLoad.push(fn); },
    PocketHost: {
        desktop: () => true,
        io(op, name, data) {
            if (op === "exists") return JSON.stringify({data:store.has(name)});
            if (op === "write") store.set(name, data);
            return JSON.stringify({data:store.get(name)});
        }
    },
    TextEncoder, TextDecoder, atob, btoa, URL, setTimeout
};
const runtime = fs.readFileSync(path.join(__dirname, "../app/src/main/assets/runtime.js"), "utf8");
for (const [desktop,pcGraphics,expected] of [[false,false,2],[true,false,1],[true,true,2]]) {
    const onload = [];
    const game = {
        globalThis:undefined, TextEncoder,TextDecoder,URL,
        addEventListener(){},
        document:{addEventListener(kind, fn){ if (kind === "load") onload.push(fn); }},
        PocketHost:{desktop:()=>desktop,preferDesktopGraphics:()=>pcGraphics},
        PIXI:{settings:{PREFER_ENV:2,FAIL_IF_MAJOR_PERFORMANCE_CAVEAT:true},ENV:{WEBGL:1,WEBGL2:2}}
    };
    game.window = game;
    vm.runInNewContext(runtime,game);
    onload.forEach(fn => fn({target:{tagName:"SCRIPT",src:"https://test.invalid/js/libs/pixi.js"}}));
    assert.equal(game.PIXI.settings.PREFER_ENV,expected);
    assert.equal(game.PIXI.settings.FAIL_IF_MAJOR_PERFORMANCE_CAVEAT, expected===2);
    assert(vm.runInNewContext("window.globalThis === window",game));
    vm.runInNewContext(String.raw`
        var $dataSystem = {gameTitle:"Example\u3000edition"};
        var StorageManager = {isLocalMode:()=>false};
        var DataManager = {
            _globalId:"MV",
            makeSavefileInfo() {
                return {globalId:this._globalId, title:$dataSystem.gameTitle.replace(/\u3000.+/,"")};
            },
            isThisGameFile(savefile) {
                return (savefile.title === $dataSystem.gameTitle);
            }
        };
    `,game);
    const check = game.DataManager.isThisGameFile;
    onload.forEach(fn=>fn({target:{tagName:"SCRIPT",src:"https://test.invalid/js/rpg_managers.js"}}));
    assert.equal(game.DataManager.makeSavefileInfo().title, desktop ? "Example" : game.$dataSystem.gameTitle);
    assert.equal(check,game.DataManager.isThisGameFile);
    assert(!check({title:"Other"}));
    game.StorageManager.isLocalMode=()=>true;
    assert.equal(game.DataManager.makeSavefileInfo().title,"Example");
    game.$dataSystem.gameTitle="Plain title";
    assert.equal(game.DataManager.makeSavefileInfo().title,"Plain title");
}
context.window = context;
vm.runInNewContext(runtime, context);
assert.equal(typeof context.module,"undefined");
assert.equal(typeof context.require.main,"undefined");
assert.equal(context.process.mainModule.filename,"/index.html");
assert.equal(vm.runInNewContext("typeof require.main !== 'undefined' && require.main === module",context),false);
assert.equal(vm.runInNewContext("typeof module !== 'undefined' && !!module.exports",context),false);
context.PIXI = {settings:{PREFER_ENV:2},ENV:{WEBGL:1,WEBGL2:2}};
script("libs/other.js");
assert.equal(context.PIXI.settings.PREFER_ENV,2);
script("libs/pixi.js");
assert.equal(context.PIXI.settings.PREFER_ENV,1);
context.PIXI.settings.PREFER_ENV = 0;
script("libs/pixi.min.js");
assert.equal(context.PIXI.settings.PREFER_ENV,0);
let particleOptions, resets = 0, abort = true, lost = false;
const createEffects = () => ({init(gl, options) {
    particleOptions = options;
    if (abort) throw Error("init failed");
}});
const rendererApp = {renderer:{gl:{isContextLost:()=>lost},reset:()=>resets++}};
context.navigator = {userAgent:"Chrome/69.0.3497.100"};
const originalInstantiate = (bytes, imports) => imports;
context.WebAssembly = {instantiate:originalInstantiate};
let onReady, onFailed;
context.effekseer = {initRuntime(path,ready,failed) {
    if (path === "throw/effekseer.wasm") throw Error("fixture error");
    onReady = ready;
    onFailed = failed;
}};
script("libs/effekseer.min.js");
const imports = {env:{
    pthread_mutexattr_init:function _pthread_mutexattr_init(){},
    pthread_mutexattr_settype:function _pthread_mutexattr_settype(){},
    pthread_mutexattr_destroy:function _pthread_mutexattr_destroy(){},
    glGetString() {}, alcOpenDevice() {}
}};
const wasm = context.WebAssembly;
context.effekseer.initRuntime("other.wasm");
assert.equal(wasm.instantiate,originalInstantiate);
context.effekseer.initRuntime("js/libs/effekseer.wasm");
const otherImports = {env:{...imports.env,pthread_mutexattr_init:()=>42}};
assert.equal(wasm.instantiate(null,otherImports),otherImports);
const fixed = wasm.instantiate(null,imports);
assert.equal(wasm.instantiate,originalInstantiate);
for (const key of Object.keys(imports.env).filter(name=>name.startsWith("pthread"))) {
    assert.equal(fixed.env[key](),0);
    assert.equal(imports.env[key](),undefined);
}
assert.equal(fixed.env.glGetString,imports.env.glGetString);
let calls = 0;
context.effekseer.initRuntime("effekseer.wasm",()=>calls++);
onReady();
assert.equal(calls,1);
assert.equal(wasm.instantiate,originalInstantiate);
context.effekseer.initRuntime("effekseer.wasm",null,()=>calls++);
onFailed();
assert.equal(calls,2);
assert.equal(wasm.instantiate,originalInstantiate);
assert.throws(()=>context.effekseer.initRuntime("throw/effekseer.wasm"),/fixture error/);
assert.equal(wasm.instantiate,originalInstantiate);
context.effekseer = {createContext:createEffects};
context.Graphics = {_app:rendererApp,_createEffekseerContext(){
    if (!this._app) return;
    try {
        this._effekseer = context.effekseer.createContext();
        this._effekseer.init(this._app.renderer.gl);
    } catch { this._app = null; }
}};
script("rmmz_core.js");
context.Graphics._createEffekseerContext();
assert.equal(particleOptions.squareMaxCount,2500);
assert.equal(context.Graphics._app,rendererApp);
assert.equal(context.Graphics._effekseer,null);
assert.equal(resets,1);
assert.equal(context.effekseer.createContext,createEffects);
lost = true;
context.Graphics._createEffekseerContext();
assert.equal(context.Graphics._app,null);
lost = false;
abort = false;
context.navigator.userAgent = "Chrome/125";
context.Graphics._app = rendererApp;
context.Graphics._createEffekseerContext();
assert(context.Graphics._effekseer);
assert.equal(particleOptions,undefined);
assert.equal(resets,1);
const events = [];
context.KeyboardEvent = class {
    constructor(type, init) { Object.assign(this, init, {type}); }
};
context.document.dispatchEvent = e => events.push(e);
for (const code of [16, 65, 65, 49, 32, 8, 17, 9]) context.pocketKey(code, true);
assert.deepEqual(events.map(e=>e.code),["ShiftLeft","KeyA","Digit1","Space","Backspace","ControlLeft","Tab"]);
assert.equal(events[1].key,"A");
assert.equal(events[6].ctrlKey,true);
context.pocketRelease();
// Deliver key down and up in a single JS turn, then simulate engine polls.
const frames = new Map(), delays = new Map();
let ticket = 0;
const schedule = queue => fn => { queue.set(++ticket,fn); return ticket; };
const flush = queue => {
    const callbacks = [...queue.values()];
    queue.clear();
    callbacks.forEach(fn => fn());
};
const input = context.Input = {keyMapper:{13:"ok",37:"left"}, _currentState:{}, _previousState:{}};
const sendKey = context.document.dispatchEvent;
context.document.dispatchEvent = e => {
    input._currentState[input.keyMapper[e.keyCode]] = e.type === "keydown";
};
Object.assign(context,{requestAnimationFrame:schedule(frames),cancelAnimationFrame:id=>frames.delete(id),
    setTimeout:schedule(delays),clearTimeout:id=>delays.delete(id)});
function tap(n) { context.pocketTouchKey(n,true); context.pocketTouchKey(n,false); }
tap(13);
flush(frames);
assert.equal(input._currentState.ok,true);
input._previousState.ok = true;
flush(frames);
assert.equal(input._currentState.ok,false);
assert.equal(delays.size,0);
input._previousState.ok = false;
tap(13);
context.pocketTouchKey(13,true);
flush(delays);
assert.equal(input._currentState.ok,true);
input._previousState.ok = true;
context.pocketTouchKey(13,false);
assert.equal(input._currentState.ok,false);
assert.equal(frames.size,0);
tap(37);
flush(delays);
assert.equal(input._currentState.left,false);
context.pocketTouchKey(37,true);
context.pocketTouchKey(37,false,true);
assert.equal(input._currentState.left,false);
assert.equal(frames.size + delays.size,0);
tap(37);
context.pocketRelease();
assert.equal(input._currentState.left,false);
assert.equal(frames.size + delays.size,0);
tap(65);
assert.equal(frames.size,0);
context.document.dispatchEvent = sendKey;
Object.assign(context,{setTimeout,clearTimeout});
assert.equal(events.length,14);
assert(events.slice(7).every(e=>e.type === "keyup"));
context.pocketKey(90,true);
assert.equal(events[14].key,"z");
context.pocketRelease();
events.length = 0;
for (const code of [16,18,49,103,107,118,219,220,222]) context.pocketKey(code,true);
assert.deepEqual(events.map(e=>e.code),["ShiftLeft","AltLeft","Digit1","Numpad7","NumpadAdd",
    "F7","BracketLeft","Backslash","Quote"]);
assert.deepEqual(events.map(e=>e.key),["Shift","Alt","!","7","+","F7","{","|",'"']);
assert.deepEqual(events.map(e=>e.location),[1,1,0,3,3,0,0,0,0]);
assert.equal(events[3].altKey,true);
context.pocketRelease();
assert.equal(events.length,18);
events.length = 0;
context.MouseEvent = context.WheelEvent = context.KeyboardEvent;
context.document.elementFromPoint = () => context.document;
context.visualViewport = {width:600,height:400,offsetLeft:5,offsetTop:7};
context.pocketMouse("down",0.25,0.75,0);
context.pocketMouse("move",0.5,0.25,0);
context.pocketMouse("up",0.5,0.25,0);
assert.deepEqual(events.map(e=>e.type),["mousemove","mousedown","mousemove","mouseup","click"]);
assert.equal(events[1].clientX,155);
assert.equal(events[1].clientY,307);
assert.equal(events[2].buttons,1);
assert.equal(events[3].buttons,0);
events.length = 0;
context.pocketMouse("down",0.5,0.25,2);
context.pocketRelease();
context.pocketMouse("up",0.5,0.25,2);
assert.deepEqual(events.map(e=>e.type),["mousemove","mousedown","mouseup"]);
assert.equal(events[1].buttons,2);
events.length = 0;
context.pocketMouse("down",0.5,0.25,3);
context.pocketMouse("move",0.25,0.5,3);
context.pocketMouse("up",0.25,0.5,3);
context.pocketMouse("wheel",-1);
assert.deepEqual(events.map(e=>e.type),["mousemove","mousemove","wheel"]);
assert.equal(events[2].deltaY,-120);
assert.equal(events[2].clientX,155);
assert.equal(events[2].clientY,207);
const disk = context.require("fs");
context.AudioManager = {makeEmptyAudioObject:()=>({name:"",volume:0,pitch:100,pan:0})};
for (const core of ["rpg","rmmz"]) {
    context.Game_System = class {
        onAfterLoad(arg) {
            return [this._bgmOnSave.name,this._bgsOnSave.name,arg];
        }
    };
    script(core+"_objects.js");
    const game = new context.Game_System();
    game._bgmOnSave = null;
    assert.deepEqual(game.onAfterLoad(1),["","",1]);
    assert.notEqual(game._bgmOnSave,game._bgsOnSave);
    const track = {name:"existing",pos:42};
    game._bgmOnSave = track;
    delete game._bgsOnSave;
    assert.deepEqual(game.onAfterLoad(2),["existing","",2]);
    assert.equal(game._bgmOnSave,track);
}
const target = context.require("path").join("/", "save/", "file1.rmmzsave");
assert.equal(target, "/save/file1.rmmzsave");
for (const data of ["한글 保存 🎲", "\0ÿ\x80\n\t", "0123".repeat(32000)]) {
    disk.writeFileSync(target, data);
    assert.equal(disk.readFileSync(target, {encoding:"utf8"}),data);
}
const payload = "test";
const compressed = "\u0000\uabcd\ud800\u0010";
const expected = Buffer.from(compressed,"utf16le").swap16().toString("base64");
context.LZString = {
    _keyStr:"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/=",
    compressToBase64:() => expected.slice(0,-2) + "=",
    compress:() => compressed,
    decompressFromBase64:s => s === expected ? payload : null
};
ready({target:{tagName:"SCRIPT"}});
assert.equal(context.LZString.compressToBase64(payload),expected);
assert.throws(() => context.LZString.compressToBase64("bad"), /verification failed/);
{
    const load = [];
    const web = {
        btoa, URL, TextEncoder, TextDecoder,
        PocketHost:{desktop:()=>false}, addEventListener(){},
        document:{addEventListener(kind,fn){if (kind==="load") load.push(fn);}},
        LZString:{
            _keyStr:context.LZString._keyStr,
            compressToBase64:value=>value==="valid" ? "AAAA" : expected.slice(0,-2)+"=",
            compress:()=>compressed,
            decompressFromBase64:str=>str===expected ? payload : null
        }
    };
    web.window=web;
    vm.runInNewContext(runtime,web);
    const loaded = ()=>load.forEach(fn=>fn({target:{tagName:"SCRIPT",src:"https://test.invalid/js/libs/lz-string.js"}}));
    loaded();
    const repaired=web.LZString.compressToBase64;
    loaded();
    assert.equal(web.LZString.compressToBase64,repaired);
    assert.equal(repaired(payload),expected);
    assert.equal(repaired("valid"),"AAAA");
    assert.throws(()=>repaired("different"), /verification failed/);
    assert.equal(typeof web.require,"undefined");
}
assert.equal(context.require("path").relative("/Data/System","/data/lang/ko.json"),"../lang/ko.json");
assert.equal(context.require("os").platform(),"win32");
assert.equal(context.require("os").arch(),context.process.arch);
assert.equal(context.require("os").type(),"Windows_NT");
assert.match(context.require("os").release(),/^\d+\.\d+/);
assert.throws(()=>context.require("child_process").spawn("ignored"),{code:"ENOSYS"});
assert.equal(new context.Buffer("dGVzdA==","base64").toString(), "test");
disk.writeFileSync("save/a.log","a");
disk.appendFileSync("save/a.log","🌍");
disk.copyFileSync("save/a.log","save/b.log");
assert.equal(disk.readFileSync("save/b.log","utf8"),"a🌍");
const malformed = JSON.stringify([JSON.stringify({symbol:"옵션",helpText:"도움말"})])
    .replace('옵션\\"','옵션"');
const params = {menuHelpTexts:malformed};
const quest = {"Quest 1":"------------", "Quest 2":'{"id":2}'};
const profiles = {AllActorProfiles:""};
const questText = {"Quest Data Window":JSON.stringify({
    "No Data Text":"\\\\c[4]테스트\\\\c[0]", "Quest Data Format":"item\\n%1", other:"value"
})};
const box = {name:"Patch_YMC_NameBox",status:true,parameters:{}};
const messageCore = {name:"YEP_MessageCore",status:true,parameters:{}};
const translated = {"制御文字の拡張":"네","スクリプトに制御文字適用":"아니오","other":"아니오"};
const intro = {splashImages:JSON.stringify(["plain","missing","other"].map(imageName=>JSON.stringify({imageName})))};
store.set("img/system/plain.png", "");
store.set("img/system/other.rpgmvp", "");
context.$plugins = [
    box,
    {name:"Hshan_MultipleLineProfile",status:true,parameters:profiles},
    {name:"YEP_QuestJournal",status:true,parameters:questText},
    messageCore,
    {name:"TkoolMV_PluginCommandBook",status:true,parameters:translated},
    {name:"LL_SprashScreenMV",status:true,parameters:intro},
    {name:"Cheat_Menu",status:true,parameters:{}},
    {name:"LL_MenuScreenCustom",status:true,parameters:params},
    {name:"YEP_X_MoreQuests1",status:true,parameters:quest},
    {name:"Hakubox_Translate",status:true,parameters:{}}
];
script("plugins.js");
assert.equal(context.$plugins.indexOf(box),context.$plugins.indexOf(messageCore)+1);
assert.equal(profiles.AllActorProfiles,"[]");
const fixedWindow = JSON.parse(questText["Quest Data Window"]);
assert.equal(JSON.parse(fixedWindow["No Data Text"]),"\\c[4]테스트\\c[0]");
assert.equal(JSON.parse(fixedWindow["Quest Data Format"]),"item\n%1");
assert.equal(fixedWindow.other,"value");
const validData = JSON.stringify(context.$plugins);
script("plugins.js");
assert.equal(JSON.stringify(context.$plugins),validData);
assert.equal(translated["制御文字の拡張"], "true");
assert.equal(translated["スクリプトに制御文字適用"], "false");
assert.equal(translated.other, "아니오");
assert.deepEqual(JSON.parse(intro.splashImages).map(s=>JSON.parse(s).imageName),["plain","other"]);
assert.equal(JSON.parse(JSON.parse(params.menuHelpTexts)[0]).symbol,"옵션");
assert.equal(quest["Quest 1"],"null");
assert.equal(quest["Quest 2"],'{"id":2}');
let loads = 0, configured = 0;
const speedParams = {"Walking Speed":"4","Dash Speed":"2"};
context.Utils = {RPGMAKER_NAME:"MV"};
context.PluginManager = {
    _path:"js/plugins/", loadScript:() => loads++,
    parameters:n => n === "prefix_Plugin" ? {found:true} : n==="IncreaseSpeed" ? speedParams : {}
};
context.DataManager = {makeSavefileInfo:() => ({standard:true}), onLoad(){}};
context.ConfigManager = {load:() => configured++};
script("rpg_managers.js");
context.document.currentScript = {src:"https://test.invalid/js/plugins/prefix_Plugin.js"};
assert.equal(context.PluginManager.parameters("Plugin").found,true);
assert.equal(context.PluginManager.parameters("Other").found,undefined);
assert.equal(context.PluginManager.parameters("Walking_Dash_Speed_Plus")["Dash Speed"],undefined);
context.document.currentScript = {src:"https://test.invalid/js/plugins/IncreaseSpeed.js"};
assert.equal(context.PluginManager.parameters("Walking_Dash_Speed_Plus"),speedParams);
speedParams["Walking Speed"] = "";
assert.equal(context.PluginManager.parameters("Walking_Dash_Speed_Plus")["Walking Speed"],undefined);
context.PluginManager.loadScript("plugin.js");
context.PluginManager.loadScript("Plugin.js");
assert.equal(loads,1);
store.set("js/plugins/Cheat_Menu.js", "");
context.PluginManager.loadScript("../../../[Cheat]/CheatMenu.js");
assert.equal(loads,1);
context.PluginManager.loadScript("../../../required.js");
assert.equal(loads,2);
context.DataManager.makeSavefileInfo = () => ({extra:true});
context.$gameParty = {members:() => []};
script("plugins/Save%20File%20Extras.js");
assert.equal(context.DataManager.makeSavefileInfo().standard,true);
context.$gameParty.members = () => [{}];
assert.equal(context.DataManager.makeSavefileInfo().extra,true);
windowLoad.forEach(fn=>fn());
context.ConfigManager.load();
context.DataManager.onLoad({});
assert.equal(configured,0);
context.$dataSystem = {gameTitle:"ready"};
context.DataManager.onLoad(context.$dataSystem);
context.DataManager.onLoad(context.$dataSystem);
assert.equal(configured,1);
const copy = disk.createWriteStream("save/range.bin");
copy.on("finish", () => {
    assert.equal(disk.readFileSync("save/range.bin","utf8"),"🌍");
    assert.equal(copy.bytesWritten,4);
    console.log("Runtime checks passed");
});
copy.on("error",err=>{ throw err; });
disk.createReadStream("save/b.log",{start:1,end:4}).pipe(copy);

async function checkWebSaves() {
    const onload = [], files = new Map();
    let failKey = "";
    const game = {
        TextEncoder, TextDecoder, URL, addEventListener(){},
        document:{addEventListener(kind, fn){ if (kind==="load") onload.push(fn); }},
        PocketHost:{desktop:()=>false},
        localforage:{
            async setItem(key, value) {
                await new Promise(resolve=>setTimeout(resolve, key==="probe" ? 1 : 10));
                if (key===failKey) throw Error("quota");
                files.set(key,value);
            },
            async removeItem(key) {
                await new Promise(resolve=>setTimeout(resolve,2));
                files.delete(key);
            }
        }
    };
    game.window = game;
    vm.runInNewContext(runtime,game);
    vm.runInNewContext(`
        var StorageManager = {
            forageTestKey:()=>"probe", forageKey:name=>"test."+name,
            saveObject(name, data) { return this.saveToForage(name, data); },
            saveToForage(name, data) {
                return Promise.resolve().then(localforage.setItem(name,data)).then(this.updateForageKeys());
            },
            removeForage(name) {return localforage.removeItem(name).then(this.updateForageKeys());},
            updateForageKeys() {return Promise.resolve(0);}
        };
        var DataManager = {
            saveGlobalInfo() {StorageManager.saveObject("global", "index");},
            async saveGame() {
                await StorageManager.saveObject("file1", "data");
                this.saveGlobalInfo();
                return 0;
            }
        };
    `,game);
    onload.forEach(fn=>fn({target:{tagName:"SCRIPT",src:"https://test.invalid/js/rmmz_managers.js"}}));
    const sm = game.StorageManager, dm = game.DataManager;
    let keys;
    sm.updateForageKeys = async ()=>{ keys = [...files.keys()]; };
    assert.equal(await dm.saveGame(),0);
    assert.deepEqual(keys,["test.file1","test.global"]);
    assert.equal(files.get("test.global"),"index");
    await sm.removeForage("file1");
    assert.deepEqual(keys,["test.global"]);
    for (failKey of ["probe","test.file1","test.global"]) {
        await assert.rejects(dm.saveGame(),/quota/);
        assert(!files.has("probe"));
    }
    failKey = "";
    assert.equal(await dm.saveGame(),0);
    console.log("Web storage checks passed");
}
checkWebSaves().catch(error=>{ console.error(error); process.exitCode=1; });
