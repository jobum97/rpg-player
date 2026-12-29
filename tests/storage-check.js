// Use the real engine's compression, save metadata, slot index and storage.
// Only the payload and party are synthetic. No map, game data or plugins.
(async () => {
    "use strict";
    const dm = DataManager, sm = StorageManager, mv = Utils.RPGMAKER_NAME==="MV";
    if (sm.isLocalMode()) throw Error("Expected web storage");
    window.$dataSystem = await (await fetch("data/System.json")).json();
    window.$gameParty = {charactersForSavefile:()=>[], facesForSavefile:()=>[], removeInvalidMembers(){}};
    window.$gameSystem = {playtimeText:()=>"00:00:01"};
    if (!mv) {
        await sm.updateForageKeys();
        dm.loadGlobalInfo();
        for (let i=0; i<500 && !Array.isArray(dm._globalInfo); i++)
            await new Promise(resolve=>setTimeout(resolve,50));
        if (!Array.isArray(dm._globalInfo)) throw Error("No save index");
    }
    let slot = 1, key = mv ? slot : dm.makeSavename(slot);
    window.__selectSlot = n=>{
        if (!Number.isInteger(n) || n<1 || n>20) return false;
        slot = n;
        key = mv ? n : dm.makeSavename(n);
        return true;
    };
    // Report only the format of the synthetic index, never its contents.
    window.__indexState = ()=>{
        if (!mv) return "MZ";
        const raw = localStorage.getItem(sm.webStorageKey(0));
        const flags = {index:!!raw, padding:raw && raw.length%4, full:dm.makeSavefileInfo().title===$dataSystem.gameTitle};
        if (raw) {
            try {
                const meta = JSON.parse(sm.load(0));
                flags.valid = Array.isArray(meta);
                flags.listed = !!(meta && meta[slot]);
            } catch { flags.valid=false; }
        }
        return JSON.stringify(flags);
    };
    let loaded, next;
    const data = revision=>({revision, marker:"테스트 保存 🎲", items:Array.from({length:4096},(_,i)=>i*revision)});
    dm.makeSaveContents = ()=>next;
    dm.createGameObjects = ()=>{loaded=null;};
    dm.extractSaveContents = payload=>{loaded=payload;};
    window.__writeSlot = async (revision=1)=>{
        if (revision===1 && await sm.exists(key)) throw Error("Test slot occupied");
        if (revision===2 && (!loaded || loaded.revision!==1)) throw Error("Expected test slot");
        next = data(revision);
        return (await dm.saveGame(slot))!==false;
    };
    window.__readSlot = async revision=>{
        if (!await sm.exists(key)) throw Error("Missing slot");
        const info = mv ? dm.loadSavefileInfo(slot) : dm.savefileInfo(slot);
        if (!info) throw Error("Missing index entry");
        if (info.title!==$dataSystem.gameTitle) throw Error("Index title mismatch");
        if (mv && !dm.isThisGameFile(slot)) throw Error("Game rejected the slot");
        if (await dm.loadGame(slot)===false) throw Error("Load failed");
        return JSON.stringify(loaded)===JSON.stringify(data(revision));
    };
    const events = [];
    for (const name of ["mousedown","mousemove","mouseup"]) {
        document.querySelector("canvas").addEventListener(name,e=>{
            events.push([name,e.clientX/innerWidth,e.clientY/innerHeight,e.buttons]);
        });
    }
    window.__dragOK = ()=>{
        const down = events.find(e=>e[0]==="mousedown" && e[3]===1);
        const move = events.find(e=>e[0]==="mousemove" && e[3]===1);
        const up = events.find(e=>e[0]==="mouseup" && e[3]===0);
        const near = (a,b)=>Math.abs(a-b)<0.02;
        return !!down && !!move && !!up && near(down[1],0.35) && near(move[1],0.65) &&
            near(up[1],0.65) && [down,move,up].every(e=>near(e[2],0.5));
    };
    window.__storageCheck = "ready";
})().catch(e=>{window.__storageCheck="FAIL "+String(e).slice(0,120);});
