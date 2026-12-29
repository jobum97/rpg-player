package dev.pocket.rpg;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.DocumentsContract;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import org.json.JSONObject;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;

/** Emulator only. Runs against disposable registered copies, never the user's library. */
public final class DeviceChecks extends Instrumentation {
    private Bundle args;
    private Activity activity;
    private String phase = "setup";
    private void report(String message) {
        Bundle result = new Bundle();
        result.putString("stream", message + "\n");
        sendStatus(1,result);
    }
    @Override public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        args = arguments;
        start();
    }
    @Override public void onStart() {
        Bundle result = new Bundle();
        int status = Activity.RESULT_CANCELED;
        SharedPreferences controls = null;
        boolean desktop = true, mouse = false;
        try {
            if (!Build.HARDWARE.startsWith("ranchu") && !Build.HARDWARE.startsWith("goldfish"))
                throw new AssertionError("Emulator required");
            String fixture = args.getString("fixture","");
            if (!fixture.matches("CheckM[VZ][0-9]+")) throw new AssertionError("Invalid fixture");
            Context context = getTargetContext();
            if ("yes".equals(args.getString("pick"))) {
                // Use the system picker. An initial URI is only a location hint.
                // The operator still needs to select the displayed folder.
                activity = startActivitySync(new Intent(context,LibraryActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                Uri initial = DocumentsContract.buildDocumentUri("com.android.externalstorage.documents",
                    "primary:Download/" + fixture);
                Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                    .putExtra(DocumentsContract.EXTRA_INITIAL_URI, initial)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
                runOnMainSync(() -> activity.startActivityForResult(picker, 10));
                report("Waiting for folder selection " + fixture);
                long end = SystemClock.elapsedRealtime()+300000;
                while (!registered(context,fixture) && SystemClock.elapsedRealtime() < end) SystemClock.sleep(1500);
                if (!registered(context,fixture)) throw new AssertionError("Folder not registered");
                close();
            }
            JSONObject game = null;
            for (Object item : context.getSharedPreferences("library",0).getAll().values()) {
                JSONObject record = new JSONObject(item.toString());
                Uri tree = Uri.parse(record.getString("tree"));
                if (DocumentsContract.getTreeDocumentId(tree).equals("primary:Download/" + fixture)
                        && "com.android.externalstorage.documents".equals(tree.getAuthority())
                        && record.getString("engine").equals(fixture.substring(5,7))) game = record;
            }
            if (game == null) throw new AssertionError("Register the specified fixture in Pocket RPG first");
            if (dcp() && (!"MZ".equals(game.getString("engine")) ||
                    !game.getString("root").endsWith("/package.nw")))
                throw new AssertionError("Expected an MZ package.nw directory under the selected tree");
            Intent open = new Intent(context,PlayerActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra("game",game.toString());
            report(fixture + " WebView " + WebView.getCurrentWebViewPackage().versionName);
            boolean media = "yes".equals(args.getString("media"));
            boolean storage = "yes".equals(args.getString("storage"));
            boolean overlay = "yes".equals(args.getString("overlay"));
            if ("yes".equals(args.getString("syntax"))) {
                phase = "legacy syntax";
                activity = startActivitySync(new Intent(open));
                syntaxCheck();
                result.putString("stream",fixture + " PASS legacy plugin execution and load order\n");
                status = Activity.RESULT_OK;
                return;
            }
            if (overlay || storage || "yes".equals(args.getString("web"))) {
                if (!overlay && !storage && !media && !"yes".equals(args.getString("effects")))
                    throw new AssertionError("Web check requires storage, media or effects fixture");
                controls = context.getSharedPreferences("controls-" + game.getString("id"),0);
                desktop = controls.getBoolean("desktop",true);
                mouse = controls.getBoolean("mouse",false);
                controls.edit().putBoolean("desktop",false).putBoolean("mouse",storage || overlay).commit();
                report("Web mode");
            }
            if (overlay) {
                phase = "menu setup";
                activity = startActivitySync(new Intent(open));
                waitFor("window.__storageCheck==='ready' && !!window.TouchInput",120000);
                menuInput();
                status = Activity.RESULT_OK;
                result.putString("stream",fixture + " PASS native tap, Korean input and mouse restoration\n");
                return;
            }
            if (storage) {
                phase = "web storage setup";
                activity = startActivitySync(new Intent(open));
                storageReady();
                phase = "mouse drag";
                drag();
                phase = "short tap";
                shortTap();
                report("Native mouse drag and short Enter tap");
                phase = "web save";
                async("return window.__writeSlot();");
                close();
                for (int revision=1; revision<=2; revision++) {
                    phase = "web reopen " + revision;
                    activity = startActivitySync(new Intent(open));
                    storageReady();
                    async("return window.__readSlot(" + revision + ");");
                    report("Index and payload verified on reopen " + revision);
                    if (revision==1) async("return window.__writeSlot(2);");
                    close();
                }
                result.putString("stream",fixture + " PASS web save, overwrite and two fresh WebViews\n");
                status = Activity.RESULT_OK;
                return;
            }
            if (media || "yes".equals(args.getString("effects"))) {
                if (!media && !"MZ".equals(game.getString("engine"))) throw new AssertionError("MZ only");
                phase = media ? "media" : "particle rendering";
                activity = startActivitySync(new Intent(open));
                String last = "";
                long limit = SystemClock.elapsedRealtime() + 720000;
                while (SystemClock.elapsedRealtime() < limit) {
                    String state = eval(media ? "window.__mediaCheck || 'loading'" : "window.__effectCheck || 'loading'");
                    if (!last.equals(state)) { report(state); last = state; }
                    if (state.startsWith("\"FAIL ")) throw new AssertionError(state);
                    if (state.startsWith("\"PASS ")) {
                        if (media) {
                            result.putString("stream",fixture + " PASS media in WebView\n");
                            status = Activity.RESULT_OK;
                            return;
                        }
                        report("Animated effect in WebView");
                        phase = "short tap";
                        shortTap();
                        result.putString("stream",fixture + " PASS animated effect and short Enter tap in WebView\n");
                        status = Activity.RESULT_OK;
                        return;
                    }
                    SystemClock.sleep(2200);
                }
                throw new AssertionError("Timed out at " + last);
            }
            launch(open);
            if ("yes".equals(args.getString("resume"))) {
                phase = "load existing save";
                async("var old=window.$gameParty;var loaded=await DataManager.loadGame(1);" +
                    "if(loaded===false || old===$gameParty || !($gameParty instanceof Game_Party) || " +
                    "!($gamePlayer instanceof Game_Player) || !$gameMap.mapId())return false;" +
                    "SceneManager.goto(Scene_Map);$gameSystem.onAfterLoad();return true;");
                awaitScene("Scene_Map");
                check("$gameMap.mapId()>0 && !!$gamePlayer");
                result.putString("stream",fixture + " PASS existing slot 1 loaded into active map\n");
                status = Activity.RESULT_OK;
                return;
            }
            phase = "input";
            check("window.__probeKeys=[];['keydown','keyup'].forEach(function(k){document.addEventListener(k," +
                "function(e){if(e.keyCode===13)__probeKeys.push(e.type);},true);});true");
            long down = SystemClock.uptimeMillis();
            touch(down, MotionEvent.ACTION_DOWN);
            // On an unaccelerated emulator even one WebGL frame can take
            // several seconds. Keep the key down until the scene consumes it.
            long until = SystemClock.elapsedRealtime() + 30000;
            do {
                SystemClock.sleep(400);
            } while ("true".equals(eval("SceneManager._scene instanceof Scene_Title && !SceneManager.isSceneChanging()"))
                && SystemClock.elapsedRealtime() < until);
            touch(down, MotionEvent.ACTION_UP);
            check("__probeKeys.join(',')==='keydown,keyup'");
            report("Native Enter down/up");
            phase = "map";
            awaitScene("Scene_Map");
            check("$gameMap.mapId()>0 && $gameParty instanceof Game_Party");
            String map = eval("$gameMap.mapId()");
            if (!map.matches("[1-9][0-9]*")) throw new AssertionError("Invalid map");
            report("Map ready");
            phase = "save";
            async("if(await StorageManager.exists(Utils.RPGMAKER_NAME==='MV'?1:'file1'))" +
                "throw Error('Test slot occupied');$gameSystem.onBeforeSave();" +
                "return (await DataManager.saveGame(1))!==false;");
            report("Saved slot 1");
            close();
            phase = "reopen";
            launch(open);
            phase = "load";
            async("var old=window.$gameParty;var ok=await DataManager.loadGame(1);" +
                "return ok!==false && $gameParty!==old && $gameParty instanceof Game_Party && " +
                "$gamePlayer instanceof Game_Player && $gameMap.mapId()===" + map + ";");
            result.putString("stream",fixture + " PASS saved map loaded in fresh WebView\n");
            status = Activity.RESULT_OK;
        } catch (Throwable e) {
            result.putString("stream","FAIL " + phase + " " + e + "\n");
        } finally {
            close();
            if (controls != null)
                controls.edit().putBoolean("desktop",desktop).putBoolean("mouse",mouse).commit();
            finish(status,result);
        }
    }
    private void storageReady() throws Exception {
        long end = SystemClock.elapsedRealtime()+120000;
        while (SystemClock.elapsedRealtime()<end) {
            String state = eval("window.__storageCheck || 'loading'");
            if ("\"ready\"".equals(state)) {
                check("!StorageManager.isLocalMode() && !PocketHost.desktop()");
                int slot = Integer.parseInt(args.getString("slot","1"));
                check("window.__selectSlot(" + slot + ")");
                report("Index check " + eval("window.__indexState()"));
                return;
            }
            if (state.startsWith("\"FAIL ")) throw new AssertionError(state);
            SystemClock.sleep(500);
        }
        throw new AssertionError("Web storage not ready");
    }
    // Use a registered engine fixture. Only the two artificial plugins are
    // supplied by this test. The actual player loads the compiler and engine.
    private void syntaxCheck() throws Exception {
        long end = SystemClock.elapsedRealtime()+240000;
        while (!"true".equals(eval("!!window.Utils && !!window.StorageManager && document.readyState==='complete'"))) {
            if (SystemClock.elapsedRealtime()>end) throw new AssertionError("Engine unavailable");
            SystemClock.sleep(1000);
        }
        report("Engine ready");
        AtomicInteger loads = new AtomicInteger();
        runOnMainSync(() -> {
            WebView web = (WebView)find(activity.getWindow().getDecorView(),true);
            WebViewClient client = web.getWebViewClient();
            web.setWebViewClient(new WebViewClient() {
                @Override public WebResourceResponse shouldInterceptRequest(WebView view,WebResourceRequest request) {
                    String path = request.getUrl().getPath();
                    String js;
                    if ("/js/plugins/probe1.js".equals(path)) {
                        js = "const __settings={};__settings.x ??= 4;" +
                            "window.__first=document.currentScript.src.endsWith('/probe1.js') && __settings?.x===4;";
                    } else if ("/js/plugins/probe2.js".equals(path)) {
                        js = "window.__second=__settings?.x;window.__second ||= -1;";
                    } else {
                        if ("/__pocket__/babel.min.js".equals(path)) loads.incrementAndGet();
                        return client.shouldInterceptRequest(view,request);
                    }
                    return new WebResourceResponse("application/javascript","UTF-8",
                        new ByteArrayInputStream(js.getBytes(StandardCharsets.UTF_8)));
                }
            });
        });
        check("(function(){try{Function('var x;x ??= 4');return false;}catch(e){return e instanceof SyntaxError;}})()");
        long start = SystemClock.elapsedRealtime();
        eval("window.__stage='loading';[1,2].forEach(function(i){var s=document.createElement('script');" +
            "s.async=false;s.src='/js/plugins/probe'+i+'.js';s.onerror=function(){__stage='error';};" +
            "s.onload=function(){if(i===1)__stage=window.__first?'one':'invalid';" +
            "else __stage=__stage==='one' && window.__second===4?'pass':'invalid';};document.body.appendChild(s);});void 0");
        while (SystemClock.elapsedRealtime()-start<240000) {
            String state=eval("window.__stage");
            if ("\"pass\"".equals(state)) {
                report("Compiler requests " + loads.get() + " elapsed ms " + (SystemClock.elapsedRealtime()-start));
                if (loads.get()!=1) throw new AssertionError("Expected one compiler request");
                return;
            }
            if (!"\"loading\"".equals(state) && !"\"one\"".equals(state))
                throw new AssertionError(state + " compiler loads " + loads.get());
            SystemClock.sleep(300);
        }
        throw new AssertionError("Plugin load timeout");
    }
    private void menuInput() throws Exception {
        phase = "menu open";
        check("TouchInput.initialize();window.__panel=document.createElement('div');__panel.id='cheat-root';" +
            "__panel.innerHTML='<div class=cheat-window><input id=probeInput style=\"position:fixed;inset:0;top:40%;left:25%;width:50%;height:20%;z-index:99999;font-size:24px\"></div>';" +
            "document.body.appendChild(__panel);true");
        waitFor("document.getElementById('probeInput').offsetWidth>0");
        SystemClock.sleep(800);
        phase = "menu tap";
        runOnMainSync(() -> {
            View view=find(activity.getWindow().getDecorView(),true);
            long start=SystemClock.uptimeMillis();
            for (int a:new int[]{MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP}) {
                MotionEvent e=MotionEvent.obtain(start,SystemClock.uptimeMillis(),a,view.getWidth()/2f,view.getHeight()/2f,0);
                e.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
                view.dispatchTouchEvent(e);
                e.recycle();
            }
        });
        waitFor("document.activeElement.id==='probeInput'");
        report("Field focused");
        phase="input connection";
        SystemClock.sleep(1400);
        AtomicInteger connected = new AtomicInteger();
        runOnMainSync(() -> {
            WebView web=(WebView)find(activity.getWindow().getDecorView(),true);
            android.view.inputmethod.InputConnection input=web.onCreateInputConnection(new android.view.inputmethod.EditorInfo());
            if (input!=null && input.commitText("한글",1)) connected.set(1);
        });
        if (connected.get()==0) throw new AssertionError("No editable input connection");
        waitFor("document.activeElement.value==='한글'");
        report("Korean input committed");
        phase="close and restore";
        check("document.activeElement.blur();__panel.remove();true");
        SystemClock.sleep(1500);
        drag();
    }
    private void waitFor(String test) throws Exception {
        waitFor(test,30000);
    }
    private void waitFor(String test,long timeout) throws Exception {
        long until=SystemClock.elapsedRealtime()+timeout;
        do {
            if ("true".equals(eval(test))) return;
            SystemClock.sleep(400);
        } while (SystemClock.elapsedRealtime()<until);
        throw new AssertionError(test);
    }
    private void drag() throws Exception {
        long start = SystemClock.uptimeMillis();
        runOnMainSync(() -> {
            View view = find(activity.getWindow().getDecorView(),true);
            for (int action : new int[]{MotionEvent.ACTION_DOWN,MotionEvent.ACTION_MOVE,MotionEvent.ACTION_UP}) {
                float x = view.getWidth() * (action==MotionEvent.ACTION_DOWN ? 0.35f : 0.65f);
                MotionEvent event = MotionEvent.obtain(start,SystemClock.uptimeMillis(),action,x,view.getHeight()/2f,0);
                view.dispatchTouchEvent(event);
                event.recycle();
            }
        });
        check("window.__dragOK()");
    }
    private boolean registered(Context context,String fixture) throws Exception {
        for (Object item : context.getSharedPreferences("library",0).getAll().values()) {
            JSONObject record = new JSONObject(item.toString());
            Uri tree = Uri.parse(record.getString("tree"));
            if (DocumentsContract.getTreeDocumentId(tree).equals("primary:Download/" + fixture)
                    && "com.android.externalstorage.documents".equals(tree.getAuthority())) return true;
        }
        return false;
    }
    private void launch(Intent open) throws Exception {
        activity = startActivitySync(new Intent(open));
        awaitScene("Scene_Title");
        check("StorageManager.isLocalMode() && !!Graphics._canvas && Graphics._canvas.width>0");
        if (dcp()) {
            check("!!window.DCP && ['validateSaveState','generateFloor','canEscapeBattle'].every(function(k){" +
                "return typeof DCP[k]==='function';})");
            report("DCP browser plugins ready");
        }
        report("Title ready");
        report("Renderer " + eval("[Utils.RPGMAKER_NAME,!!Graphics._app,!!Graphics._effekseer].join('/')"));
    }
    private boolean dcp() { return "yes".equals(args.getString("dcp")); }
    private void close() {
        if (activity == null) return;
        runOnMainSync(activity::finish);
        waitForIdleSync();
        activity = null;
    }
    private View find(View parent,boolean web) {
        if (web ? parent instanceof WebView : "Enter".contentEquals(String.valueOf(parent.getContentDescription())))
            return parent;
        if (parent instanceof ViewGroup) {
            ViewGroup group = (ViewGroup)parent;
            for (int i = 0; i < group.getChildCount(); i++) {
                View item = find(group.getChildAt(i),web);
                if (item != null) return item;
            }
        }
        return null;
    }
    private void touch(long start,int action) {
        runOnMainSync(() -> {
            View target = find(activity.getWindow().getDecorView(),false);
            if (target == null || !target.isShown()) return;
            MotionEvent e = MotionEvent.obtain(start,SystemClock.uptimeMillis(),action,5,5,0);
            target.dispatchTouchEvent(e);
            e.recycle();
        });
    }
    // The graphics fixture has the actual MZ Input module but no SceneManager
    // loop. Sample at a deliberately slow pace to exercise short taps.
    private void shortTap() throws Exception {
        check("Input.initialize();window.__pressed=0;window.__released=false;" +
            "window.__sample=setInterval(function(){Input.update();" +
            "if(Input.isTriggered('ok'))__pressed++;" +
            "if(__pressed && !Input.isPressed('ok')){__released=true;clearInterval(__sample);}" +
            "},100);Input.keyMapper[13]==='ok'");
        long start = SystemClock.uptimeMillis();
        touch(start, MotionEvent.ACTION_DOWN);
        touch(start, MotionEvent.ACTION_UP);
        long end = SystemClock.elapsedRealtime()+15000;
        while (SystemClock.elapsedRealtime()<end) {
            if ("true".equals(eval("window.__pressed===1 && window.__released"))) return;
            SystemClock.sleep(250);
        }
        throw new AssertionError("Enter was not sampled and released");
    }
    private String eval(String expression) throws Exception {
        ArrayBlockingQueue<String> reply = new ArrayBlockingQueue<>(1);
        runOnMainSync(() -> {
            WebView web = (WebView)find(activity.getWindow().getDecorView(),true);
            if (web == null) reply.offer("waiting");
            else web.evaluateJavascript(expression, s -> reply.offer(String.valueOf(s)));
        });
        String value = reply.poll(120, TimeUnit.SECONDS);
        if (value == null) throw new AssertionError("WebView timed out");
        return value;
    }
    private void check(String expression) throws Exception {
        if (!"true".equals(eval(expression))) throw new AssertionError("Check failed " + expression);
    }
    private void async(String body) throws Exception {
        eval("window.__probe='busy';(async function(){" + body + "})().then(function(ok){" +
            "__probe=ok?'pass':'invalid';},function(e){__probe=String(e).slice(0,100);});void 0");
        long end = SystemClock.elapsedRealtime()+90000;
        while (SystemClock.elapsedRealtime()<end) {
            String output = eval("window.__probe");
            if ("\"pass\"".equals(output)) return;
            if (!"\"busy\"".equals(output)) throw new AssertionError(output);
            SystemClock.sleep(500);
        }
        throw new AssertionError("I/O timeout");
    }
    private void awaitScene(String scene) throws Exception {
        long end = SystemClock.elapsedRealtime()+600000;
        String last = "";
        while (SystemClock.elapsedRealtime()<end) {
            String state = eval("(function(){var sm=window.SceneManager,s=sm && sm._scene;" +
                // MZ swallows exceptions from renderer setup. Preserve the
                // exception for the test and rethrow it to the original engine.
                "if(window.PIXI && PIXI.Application && !window.__watchPixi && !s){" +
                "window.__watchPixi=true;PIXI.Application=new Proxy(PIXI.Application,{" +
                "construct:function(t,a,n){try{var app=Reflect.construct(t,a,n);" +
                "window.__renderer=app.renderer.gl?'gl':'no gl';return app;}catch(e){window.__renderer=String(e).slice(0,130);throw e;}}});}" +
                "if(window.effekseer && !window.__watchEffects && !s){" +
                "window.__watchEffects=true;var create=effekseer.createContext;" +
                "function wrap(obj,k){var method=obj[k];obj[k]=function(){try{" +
                "var result=method.apply(this,arguments);window.__renderer+=' '+k;return result;" +
                "}catch(e){window.__renderer+=' '+k+' '+String(e.stack||e).slice(0,400);throw e;}};}" +
                "effekseer.createContext=function(){var c=create.apply(this,arguments);" +
                "if(c){wrap(c,'init');wrap(c,'setRestorationOfStatesFlag');}return c;};}" +
                "var printer=document.getElementById('ErrorPrinter')||document.getElementById('errorPrinter');" +
                "if(printer && printer.innerText.trim())return 'failure '+printer.innerText.slice(0,160)+' '+window.__renderer;" +
                "if(!s)return [document.readyState,!!window.Utils,!!sm,!!window.$dataSystem,document.scripts.length," +
                "window.PIXI && PIXI.settings && PIXI.settings.PREFER_ENV,typeof WebGLRenderingContext," +
                "performance.getEntriesByType('resource').length].join('/');" +
                "var ready=sm._sceneStarted || (s.isStarted && s.isStarted());" +
                (dcp() ?
                "if(ready && !sm.isSceneChanging() && !s.isBusy() && !window.__volumeKey && " +
                "s.constructor.name==='Scene_VolumeCheck' && s._dcpPanelWindow && Array.isArray(s._dcpRows)){" +
                "var p=s._dcpPanelWindow,k=p._dcpFocusIdx!==s._dcpRows.length?40:p._dcpBottomAction==='reset'?39:13;" +
                "window.__volumeKey=k;pocketTouchKey(k,true);pocketTouchKey(k,false);" +
                "setTimeout(function(){window.__volumeKey=0;},700);}" : "") +
                "return ready && s instanceof " + scene + " && !sm.isSceneChanging() && !s.isBusy() ?" +
                "'ready':[s.constructor.name,!!ready,!!sm._stopped,!!window.$dataSystem," +
                "performance.getEntriesByType('resource').length].join('/');})()");
            if ("\"ready\"".equals(state)) return;
            if (state.startsWith("\"failure ")) throw new AssertionError(state);
            if (!state.equals(last)) { report(scene + " waiting " + state); last = state; }
            if (activity.isFinishing()) throw new AssertionError("Player closed");
            SystemClock.sleep(1500);
        }
        String error = eval("(document.getElementById('ErrorPrinter')||{}).innerText");
        throw new AssertionError("Scene timeout " + last + " " + error.substring(0, Math.min(150,error.length())));
    }
}
