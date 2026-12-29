// Runs with the local project's MZ core, managers, Pixi and Effekseer.
// Report only counts and rendering errors. Never export pixels or audio.
(() => {
    "use strict";
    const events = [];
    function fail(error) {
        if (String(window.__effectCheck).startsWith("FAIL ")) return;
        window.__effectCheck = "FAIL " + String(error).slice(0,200) + " " + events.slice(-6).join(" / ");
    }
    window.addEventListener("error",e=>fail(e.message));
    window.addEventListener("unhandledrejection",e=>fail(e.reason));
    const proto = WebGLRenderingContext.prototype;
    const compile = proto.compileShader;
    const link = proto.linkProgram;
    let shaders=0, programs=0;
    proto.compileShader = function(shader) {
        compile.call(this,shader);
        shaders++;
        if (!this.getShaderParameter(shader,this.COMPILE_STATUS))
            events.push("shader "+shaders+" "+this.getShaderInfoLog(shader).slice(0,220));
    };
    proto.linkProgram = function(program) {
        link.call(this,program);
        programs++;
        if (!this.getProgramParameter(program,this.LINK_STATUS))
            events.push("program "+programs+" "+this.getProgramInfoLog(program).slice(0,220));
    };
    const originalError = console.error;
    console.error = function(...args) {
        if (!String(args[0]).startsWith("PocketRPG:")) events.push(String(args[0]).slice(0,140));
        originalError.apply(this,args);
    };
    function draw() {
        const ctx = Graphics.effekseer;
        const gl = Graphics.app.renderer.gl;
        const fx = EffectManager.load("HitPhysical");
        if (!fx) return fail("no effect");
        window.__effectCheck = "loading effect";
        const timer = setInterval(() => {
            try {
                EffectManager.checkErrors();
                if (!fx.isLoaded) return;
                clearInterval(timer);
                const handle = ctx.play(fx);
                if (!handle) throw Error("play failed");
                const w = gl.drawingBufferWidth, h = gl.drawingBufferHeight;
                const pixels = new Uint8Array(w*h*4);
                const counts = [];
                let previous, changes = 0;
                ctx.setProjectionMatrix([1,0,0,0, 0,-1,0,0, 0,0,1,-1, 0,0,0,1]);
                ctx.setCameraMatrix([1,0,0,0, 0,1,0,0, 0,0,1,0, 0,0,-10,1]);
                for (let frame=0; frame<16; frame++) {
                    ctx.update(1);
                    gl.bindFramebuffer(gl.FRAMEBUFFER,null);
                    gl.viewport(0,0,w,h);
                    gl.clearColor(0,0,0,1);
                    gl.clear(gl.COLOR_BUFFER_BIT|gl.DEPTH_BUFFER_BIT);
                    ctx.beginDraw();
                    ctx.drawHandle(handle);
                    ctx.endDraw();
                    gl.readPixels(0,0,w,h,gl.RGBA,gl.UNSIGNED_BYTE,pixels);
                    let count = 0;
                    for (let p=0; p<pixels.length; p+=4) {
                        if (pixels[p]+pixels[p+1]+pixels[p+2]>9) count++;
                        if (previous && (previous[p]!==pixels[p] || previous[p+1]!==pixels[p+1] ||
                            previous[p+2]!==pixels[p+2])) changes++;
                    }
                    counts.push(count);
                    if (previous && count>8 && changes>8) break;
                    if (count>8) previous = pixels.slice();
                }
                const summary = "frames="+counts.join(",")+" changes="+changes+" shaders="+shaders+" programs="+programs;
                if (gl.isContextLost() || changes<9 || counts.filter(n=>n>8).length<2) return fail(summary);
                window.__effectCheck = "PASS " + summary;
            } catch(e) { clearInterval(timer); fail(e); }
        },150);
    }
    function init() {
        try {
            window.__effectCheck = "initializing graphics";
            if (!Graphics.initialize() || !Graphics.effekseer)
                throw Error("renderer "+!!Graphics.app+" shaders="+shaders+" programs="+programs);
            Graphics.resize(128,128);
            draw();
        } catch (e) { fail(e); }
    }
    window.__effectCheck = "WASM";
    effekseer.initRuntime("js/libs/effekseer.wasm", init, ()=>fail("runtime initialization"));
})();
