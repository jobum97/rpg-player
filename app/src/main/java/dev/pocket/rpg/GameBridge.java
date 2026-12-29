package dev.pocket.rpg;

import android.util.Base64;
import android.webkit.JavascriptInterface;
import org.json.*;
import java.io.*;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.Map;

final class GameBridge {
    private final GameTree game;
    private final Saves saves;
    private final boolean desktop;
    private final boolean desktopGraphics;
    private final Runnable exit;
    private volatile boolean menuOpen;
    private Runnable menuChanged = () -> {};

    GameBridge(GameTree game, Saves saves, boolean desktop, Runnable exit) {
        this(game, saves, desktop, false, exit);
    }

    GameBridge(GameTree game, Saves saves, boolean desktop, boolean desktopGraphics, Runnable exit) {
        this.game = game;
        this.saves = saves;
        this.desktop = desktop;
        this.desktopGraphics = desktopGraphics;
        this.exit = exit;
    }

    @JavascriptInterface public boolean desktop() { return desktop; }
    @JavascriptInterface public boolean preferDesktopGraphics() { return desktopGraphics; }
    @JavascriptInterface public void exitGame() { exit.run(); }
    void onMenuChanged(Runnable listener) { menuChanged = listener; }
    @JavascriptInterface public void menuVisible(boolean visible) {
        if (menuOpen == visible) return;
        menuOpen = visible;
        menuChanged.run();
    }
    boolean menuOpen() { return menuOpen; }

    @JavascriptInterface public String io(String op, String name, String value) {
        if (!desktop) return "{\"error\":\"EACCES\"}";
        try {
            return new JSONObject().put("data", perform(op, game.resourcePath(name), value)).toString();
        } catch (Exception e) {
            String code = e.getMessage();
            if (e instanceof FileNotFoundException) code = "ENOENT";
            if (code == null || !code.matches("E[A-Z]+")) code = "EIO";
            return "{\"error\":\"" + code + "\"}";
        }
    }

    private Object perform(String op, String path, String value) throws Exception {
        boolean save = Saves.isSave(path);
        if (op.equals("mkdir")) {
            if (path.isEmpty()) return true;
            File folder = saves.privateFile(path, true);
            GameTree.Entry original = save ? null : game.resource(path);
            if (original != null && !original.dir) throw new IOException("ENOTDIR");
            Files.createDirectories(folder.toPath());
            return true;
        }
        if (op.equals("write") || op.equals("remove") || op.equals("rename")) {
            File f = saves.privateFile(path, false);
            if (f.equals(saves.dir) || f.isDirectory()) throw new IOException("EACCES");
            if (op.equals("write")) {
                if (value.length() > Saves.LIMIT * 2) throw new IOException("EFBIG");
                saves.write(f, Base64.decode(value, Base64.DEFAULT));
            } else if (op.equals("remove")) {
                if (!f.delete()) throw new IOException("ENOENT");
            } else {
                File target = saves.privateFile(game.resourcePath(value), false);
                if (target.equals(saves.dir) || target.isDirectory()) throw new IOException("EACCES");
                saves.ensureParent(target);
                Files.move(f.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
            return true;
        }
        File f = saves.existing(path);
        boolean local = f != null;
        GameTree.Entry entry = save || (local && !f.isDirectory()) ? null : game.resource(path);
        boolean exists = local ? f.exists() : entry != null;
        if (op.equals("exists")) return exists;
        if (!exists) throw new IOException("ENOENT");
        switch (op) {
            case "read":
                InputStream in = local ? new FileInputStream(f) : entry.open();
                return Base64.encodeToString(Paths.read(in, Saves.LIMIT), Base64.NO_WRAP);
            case "list":
                Map<String,String> names = new LinkedHashMap<>();
                if (entry != null && entry.dir) {
                    for (GameTree.Entry child : game.children(entry).values())
                        names.put(Paths.key(child.name),child.name);
                }
                if (path.isEmpty()) names.putIfAbsent("save","save");
                if (local) {
                    if (!f.isDirectory()) throw new IOException("ENOTDIR");
                    String[] children = f.list();
                    if (children == null) throw new IOException("EIO");
                    for (String name : children) names.put(Paths.key(name), name);
                } else if (!entry.dir) throw new IOException("ENOTDIR");
                return new JSONArray(names.values());
            case "stat":
                return new JSONObject().put("dir", local ? f.isDirectory() : entry.dir)
                    .put("size", local ? f.length() : entry.size)
                    .put("mtimeMs", local ? f.lastModified() : entry.modified);
            default: throw new IOException("EACCES");
        }
    }
}
