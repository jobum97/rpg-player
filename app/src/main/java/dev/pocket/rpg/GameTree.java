package dev.pocket.rpg;

import android.content.ContentResolver;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

final class GameTree {
    private final ContentResolver resolver;
    private final Uri tree;
    final Entry root;
    private final Entry selected;
    private final Map<String, Map<String, Entry>> cache = new HashMap<>();
    private static final String[] COLUMNS = {Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME,
        Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED};

    final class Entry {
        final String name, id;
        final boolean dir;
        final long size, modified;
        Entry(Cursor c) {
            id = c.getString(0);
            name = c.getString(1);
            dir = Document.MIME_TYPE_DIR.equals(c.getString(2));
            size = c.isNull(3) ? -1 : c.getLong(3);
            modified = c.getLong(4);
        }
        InputStream open() throws IOException {
            if (dir) throw new IOException("EISDIR");
            InputStream in = resolver.openInputStream(DocumentsContract.buildDocumentUriUsingTree(tree, id));
            if (in == null) throw new IOException("EIO");
            return in;
        }
        String text(int limit) throws IOException {
            return new String(Paths.read(open(), limit), StandardCharsets.UTF_8);
        }
    }

    GameTree(ContentResolver resolver, Uri tree, String rootId) throws IOException {
        this.resolver = resolver;
        this.tree = tree;
        String id = DocumentsContract.getTreeDocumentId(tree);
        root = queryEntry(rootId == null ? id : rootId);
        selected = id.equals(root.id) || !"www".equalsIgnoreCase(root.name) ? root : queryEntry(id);
    }

    static final class Project {
        final GameTree files;
        final String engine;
        Project(GameTree files, String engine) {
            this.files = files;
            this.engine = engine;
        }
    }

    // Game.exe is a launcher shared by many engines. Identify only known RPG
    // Maker layouts inside the selected tree, without opening an executable.
    Project detectProject() throws IOException {
        String direct = engine();
        if (direct != null) return new Project(this,direct);
        for (String path : new String[]{"www","package.nw","package.nw/www"}) {
            Entry child = find(path);
            if (child == null || !child.dir) continue;
            GameTree nested = new GameTree(resolver,tree,child.id);
            String type = nested.engine();
            if (type != null) return new Project(nested,type);
        }
        Entry pkg = find("package.nw");
        if (pkg != null && !pkg.dir)
            throw new IOException("package.nw가 파일입니다. 압축을 푼 뒤 index.html이 있는 폴더를 선택하세요.");
        throw new IOException("MV·MZ 게임을 찾지 못했습니다. index.html, js, data가 있는 폴더나 www 또는 package.nw를 포함한 폴더를 선택하세요.");
    }

    private Entry queryEntry(String id) throws IOException {
        try (Cursor c = resolver.query(DocumentsContract.buildDocumentUriUsingTree(tree, id), COLUMNS, null, null, null)) {
            if (c == null || !c.moveToFirst()) throw new FileNotFoundException("폴더에 접근할 수 없습니다.");
            return new Entry(c);
        }
    }

    synchronized Map<String, Entry> children(Entry dir) throws IOException {
        if (!dir.dir) throw new IOException("ENOTDIR");
        Map<String, Entry> items = cache.get(dir.id);
        if (items != null) return items;
        items = new LinkedHashMap<>();
        Uri uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, dir.id);
        try (Cursor c = resolver.query(uri, COLUMNS, null, null, null)) {
            if (c == null) throw new IOException("폴더 목록을 읽을 수 없습니다.");
            while (c.moveToNext()) {
                Entry entry = new Entry(c);
                if (Paths.component(entry.name)) items.putIfAbsent(Paths.key(entry.name), entry);
            }
        }
        cache.put(dir.id, items);
        return items;
    }

    // NW.js resolves some paths from Game.exe and others from www/index.html.
    // Never walk into the parent of the directory authorized by the user.
    String resourcePath(String path) throws IOException {
        String safe = Paths.clean(path);
        String key = Paths.key(safe);
        String prefix = Paths.key(root.name);
        if ((prefix.equals("www") || prefix.equals("package.nw")) &&
                (key.equals(prefix) || key.startsWith(prefix+"/")) &&
                !children(root).containsKey(prefix)) {
            return safe.length() == prefix.length() ? "" : safe.substring(prefix.length()+1);
        }
        return safe;
    }

    Entry find(String path) throws IOException {
        return descend(root, Paths.clean(path));
    }

    // SavePathRelocation on deployed MV can put save/ next to Game.exe.
    // Read only the fixed sibling under the granted tree. Never interpret a
    // plugin parameter as a filesystem path or run JS during registration.
    Entry saveSource() throws IOException {
        if (selected != root) {
            Entry www = children(selected).get("www");
            Entry external = children(selected).get("save");
            if (www != null && www.id.equals(root.id) && external != null && external.dir
                    && usesLauncherSave()) return external;
        }
        return find("save");
    }

    private boolean usesLauncherSave() throws IOException {
        Entry config = find("js/plugins.js");
        if (config == null || config.dir || config.size > (8 << 20)) return false;
        Entry script = find("js/plugins/SavePathRelocation.js");
        if (script == null || script.dir || !"MV".equals(engine())) return false;
        String src = config.text(8 << 20);
        int start = src.indexOf('['), end = src.lastIndexOf(']');
        if (start < 0 || end < start || !src.substring(0,start).matches(
                "(?s).*\\b(?:var|const|let)\\s+\\$plugins\\s*=\\s*")) return false;
        try {
            JSONArray plugins = new JSONArray(src.substring(start,end+1));
            for (int i=0; i<plugins.length(); i++) {
                JSONObject item = plugins.optJSONObject(i);
                if (item == null || !"SavePathRelocation".equals(item.optString("name"))
                        || !Boolean.TRUE.equals(item.opt("status"))) continue;
                JSONObject params = item.optJSONObject("parameters");
                return params != null && "exe".equals(params.optString("BaseAt"))
                    && params.optString("RelatedName").matches("(?i)save/*");
            }
        } catch (JSONException malformed) { return false; }
        return false;
    }

    // Some desktop plugins store UI resources next to Game.exe. Only look in
    // an explicitly selected container, never in the parent of a SAF grant.
    Entry resource(String path) throws IOException {
        String safe = Paths.clean(path);
        Entry exact = descend(root, safe);
        if (exact != null || selected == root) return exact;
        String top = Paths.key(safe.split("/", 2)[0]);
        if (!top.equals("html") && !top.equals("assets") && !top.equals("resources") &&
                !top.equals("config") && !top.equals("settings.json") && !top.equals("package.json")) return null;
        if (children(root).containsKey(top)) return null;
        Entry www = children(selected).get("www");
        return www != null && root.id.equals(www.id) ? descend(selected, safe) : null;
    }

    // Browser requests can use a different export format on Android. Keep
    // fs.stat and directory enumeration faithful to the actual game files.
    Entry webResource(String path) throws IOException {
        Entry original = resource(path);
        if (original != null) return original;
        int dot = path.lastIndexOf('.');
        if (dot <= path.lastIndexOf('/') + 1) return null;
        String ext = Paths.key(path.substring(dot + 1));
        String group = Paths.key(path.substring(0, Math.max(0,path.indexOf('/'))));
        String[] alternatives;
        if ("audio".equals(group)) {
            switch (ext) {
                case "ogg": alternatives = new String[]{"m4a","mp3","wav"}; break;
                case "m4a": alternatives = new String[]{"ogg","mp3","wav"}; break;
                case "rpgmvm": alternatives = new String[]{"rpgmvo"}; break;
                case "rpgmvo": alternatives = new String[]{"rpgmvm"}; break;
                case "m4a_": alternatives = new String[]{"ogg_"}; break;
                case "ogg_": alternatives = new String[]{"m4a_"}; break;
                default: return null;
            }
        } else if ("movies".equals(group)) {
            if ("webm".equals(ext)) alternatives = new String[]{"mp4"};
            else if ("mp4".equals(ext)) alternatives = new String[]{"webm"};
            else return null;
        } else return null;
        for (String other : alternatives) {
            Entry match = find(path.substring(0,dot + 1) + other);
            if (match != null && !match.dir) return match;
        }
        return null;
    }

    private Entry descend(Entry current, String safe) throws IOException {
        if (!safe.isEmpty()) for (String name : safe.split("/")) {
            if (!current.dir) return null;
            current = children(current).get(Paths.key(name));
            if (current == null) break;
        }
        return current;
    }

    String engine() throws IOException {
        for (String path : new String[]{"index.html", "js/main.js", "data/System.json"}) {
            Entry file = find(path);
            if (file == null || file.dir) return null;
        }
        String boot = Paths.key(find("index.html").text(4 << 20) + find("js/main.js").text(8 << 20));
        for (String type : new String[]{"MV", "MZ"}) {
            String prefix = type.equals("MV") ? "js/rpg_" : "js/rmmz_";
            if (!boot.contains(prefix.substring(3) + "core.js")) continue;
            Entry core = find(prefix + "core.js");
            Entry managers = find(prefix + "managers.js");
            if (core != null && !core.dir && managers != null && !managers.dir
                && Paths.engine(core.text(8 << 20), type)) return type;
        }
        return null;
    }
}
