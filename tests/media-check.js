// Run inside the emulator with generated assets. Report only numeric results.
(async () => {
    "use strict";
    const results = [];
    const stage = name => { window.__mediaCheck = name+" "+results.join(" "); };
    const timeout = (promise,ms) => new Promise((resolve,reject)=>{
        const timer = setTimeout(()=>reject(Error("timeout")),ms);
        promise.then(value=>{clearTimeout(timer);resolve(value);},e=>{clearTimeout(timer);reject(e);});
    });
    async function audio(file,mime) {
        stage(file);
        const url = "audio/se/"+file;
        const response = await timeout(fetch(url,{method:"HEAD"}),30000);
        const type = response.headers.get("Content-Type") || "";
        if (!response.ok || !type.includes(mime)) throw Error("HEAD "+response.status+" "+type);
        const sound = new WebAudio(url);
        await timeout(new Promise(resolve=>sound.addLoadListener(resolve)),45000);
        const buffer = sound._buffer || sound._buffers[0];
        const samples = buffer.getChannelData(0);
        if (!sound.isReady() || buffer.duration<0.35 || !samples.some(x=>Math.abs(x)>0.01))
            throw Error("empty decoded buffer");
        sound.volume = 0;
        sound.play(true,0);
        if (!sound.isPlaying()) throw Error("playback not started");
        sound.stop();
        if (sound.isPlaying()) throw Error("playback not stopped");
        results.push(mime+"="+samples.length);
    }
    try {
        stage("audio init");
        WebAudio.initialize();
        if (!WebAudio._context) throw Error("audio context missing");
        await audio("test.m4a","audio/ogg");
        await audio("Wave.ogg","audio/wav");
        await audio("Mpeg.ogg","audio/mpeg");
        stage("video range");
        const url = "movies/Pattern.mp4";
        const response = await timeout(fetch(url,{headers:{Range:"bytes=1-10"}}),30000);
        if (response.status!==206 || !(response.headers.get("Content-Type")||"").includes("video/webm") ||
            !/^bytes 1-10\//.test(response.headers.get("Content-Range")||"") ||
            (await response.arrayBuffer()).byteLength!==10) throw Error("range "+response.status);
        stage("video playback");
        const movie = document.createElement("video");
        movie.muted = true;
        movie.playsInline = true;
        document.body.appendChild(movie);
        await timeout(new Promise((resolve,reject)=>{
            movie.onerror = () => reject(Error("video error "+movie.error.code));
            movie.onended = resolve;
            movie.src = url;
            movie.play().catch(reject);
        }),60000);
        if (movie.videoWidth!==128 || movie.videoHeight!==96 || movie.currentTime<1.5)
            throw Error("video timing or dimensions");
        results.push("video="+movie.videoWidth+"x"+movie.videoHeight+"@"+movie.currentTime);
        stage("PASS");
    } catch (e) {
        window.__mediaCheck = "FAIL "+window.__mediaCheck+" "+String(e).slice(0,120);
    }
})();
