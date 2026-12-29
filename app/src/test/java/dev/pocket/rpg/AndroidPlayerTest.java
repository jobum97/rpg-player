package dev.pocket.rpg;

import android.content.*;
import android.app.AlertDialog;
import android.view.View;
import android.view.ViewGroup;
import android.view.MotionEvent;
import android.view.InputDevice;
import android.content.pm.ProviderInfo;
import android.database.*;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import android.webkit.*;
import org.json.JSONObject;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowContentResolver;
import org.robolectric.shadows.ShadowAlertDialog;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class AndroidPlayerTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();
    private GameTree tree;
    private Saves saves;
    private File root;
    private static final String HOST = "test.invalid";

    public static class Provider extends ContentProvider {
        private File base;
        @Override public boolean onCreate() { return true; }
        private File file(Uri uri) {
            String id = DocumentsContract.getDocumentId(uri);
            return new File(base, id);
        }
        private void row(MatrixCursor rows, File f) {
            rows.addRow(new Object[]{base.toPath().relativize(f.toPath()).toString().replace('\\','/'),
                f.getName(), f.isDirectory() ? Document.MIME_TYPE_DIR : "application/octet-stream",
                f.length(), f.lastModified()});
        }
        @Override public Cursor query(Uri uri, String[] projection, String s, String[] a, String order) {
            MatrixCursor rows = new MatrixCursor(projection);
            File file = file(uri);
            if (uri.getLastPathSegment().equals("children")) {
                for (File child : Objects.requireNonNull(file.listFiles())) row(rows,child);
            } else if (file.exists()) row(rows,file);
            return rows;
        }
        @Override public ParcelFileDescriptor openFile(Uri uri,String mode) throws FileNotFoundException {
            assertEquals("r",mode);
            return ParcelFileDescriptor.open(file(uri),ParcelFileDescriptor.MODE_READ_ONLY);
        }
        @Override public String getType(Uri uri) { return null; }
        @Override public Uri insert(Uri u, ContentValues v) { throw new AssertionError(); }
        @Override public int delete(Uri u,String w,String[] a) { throw new AssertionError(); }
        @Override public int update(Uri u,ContentValues v,String w,String[] a) { throw new AssertionError(); }
    }

    private void put(String path, String value) throws IOException {
        File f = new File(root, path);
        f.getParentFile().mkdirs();
        Files.write(f.toPath(), value.getBytes(StandardCharsets.UTF_8));
    }

    @Before public void prepare() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        root = temp.newFolder("game");
        Provider provider = new Provider();
        provider.base = temp.getRoot();
        ProviderInfo info = new ProviderInfo();
        info.authority = "dev.pocket.provider";
        provider.attachInfo(context,info);
        ShadowContentResolver.registerProviderInternal(info.authority,provider);
        tree = new GameTree(context.getContentResolver(),
            DocumentsContract.buildTreeDocumentUri(info.authority,"game"),null);
        saves = new Saves(temp.newFolder("app"),UUID.randomUUID().toString());
        put("index.html","<!doctype html><head></head><script src='js/main.js'></script>");
        put("js/main.js","load('js/rmmz_core.js')");
        put("Data/System.json","{}");
        put("js/rmmz_core.js","Utils.RPGMAKER_NAME = 'MZ';");
        put("js/rmmz_managers.js","/* managers */");
        put("js/rpg_core.js","Utils.RPGMAKER_NAME='MV';");
        put("js/rpg_managers.js","/* managers */");
        put("Save/file1.rmmzsave","seed");
        put("Movies/테스트.webm","0123456789");
    }

    @Test public void pluginErrorIncludesLocationAndNoQuery() {
        String syntax = "Uncaught SyntaxError: Unexpected token '<'";
        ConsoleMessage error = new ConsoleMessage(syntax,
            "https://" + HOST + "/js/plugins/Effects.js?v=7#tag", 8, ConsoleMessage.MessageLevel.ERROR);
        String text = PlayerActivity.consoleError(error,HOST);
        assertTrue(text.contains("HTML"));
        assertTrue(text.contains(syntax));
        assertTrue(text.endsWith("/js/plugins/Effects.js #8"));
        assertFalse(text.contains("v=7"));
        for (String source : new String[]{null, "https://" + HOST + "/index.html",
                "https://other.invalid/js/plugins/Effects.js"}) {
            assertFalse(PlayerActivity.consoleError(new ConsoleMessage(syntax,source,1,
                ConsoleMessage.MessageLevel.ERROR),HOST).contains("HTML"));
        }
    }

    @Test public void onlyKnownFileWarningProducesAGenericHint() {
        assertNull(PlayerActivity.alertHint(null));
        assertNull(PlayerActivity.alertHint("Ordinary dialogue"));
        assertNull(PlayerActivity.alertHint("File corrupted!"));
        String hint = PlayerActivity.alertHint("File corrupted！\n\nPlease reinstall the application. Private");
        assertTrue(hint.contains("원본"));
        assertFalse(hint.contains("Private"));
    }

    @Test public void libraryStarts() {
        try (org.robolectric.android.controller.ActivityController<LibraryActivity> activity =
                 Robolectric.buildActivity(LibraryActivity.class).setup()) {
            assertNotNull(activity.get().findViewById(android.R.id.content));
        }
    }

    private View managementButton(View view) {
        if ("게임 관리".contentEquals(String.valueOf(view.getContentDescription()))) return view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup)view;
            for (int i=0;i<group.getChildCount();i++) {
                View found = managementButton(group.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    @Test public void originalImportRequiresConfirmationAndCancelKeepsCurrentSave() throws Exception {
        Context app = RuntimeEnvironment.getApplication();
        String id = UUID.randomUUID().toString();
        JSONObject item = new JSONObject().put("id",id).put("name","Test game").put("engine","MZ")
            .put("tree",DocumentsContract.buildTreeDocumentUri("dev.pocket.provider","game").toString())
            .put("root","game");
        SharedPreferences library = app.getSharedPreferences("library",0);
        library.edit().putString(id,item.toString()).commit();
        Saves current = new Saves(app.getFilesDir(),id);
        current.seed(tree);
        current.write(current.file("save/file1.rmmzsave"),new byte[]{2});
        try (org.robolectric.android.controller.ActivityController<LibraryActivity> activity =
                 Robolectric.buildActivity(LibraryActivity.class).setup()) {
            View more = managementButton(activity.get().getWindow().getDecorView());
            assertNotNull(more);
            more.performClick();
            AlertDialog options = ShadowAlertDialog.getLatestAlertDialog();
            assertEquals("원본 폴더에서 세이브 가져오기",options.getListView().getItemAtPosition(2));
            Shadows.shadowOf(options).clickOnItem(2);
            AlertDialog confirmation = ShadowAlertDialog.getLatestAlertDialog();
            assertNotSame(options,confirmation);
            assertEquals("교체",confirmation.getButton(DialogInterface.BUTTON_POSITIVE).getText().toString());
            confirmation.getButton(DialogInterface.BUTTON_NEGATIVE).performClick();
            assertArrayEquals(new byte[]{2},Files.readAllBytes(current.file("save/file1.rmmzsave").toPath()));
            assertFalse(current.canUndo());
        } finally { library.edit().remove(id).commit(); }
    }

    @Test public void gameKeyLayoutSurvivesRestartAndSwapsDuplicates() {
        PadLayout original = new PadLayout("");
        assertEquals(33, original.get(0));
        original.assign(0,90);
        assertEquals(33,original.get(4));
        original.assign(5,8);
        assertEquals("Backspace",PadLayout.name(original.get(5)));
        String stored = original.encode();
        PadLayout restored = new PadLayout(stored);
        assertEquals(90,restored.get(0));
        assertEquals(8,restored.get(5));
        assertEquals(33,new PadLayout("90,90,33,34,16,13").get(0));
        assertEquals(33,new PadLayout("90,88,33,34,16,?").get(0));
        assertEquals(33,new PadLayout("broken").get(0));
        for (int key : PadLayout.choices()) {
            original.assign(1,key);
            assertEquals(key,new PadLayout(original.encode()).get(1));
        }
        Set<Integer> keys = new HashSet<>();
        for (int index=0;index<PadLayout.GROUPS.length;index++) {
            for (int key : PadLayout.choices(index)) {
                assertTrue(keys.add(key));
                assertFalse(PadLayout.name(key).isEmpty());
            }
        }
        assertEquals(new HashSet<>(Arrays.asList(PadLayout.choices())),keys);
        assertEquals("숫자패드 7",PadLayout.name(103));
        assertEquals("F12",PadLayout.label(123));
        assertEquals("Alt",PadLayout.label(18));
        assertEquals("'",PadLayout.label(222));
        assertEquals("33,34,16,88,90,13",new PadLayout("").encode());
    }

    private boolean sendTouch(MouseControls mouse, View view, int action, int source) {
        MotionEvent event = MotionEvent.obtain(0,0,action,100,150,0);
        try {
            event.setSource(source);
            return mouse.onTouch(view,event);
        } finally { event.recycle(); }
    }

    @Test public void mouseModeIsOptInPreservesPhysicalMouseAndReleasesOnExit() {
        try (org.robolectric.android.controller.ActivityController<LibraryActivity> scene =
                 Robolectric.buildActivity(LibraryActivity.class).setup()) {
            LibraryActivity owner = scene.get();
            SharedPreferences prefs = owner.getSharedPreferences(UUID.randomUUID().toString(),0);
            List<String> sent = new ArrayList<>();
            View surface = new View(owner);
            surface.layout(0,0,400,300);
            MouseControls mouse = new MouseControls(owner,prefs,sent::add);
            assertFalse(mouse.active());
            int touch = InputDevice.SOURCE_TOUCHSCREEN;
            assertFalse(sendTouch(mouse,surface,MotionEvent.ACTION_DOWN,touch));
            mouse.enable(true);
            assertTrue(new MouseControls(owner,prefs,sent::add).active());
            assertFalse(sendTouch(mouse,surface,MotionEvent.ACTION_DOWN,InputDevice.SOURCE_MOUSE));
            GameBridge bridge = new GameBridge(tree,saves,true,()->{});
            mouse.setNativeMenu(bridge::menuOpen);
            bridge.menuVisible(true);
            assertFalse(sendTouch(mouse,surface,MotionEvent.ACTION_DOWN,touch));
            bridge.menuVisible(false);
            assertFalse(sendTouch(mouse,surface,MotionEvent.ACTION_MOVE,touch));
            assertFalse(sendTouch(mouse,surface,MotionEvent.ACTION_UP,touch));
            assertTrue(sent.isEmpty());
            assertTrue(sendTouch(mouse,surface,MotionEvent.ACTION_DOWN,touch));
            assertTrue(sendTouch(mouse,surface,MotionEvent.ACTION_MOVE,touch));
            assertTrue(sendTouch(mouse,surface,MotionEvent.ACTION_UP,touch));
            assertTrue(sent.get(0).endsWith("('down',0.25,0.5,0)"));
            assertTrue(sent.get(1).endsWith("('move',0.25,0.5,0)"));
            assertTrue(sent.get(2).endsWith("('up',0.25,0.5,0)"));
            mouse.bar.getChildAt(0).performClick();
            Shadows.shadowOf(ShadowAlertDialog.getLatestAlertDialog()).clickOnItem(2);
            mouse.bar.getChildAt(1).performClick();
            mouse.bar.getChildAt(2).performClick();
            assertTrue(sent.get(3).endsWith("('wheel',-1)"));
            assertTrue(sent.get(4).endsWith("('wheel',1)"));
            sendTouch(mouse,surface,MotionEvent.ACTION_DOWN,touch);
            assertTrue(sent.get(5).endsWith("('down',0.25,0.5,2)"));
            mouse.bar.getChildAt(3).performClick();
            assertTrue(sent.get(6).endsWith("('cancel')"));
            assertFalse(mouse.active());
            assertFalse(prefs.getBoolean("mouse",true));
            mouse.enable(true);
            sendTouch(mouse,surface,MotionEvent.ACTION_DOWN,touch);
            sendTouch(mouse,surface,MotionEvent.ACTION_CANCEL,touch);
            assertTrue(sent.get(7).endsWith("('down',0.25,0.5,0)"));
            assertTrue(sent.get(8).endsWith("('cancel')"));
            assertEquals(9,sent.size());
        }
    }

    @Test public void zipRestoreIsVisibleAcrossPlayerSessions() throws Exception {
        saves.seed(tree);
        ByteArrayOutputStream archive = new ByteArrayOutputStream();
        saves.export(archive);
        GameBridge bridge = new GameBridge(tree,saves,true,()->{});
        assertTrue(new JSONObject(bridge.io("write","save/file1.rmmzsave","bmV3")).getBoolean("data"));
        saves.restore(new ByteArrayInputStream(archive.toByteArray()),"MZ");
        Saves next = new Saves(saves.dir.getParentFile(),saves.dir.getName());
        GameBridge reopened = new GameBridge(tree,next,true,()->{});
        assertEquals("c2VlZA==",new JSONObject(reopened.io("read","save/file1.rmmzsave","")).getString("data"));
        next.undoRestore();
        assertEquals("bmV3",new JSONObject(reopened.io("read","save/file1.rmmzsave","")).getString("data"));
        assertEquals("seed",tree.find("Save/file1.rmmzsave").text(10));
    }

    @Test public void usesActualBootScript() throws Exception {
        assertEquals("MZ",tree.engine());
        put("js/main.js","load('js/rpg_core.js')");
        assertEquals("MV",tree.engine());
        put("js/main.js","load('js/other.js')");
        assertNull(tree.engine());
    }

    private void mzPackage(String prefix) throws IOException {
        put(prefix+"index.html","<script src='js/main.js'></script>");
        put(prefix+"js/main.js","load('js/rmmz_core.js')");
        put(prefix+"js/rmmz_core.js","Utils.RPGMAKER_NAME = 'MZ';");
        put(prefix+"js/rmmz_managers.js","/* MZ */");
        put(prefix+"data/System.json","{}");
        put(prefix+"save/file1.rmmzsave","slot");
    }

    @Test public void findsMzPackageAndKeepsItsOwnSaveAndWww() throws Exception {
        put("js/main.js","/* no engine at launcher */");
        put("Game.exe","launcher");
        mzPackage("package.nw/");
        put("package.nw/www/options.json","{}");
        GameTree.Project selected = tree.detectProject();
        assertEquals("MZ",selected.engine);
        assertEquals("game/package.nw",selected.files.root.id);
        assertEquals("game/package.nw/save",selected.files.saveSource().id);
        assertEquals("data/System.json",selected.files.resourcePath("PACKAGE.NW/data/System.json"));
        assertEquals("www/options.json",selected.files.resourcePath("www/options.json"));
        assertNull(selected.files.resource("Game.exe"));
        saves.seed(selected.files);
        assertEquals("slot",new String(Files.readAllBytes(saves.file("save/file1.rmmzsave").toPath()),StandardCharsets.UTF_8));
        assertEquals(selected.files.root.id,new GameTree(RuntimeEnvironment.getApplication().getContentResolver(),
            DocumentsContract.buildTreeDocumentUri("dev.pocket.provider","game/package.nw"),null).detectProject().files.root.id);
    }

    @Test public void packageWithWwwDoesNotRequireLauncher() throws Exception {
        put("js/main.js","/* no engine */");
        mzPackage("PACKAGE.NW/www/");
        assertEquals("game/PACKAGE.NW/www",tree.detectProject().files.root.id);
    }

    @Test public void executableAndPackageNamesAloneDoNotIdentifyAnEngine() throws Exception {
        put("js/main.js","/* no engine */");
        put("Game.exe","launcher");
        put("package.nw/index.html","<html></html>");
        assertThrows(IOException.class,tree::detectProject);
    }

    @Test public void directProjectWinsOverNestedPackage() throws Exception {
        mzPackage("package.nw/");
        assertEquals("game",tree.detectProject().files.root.id);
    }

    // Optional read-only integration run against a locally owned package.
    @Test public void importLocalMzPackage() throws Exception {
        String path = System.getenv("POCKET_MZ_PACKAGE");
        Assume.assumeTrue(path != null && !path.isEmpty());
        File outer = new File(path).getCanonicalFile();
        File pkg = new File(outer,"package.nw");
        assertTrue(pkg.isDirectory() && !Files.isSymbolicLink(pkg.toPath()));
        Context context = RuntimeEnvironment.getApplication();
        Provider provider = new Provider();
        provider.base = outer.getParentFile();
        ProviderInfo info = new ProviderInfo();
        info.authority = "dev.pocket.packagefixture";
        provider.attachInfo(context,info);
        ShadowContentResolver.registerProviderInternal(info.authority,provider);
        Uri treeUri = DocumentsContract.buildTreeDocumentUri(info.authority,outer.getName());
        GameTree.Project project = new GameTree(context.getContentResolver(),treeUri,null).detectProject();
        assertEquals("MZ",project.engine);
        assertEquals("package.nw",project.files.root.name);
        Uri directUri = DocumentsContract.buildTreeDocumentUri(info.authority,outer.getName()+"/package.nw");
        GameTree.Project direct = new GameTree(context.getContentResolver(),directUri,null).detectProject();
        assertEquals(project.files.root.id,direct.files.root.id);
        assertEquals(project.engine,direct.engine);
        assertEquals(project.files.saveSource().id,direct.files.saveSource().id);
        assertEquals(project.files.find("index.html").id,direct.files.find("index.html").id);
        assertNull(direct.files.resource("Game.exe"));
        saves.seed(project.files);
        GameTree reopened = new GameTree(context.getContentResolver(),treeUri,project.files.root.id);
        assertEquals("MZ",reopened.engine());
        saves.importSource(reopened,project.engine);
        int count = 0;
        for (File file : Objects.requireNonNull(new File(pkg,"save").listFiles())) {
            if (!file.getName().matches("(?i)file[0-9]+[.]rmmzsave")) continue;
            assertArrayEquals(Files.readAllBytes(file.toPath()),
                    Files.readAllBytes(saves.file("save/"+file.getName()).toPath()));
            count++;
        }
        assertTrue(count>0);
    }

    @Test public void saveIsolationAndBackup() throws Exception {
        saves.seed(tree);
        GameBridge bridge = new GameBridge(tree,saves,true,()->{});
        assertEquals("c2VlZA==",new JSONObject(bridge.io("read","/save/FILE1.rmmzsave","")).getString("data"));
        assertTrue(new JSONObject(bridge.io("rename","/save/file1.rmmzsave","save/file1.rmmzsave_")).getBoolean("data"));
        assertTrue(new JSONObject(bridge.io("write","/save/file1.rmmzsave","bmV3")).getBoolean("data"));
        saves.seed(tree);
        assertEquals("bmV3",new JSONObject(bridge.io("read","save/file1.rmmzsave","")).getString("data"));
        assertEquals("seed",tree.find("Save/file1.rmmzsave").text(10));
        assertEquals("EACCES",new JSONObject(bridge.io("remove","index.html","")).getString("error"));
        assertEquals("EACCES",new JSONObject(bridge.io("write","save/../bad","")).getString("error"));
        assertEquals("EACCES",new JSONObject(new GameBridge(tree,saves,false,()->{}).io("read","index.html","")).getString("error"));
    }

    @Test public void reimportOriginalIsReversibleAndRejectsMissingOrWrongFiles() throws Exception {
        saves.seed(tree);
        saves.write(saves.file("save/file1.rmmzsave"),new byte[]{7});
        put("Save/file1.rmmzsave","new");
        put("Save/Extras/한글.dat","nested");
        // A provider change during a copy must not install a partial save.
        assertThrows(IOException.class,()->saves.importSource(tree,"MZ"));
        assertFalse(saves.canUndo());
        ContentResolver cr = RuntimeEnvironment.getApplication().getContentResolver();
        Uri uri = DocumentsContract.buildTreeDocumentUri("dev.pocket.provider","game");
        tree = new GameTree(cr,uri,null);
        saves.importSource(tree,"MZ");
        File slot = saves.file("save/file1.rmmzsave");
        assertArrayEquals("new".getBytes(StandardCharsets.UTF_8),Files.readAllBytes(slot.toPath()));
        assertTrue(saves.file("save/extras/한글.dat").isFile());
        assertThrows(IOException.class,()->saves.importSource(tree,"MV"));
        put("Save/file1.rmmzsave","");
        put("Save/config.rmmzsave","preferences");
        put("Save/global.rmmzsave","index");
        tree = new GameTree(cr,uri,null);
        assertThrows(IOException.class,()->saves.importSource(tree,"MZ"));
        assertEquals(3,slot.length());
        saves.undoRestore();
        assertArrayEquals(new byte[]{7},Files.readAllBytes(slot.toPath()));
        assertFalse(saves.file("save/extras/한글.dat").exists());
        assertEquals("",tree.find("Save/file1.rmmzsave").text(10));
    }

    @Test public void launcherSaveRequiresActualMvPluginAndParentGrant() throws Exception {
        put("www/index.html","game");
        put("www/js/main.js","load('js/rpg_core.js')");
        put("www/js/rpg_core.js","Utils.RPGMAKER_NAME='MV';");
        put("www/js/rpg_managers.js","/* MV */");
        put("www/data/System.json","{}");
        put("www/save/file1.rpgsave","inner");
        put("Save/file1.rpgsave","outer");
        String config = "// generated\nvar $plugins =\n[{\"name\":\"SavePathRelocation\",\"status\":true,"
            + "\"parameters\":{\"BaseAt\":\"exe\",\"RelatedName\":\"save\"}}];\n";
        put("www/js/plugins.js",config);
        ContentResolver cr = RuntimeEnvironment.getApplication().getContentResolver();
        Uri whole = DocumentsContract.buildTreeDocumentUri("dev.pocket.provider","game");
        assertEquals("game/www/save",new GameTree(cr,whole,"game/www").saveSource().id);
        put("www/js/plugins/SavePathRelocation.js","/* plugin */");
        GameTree direct = new GameTree(cr,DocumentsContract.buildTreeDocumentUri(
            "dev.pocket.provider","game/www"),null);
        assertEquals("game/www/save",direct.saveSource().id);
        GameTree container = new GameTree(cr,whole,"game/www");
        assertEquals("game/Save",container.saveSource().id);
        saves.seed(container);
        GameBridge bridge = new GameBridge(container,saves,true,()->{});
        assertEquals("b3V0ZXI=",new JSONObject(bridge.io("read","save/file1.rpgsave","")).getString("data"));
        assertEquals("EACCES",new JSONObject(bridge.io("read","../save/file1.rpgsave","")).getString("error"));
        assertTrue(new JSONObject(bridge.io("write","save/file1.rpgsave","bmV3")).getBoolean("data"));
        assertEquals("outer",tree.find("Save/file1.rpgsave").text(10));
        assertEquals("inner",container.find("save/file1.rpgsave").text(10));
        saves.importSource(container,"MV");
        assertEquals("b3V0ZXI=",new JSONObject(bridge.io("read","save/file1.rpgsave","")).getString("data"));
        for (String invalid : Arrays.asList(config.replace("true","false"),config.replace("exe","www"),
                config.replace("save","../save"),"var $plugins = [broken];")) {
            put("www/js/plugins.js",invalid);
            assertEquals("game/www/save",new GameTree(cr,whole,"game/www").saveSource().id);
        }
    }

    @Test public void supportsSubfoldersAndExecutableRelativePaths() throws Exception {
        put("www/save/Run01/File1.rmmzsave","old");
        put("www/Data/Items.json","[]");
        GameTree www = new GameTree(RuntimeEnvironment.getApplication().getContentResolver(),
            DocumentsContract.buildTreeDocumentUri("dev.pocket.provider","game"),"game/www");
        saves.seed(www);
        GameBridge bridge = new GameBridge(www,saves,true,()->{});
        assertEquals("b2xk",new JSONObject(bridge.io("read","WWW/save/run01/file1.rmmzsave","")).getString("data"));
        assertEquals("W10=",new JSONObject(bridge.io("read","www\\data\\items.json","")).getString("data"));
        assertTrue(new JSONObject(bridge.io("mkdir","/www/Save/Run02","")).getBoolean("data"));
        assertTrue(new JSONObject(bridge.io("rename","save/run01/file1.rmmzsave","www/save/run02/b.rmmzsave")).getBoolean("data"));
        assertEquals("b2xk",new JSONObject(bridge.io("read","SAVE/RUN02/B.rmmzsave","")).getString("data"));
        assertEquals("old",www.find("save/run01/file1.rmmzsave").text(100));
        assertEquals("EACCES",new JSONObject(bridge.io("write","www/save/run01/../../System.json","")).getString("error"));
        GameClient client = new GameClient(new PlayerActivity(),www,saves,HOST,"");
        WebResourceResponse response = client.shouldInterceptRequest(null,request("https://test.invalid/www/save/run02/b.rmmzsave",null));
        assertArrayEquals(new byte[]{111,108,100}, Paths.read(response.getData(),10));
    }

    @Test public void desktopAssetsStayWithinSelectedGameFolder() throws Exception {
        put("www/index.html","game");
        put("html/extra.txt","ok");
        put("www/config/local.json","{}");
        put("config/outside.json","{}");
        put("notes.txt","private");
        ContentResolver cr = RuntimeEnvironment.getApplication().getContentResolver();
        GameTree container = new GameTree(cr,DocumentsContract.buildTreeDocumentUri(
            "dev.pocket.provider","game"),"game/www");
        GameTree direct = new GameTree(cr,DocumentsContract.buildTreeDocumentUri(
            "dev.pocket.provider","game/www"),null);
        assertNull(direct.resource("html/extra.txt"));
        assertNull(container.resource("notes.txt"));
        assertNull(container.resource("config/outside.json"));
        assertNull(container.resource("save/file1.rmmzsave"));
        assertNull(container.find("html/extra.txt"));
        assertEquals("ok",container.resource("./HTML/extra.txt").text(8));
        saves.seed(container);
        GameBridge bridge = new GameBridge(container,saves,true,()->{});
        assertEquals("extra.txt",new JSONObject(bridge.io("list","./html","")).getJSONArray("data").getString(0));
        assertEquals("EACCES",new JSONObject(bridge.io("read","../html/extra.txt","")).getString("error"));
        GameClient client = new GameClient(new PlayerActivity(),container,saves,HOST,"");
        WebResourceResponse reply = client.shouldInterceptRequest(null,request("https://test.invalid/html/extra.txt",null));
        assertArrayEquals(new byte[]{111,107},Paths.read(reply.getData(),8));
    }

    @Test public void pluginSettingsStayPrivateAndMergeWithResources() throws Exception {
        put("Config/Stock.json","seed");
        saves.seed(tree);
        GameBridge bridge = new GameBridge(tree,saves,true,()->{});
        assertTrue(new JSONObject(bridge.io("write","config/stock.json","bmV3")).getBoolean("data"));
        assertTrue(new JSONObject(bridge.io("write","Config/Extra.json","W10=")).getBoolean("data"));
        assertEquals("bmV3",new JSONObject(bridge.io("read","CONFIG/Stock.json","")).getString("data"));
        assertEquals(2,new JSONObject(bridge.io("list","config","")).getJSONArray("data").length());
        assertEquals("seed",tree.find("Config/Stock.json").text(10));
        assertEquals("EACCES",new JSONObject(bridge.io("rename","config/extra.json","js/main.js")).getString("error"));
        assertEquals("EACCES",new JSONObject(bridge.io("write","index.html","W10=")).getString("error"));
        assertEquals("EACCES",new JSONObject(bridge.io("write","config/../other.json","W10=")).getString("error"));
        GameClient client = new GameClient(new PlayerActivity(),tree,saves,HOST,"");
        WebResourceResponse response = client.shouldInterceptRequest(null,request("https://test.invalid/Config/Stock.json",null));
        assertArrayEquals(new byte[]{110,101,119},Paths.read(response.getData(),10));
        assertTrue(new JSONObject(bridge.io("remove","config/stock.json","")).getBoolean("data"));
        assertEquals("c2VlZA==",new JSONObject(bridge.io("read","config/stock.json","")).getString("data"));
    }

    private WebResourceRequest request(String url, String range) {
        return new WebResourceRequest() {
            public Uri getUrl(){ return Uri.parse(url); }
            public boolean isForMainFrame(){return url.endsWith("index.html");}
            public boolean isRedirect(){return false;}
            public boolean hasGesture(){return false;}
            public String getMethod(){return "GET";}
            public Map<String,String> getRequestHeaders(){
                return range == null ? Collections.emptyMap() : Collections.singletonMap("range",range);
            }
        };
    }

    @Test public void jsonSettingsCanBeReplacedThroughUnfinishedFile() throws Exception {
        String path = "./www/cheat-settings/kv-storage.json";
        String staging = path + ".unfinished";
        put("www/cheat-settings/kv-storage.json","original");
        GameBridge bridge = new GameBridge(tree,saves,true,()->{});
        for (String payload : new String[]{"e30=","eyJhIjoxfQ=="}) {
            assertTrue(new JSONObject(bridge.io("write",staging,payload)).getBoolean("data"));
            assertTrue(new JSONObject(bridge.io("rename",staging,path)).getBoolean("data"));
            assertFalse(new JSONObject(bridge.io("exists",staging,"")).getBoolean("data"));
            GameBridge next = new GameBridge(tree,saves,true,()->{});
            assertEquals(payload,new JSONObject(next.io("read",path,"")).getString("data"));
        }
        assertEquals("original",tree.find("www/cheat-settings/kv-storage.json").text(64));
        for (String blocked : new String[]{"a.js.unfinished","a.unfinished","a.json.unfinished.js"})
            assertEquals("EACCES",new JSONObject(bridge.io("write",blocked,"e30=")).getString("error"));
    }

    @Test public void legacyCompilerComesOnlyFromAppAssets() throws Exception {
        put("__pocket__/babel.min.js","game copy");
        try (var controller = Robolectric.buildActivity(PlayerActivity.class)) {
            GameClient client = new GameClient(controller.get(),tree,saves,HOST,"");
            String path = "/__pocket__/babel.min.js";
            assertEquals(403,client.shouldInterceptRequest(null,request("https://other.invalid"+path,null)).getStatusCode());
            WebResourceResponse js = client.shouldInterceptRequest(null,request("https://"+HOST+path,null));
            assertEquals(200,js.getStatusCode());
            assertEquals("application/javascript",js.getMimeType());
            byte[] expected = Paths.read(RuntimeEnvironment.getApplication().getAssets().open("babel/babel.min.js"),4<<20);
            assertArrayEquals(expected,Paths.read(js.getData(),4<<20));
        }
    }

    @Test public void mediaFallbackHonorsOriginalAndKeepsEngineFormatsSeparate() throws Exception {
        put("Audio/Se/한 글.Ogg","ogg");
        put("Audio/Se/Both.m4a","m4a");
        put("Audio/Se/Both.ogg","native");
        put("Audio/Se/Voice.mp3","mp3");
        put("Audio/Se/Hit.Wav","wav");
        put("Audio/Se/Alt.m4a","aac");
        put("Audio/Se/Variant.rpgmvo","mv");
        put("Audio/Se/Variant.m4a_","mz");
        put("Other/File.ogg","other");
        put("Audio/Bgm/File.ogg","bgm");
        GameClient client = new GameClient(new PlayerActivity(),tree,saves,HOST,"");
        String base = "https://test.invalid/audio/se/";
        String[][] variants = {
            {Uri.encode("한 글")+".M4A","audio/ogg","ogg"},
            {"Both.m4a","audio/mp4","m4a"},{"Both.ogg","audio/ogg","native"},
            {"voice.ogg","audio/mpeg","mp3"},{"Hit.ogg","audio/wav","wav"},
            {"Alt.ogg","audio/mp4","aac"}
        };
        for (String[] variant : variants) {
            WebResourceResponse response = client.shouldInterceptRequest(null,request(base+variant[0]+"?v=1",null));
            assertEquals(200,response.getStatusCode());
            assertEquals(variant[1],response.getMimeType());
            assertEquals(variant[2],new String(Paths.read(response.getData(),100),StandardCharsets.UTF_8));
        }
        assertEquals("mv",tree.webResource("audio/se/Variant.rpgmvm").text(10));
        assertEquals("mz",tree.webResource("audio/se/Variant.ogg_").text(10));
        for (String missing : new String[]{"other/file.m4a","audio/se/File.m4a","audio/se/Variant.ogg",
                "audio/se/Both.rpgmvo","audio/se/Voice.ogg_","audio/se/Voice.js","audio/se/Hit.mp4"})
            assertNull(tree.webResource(missing));
        assertNull(tree.resource("audio/se/Voice.ogg"));
        assertThrows(IOException.class,()->tree.webResource("audio/se/../bgm/File.m4a"));
    }

    @Test public void videoFallbackUsesActualMimeAndRange() throws Exception {
        put("Movies/clip.MP4","mp4");
        put("Movies/dual.mp4","abcd");
        put("Movies/dual.webm","webm");
        GameClient client = new GameClient(new PlayerActivity(),tree,saves,HOST,"");
        String base = "https://test.invalid/movies/";
        String url = base+Uri.encode("테스트")+".mp4";
        WebResourceResponse part = client.shouldInterceptRequest(null,request(url,"bytes=7-"));
        assertEquals(206,part.getStatusCode());
        assertEquals("bytes 7-9/10",part.getResponseHeaders().get("Content-Range"));
        assertEquals("video/webm",part.getMimeType());
        assertArrayEquals(new byte[]{55,56,57},Paths.read(part.getData(),3));
        assertEquals(416,client.shouldInterceptRequest(null,request(url,"bytes=10-")).getStatusCode());
        assertEquals("video/mp4",client.shouldInterceptRequest(null,request(base+"clip.webm",null)).getMimeType());
        assertEquals("abcd",tree.webResource("movies/dual.mp4").text(10));
        assertEquals("webm",tree.webResource("movies/dual.webm").text(10));
    }

    @Test public void localHtmlInjectionAndMedia() throws Exception {
        GameClient client = new GameClient(new PlayerActivity(),tree,saves,HOST,"//RUNTIME\n");
        String base = "https://test.invalid/";
        WebResourceResponse html = client.shouldInterceptRequest(null, request(base+"index.html",null));
        String text = new String(Paths.read(html.getData(),1024),StandardCharsets.UTF_8);
        assertTrue(text.contains("<head><script>//RUNTIME"));
        assertTrue(text.indexOf("RUNTIME") < text.indexOf("main.js"));
        assertEquals(403,client.shouldInterceptRequest(null,request("https://other.invalid/index.html",null)).getStatusCode());
        assertEquals(404,client.shouldInterceptRequest(null,request(base+"%2e%2e/secret",null)).getStatusCode());
        String url = base + "movies/" + Uri.encode("테스트") + ".WEBM";
        WebResourceResponse part = client.shouldInterceptRequest(null,request(url,"bytes=2-5"));
        assertEquals(206,part.getStatusCode());
        assertEquals("video/webm",part.getMimeType());
        assertEquals("bytes 2-5/10",part.getResponseHeaders().get("Content-Range"));
        assertArrayEquals(new byte[]{50,51,52,53},Paths.read(part.getData(),4));
        assertEquals(416,client.shouldInterceptRequest(null,request(url,"bytes=12-")).getStatusCode());
    }
}
