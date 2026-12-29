// Also runs on V8 6.8 (Node 10). Never execute a game's scripts here.
const fs = require("fs"), vm = require("vm"), assert = require("assert");
const {TextDecoder,TextEncoder}=require("util");
const runtime = fs.readFileSync("app/src/main/assets/runtime.js","utf8");
const babel = fs.readFileSync("app/build/generated/legacyAssets/babel/babel.min.js","utf8");
const origin = "https://test.invalid";
const url = origin + "/js/plugins/check.js";
let source, replacement, requests = 0, compiled = 0;
const ctx = vm.createContext({
    navigator:{userAgent:"Chrome/69.0.0.0"}, location:{origin}, URL,
    PocketHost:{desktop:()=>false}, TextDecoder,TextEncoder,
    addEventListener(k,fn) { if (k==="error" && !this.onFail) this.onFail=fn; },
    XMLHttpRequest:class {
        open(method,path) { this.path=path; }
        send() {
            requests++;
            this.status=200;
            if (this.path===url) this.responseText=source;
            else {
                assert.strictEqual(this.path,"/__pocket__/babel.min.js");
                compiled++;
                this.responseText=babel;
            }
        }
    },
    document:{addEventListener(){},scripts:[{src:url}],createElement(){return {remove(){}};},
        head:{appendChild(s){ replacement=s; }}}
});
ctx.window=ctx;
vm.runInContext(runtime,ctx);
function check(text) {
    source=text;
    replacement=null;
    ctx.onFail({error:vm.runInContext("new SyntaxError()",ctx),filename:url,isTrusted:true,
        preventDefault(){},stopImmediatePropagation(){}});
    return replacement;
}
if (!ctx.onFail) throw Error("Missing legacy hook");
assert(vm.runInContext("Object.fromEntries([['__proto__',7]]).__proto__===7",ctx));
ctx.onFail({error:vm.runInContext("new SyntaxError()",ctx),filename:url,isTrusted:false});
ctx.onFail({error:vm.runInContext("new SyntaxError()",ctx),filename:"https://other.invalid/js/x.js",isTrusted:true});
assert.strictEqual(requests,0);
assert(!check("throw new SyntaxError()")); // Never re-run a valid script.
assert.strictEqual(requests,1);
assert.strictEqual(compiled,0);
if (Number(process.versions.v8.split(".")[0]) < 8) {
    const script=check("const settings={}; settings.x ??= 4; window.result=settings?.x;");
    assert(script && script.src===url);
    vm.runInContext(script.text,ctx);
    assert.strictEqual(ctx.result,4);
    assert(!check("const x = ;"));
    if (process.argv[2]) {
        const path=require("path");
        const base=path.resolve(process.argv[2],"js");
        let changed=0;
        for (const folder of [base,path.join(base,"plugins"),path.join(base,"libs")]) {
            for (const file of fs.readdirSync(folder).filter(f=>f.endsWith(".js"))) {
                const src=fs.readFileSync(path.join(folder,file),"utf8");
                try { new vm.Script(src); continue; } catch (_) {}
                const result=check(src);
                assert(result,"Failed to convert " + file);
                new vm.Script(result.text);
                changed++;
            }
        }
        console.log("Recompiled scripts",changed);
    }
    assert.strictEqual(compiled,1);
}
console.log("Legacy syntax checks passed",process.versions.v8,requests);
