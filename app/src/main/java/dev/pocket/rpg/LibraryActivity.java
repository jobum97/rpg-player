package dev.pocket.rpg;

import android.app.AlertDialog;
import android.content.*;
import android.net.Uri;
import android.os.Bundle;
import android.view.*;
import android.widget.*;
import org.json.JSONObject;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

public final class LibraryActivity extends Ui {
    private static final int PICK = 10, EXPORT = 11, RESTORE = 12, UNDO = 13, IMPORT_SOURCE = 14;
    private final ExecutorService jobs = Executors.newSingleThreadExecutor();
    private SharedPreferences library;
    private String selected;
    private boolean busy;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (state != null) selected = state.getString("selected");
        library = getSharedPreferences("library", MODE_PRIVATE);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        out.putString("selected", selected);
        super.onSaveInstanceState(out);
    }
    @Override protected void onResume() { super.onResume(); draw(); }
    @Override protected void onDestroy() { jobs.shutdown(); super.onDestroy(); }

    private void add(LinearLayout parent, View child, int margin) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = dp(margin);
        parent.addView(child, p);
    }

    private void draw() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG);
        scroll.setFitsSystemWindows(true);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(22), dp(26), dp(22), dp(36));
        scroll.addView(content);
        add(content, label("◆   P O C K E T   R P G", 14, MINT, true), 0);
        add(content, label("내 게임", 32, INK, true), 20);
        ArrayList<JSONObject> games = new ArrayList<>();
        for (Object value : library.getAll().values()) {
            try { games.add(new JSONObject(value.toString())); } catch (Exception ignored) {}
        }
        games.sort((a,b) -> Long.compare(b.optLong("time"), a.optLong("time")));
        add(content, label("RPG Maker MV · MZ    /    " + games.size() + "개", 14, DIM, false), 5);
        TextView pick = action(busy ? "파일 확인 중…" : "＋   게임 폴더 추가", MINT, BG, v -> {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
            startActivityForResult(intent, PICK);
        });
        pick.setEnabled(!busy);
        add(content, pick, 22);
        if (busy) {
            ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            bar.setIndeterminate(true);
            add(content, bar, 12);
        }
        if (games.isEmpty()) {
            LinearLayout info = new LinearLayout(this);
            info.setOrientation(LinearLayout.VERTICAL);
            info.setBackground(shape(PANEL, 20));
            info.setPadding(dp(20), dp(20), dp(20), dp(22));
            add(info, label("처음 시작하기", 19, INK, true), 0);
            TextView help = label("1   휴대폰에 게임 압축을 풀어 주세요.\n\n2   index.html 또는 www가 있는 게임 폴더를 선택하세요.\n\n3   게임을 눌러 실행하세요. 플레이 중 ☰에서 조작과 화면을 설정할 수 있어요.", 15, DIM, false);
            help.setLineSpacing(dp(4), 1);
            add(info, help, 18);
            add(content, info, 26);
        }
        for (JSONObject g : games) {
            LinearLayout card = new LinearLayout(this);
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setBackground(shape(PANEL, 18));
            card.setPadding(dp(14), dp(15), dp(6), dp(15));
            String engine = g.optString("engine");
            TextView badge = label(engine, 16, BG, true);
            badge.setBackground(shape(engine.equals("MV") ? MINT : LILAC, 14));
            badge.setGravity(Gravity.CENTER);
            card.addView(badge, dp(48), dp(48));
            LinearLayout details = new LinearLayout(this);
            details.setOrientation(LinearLayout.VERTICAL);
            details.setPadding(dp(14), 0, 0, 0);
            TextView title = label(g.optString("name"), 17, INK, true);
            title.setMaxLines(2);
            title.setEllipsize(android.text.TextUtils.TruncateAt.END);
            add(details, title, 0);
            add(details, label("▶   플레이", 13, DIM, false), 6);
            card.addView(details, new LinearLayout.LayoutParams(0,-2,1));
            TextView more = action("⋮", PANEL, INK, v -> { if (!busy) options(g); });
            more.setTextSize(24);
            more.setContentDescription("게임 관리");
            card.addView(more, dp(50), dp(52));
            card.setOnClickListener(v -> { if (!busy) play(g); });
            card.setFocusable(true);
            add(content, card, 16);
        }
        add(content, label("신뢰할 수 있는 게임만 여세요. 원본 폴더는 읽기 전용이며 세이브는 앱 안에 보관됩니다.", 13, DIM, false), 22);
        setContentView(scroll);
    }

    private void play(JSONObject game) {
        try {
            game.put("time", System.currentTimeMillis());
            library.edit().putString(game.getString("id"), game.toString()).apply();
            startActivity(new Intent(this, PlayerActivity.class).putExtra("game", game.toString()));
        } catch (Exception e) { toast(e.getMessage()); }
    }

    private void options(JSONObject game) {
        String id = game.optString("id");
        String name = game.optString("name");
        ArrayList<String> items = new ArrayList<>(Arrays.asList("세이브 ZIP 내보내기", "세이브 ZIP 복원",
            "원본 폴더에서 세이브 가져오기", "목록에서 제거"));
        try {
            if (new Saves(getFilesDir(), id).canUndo()) items.add("이전 세이브와 교체");
        } catch (IOException e) { toast(e.getMessage()); return; }
        new AlertDialog.Builder(this).setTitle(name).setItems(items.toArray(new String[0]), (d, index) -> {
            selected = id;
            if (index == 0) {
                Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/zip");
                i.addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE, "Pocket-" + id.substring(0,8) + ".zip");
                startActivityForResult(i, EXPORT);
            } else if (index == 1) {
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("application/zip");
                startActivityForResult(i.addCategory(Intent.CATEGORY_OPENABLE), RESTORE);
            } else if (index == 2) {
                confirm(game, IMPORT_SOURCE, null);
            } else if (index == 4) {
                confirm(game, UNDO, null);
            } else {
                new AlertDialog.Builder(this).setMessage("목록에서 제거할까요? 같은 폴더를 다시 추가하면 앱에 보관된 세이브를 사용할 수 있습니다.")
                    .setNegativeButton("취소", null).setPositiveButton("제거", (x,y) -> {
                        library.edit().remove(id).apply();
                        release(Uri.parse(game.optString("tree")));
                        draw();
                    }).show();
            }
        }).show();
    }

    private void confirm(JSONObject game, int code, Uri uri) {
        String message;
        if (code == UNDO) {
            message = "현재 세이브와 직전에 보관한 세이브 전체를 맞바꿉니다. 다시 교체할 수 있습니다.";
        } else {
            message = code == IMPORT_SOURCE
                ? "등록한 게임 폴더의 PC 세이브로 앱의 현재 세이브 전체를 교체합니다. 원본 파일은 그대로 유지됩니다."
                : "이 게임의 신뢰할 수 있는 백업인지 확인하세요. ZIP의 save 폴더로 현재 세이브 전체를 교체합니다.";
            message += "\n\n직전 세이브 한 벌만 보관합니다. 웹 모드에는 적용되지 않습니다.";
        }
        new AlertDialog.Builder(this).setTitle(game.optString("name")).setMessage(message)
            .setNegativeButton("취소", null).setPositiveButton("교체", (d,i) ->
                process(code, uri, game.optString("id"))).show();
    }

    private void release(Uri tree) {
        for (Object value : library.getAll().values()) {
            try { if (new JSONObject(value.toString()).optString("tree").equals(tree.toString())) return; }
            catch (Exception ignored) {}
        }
        try { getContentResolver().releasePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION); }
        catch (SecurityException ignored) {}
    }

    private void register(Uri tree) throws Exception {
        ContentResolver cr = getContentResolver();
        cr.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        GameTree game = new GameTree(cr, tree, null);
        String name = game.root.name;
        String engine = game.engine();
        if (engine == null) {
            GameTree.Entry www = game.find("www");
            if (www != null && www.dir) {
                game = new GameTree(cr, tree, www.id);
                engine = game.engine();
            }
        }
        if (engine == null) throw new IOException("MV·MZ 실행 파일을 확인할 수 없습니다. index.html, js, data가 있는 게임 폴더를 선택하세요.");
        String id = UUID.nameUUIDFromBytes((tree.getAuthority() + "/" + game.root.id).getBytes(StandardCharsets.UTF_8)).toString();
        new Saves(getFilesDir(), id).seed(game);
        try {
            String title = new JSONObject(game.find("data/System.json").text(8 << 20)).optString("gameTitle").trim();
            if (!title.isEmpty()) name = title;
        } catch (Exception ignored) {}
        JSONObject item = new JSONObject().put("tree", tree.toString()).put("root", game.root.id).put("id", id)
            .put("name", name).put("engine", engine).put("time", System.currentTimeMillis());
        String old = library.getString(id, null);
        library.edit().putString(id, item.toString()).apply();
        if (old != null) release(Uri.parse(new JSONObject(old).getString("tree")));
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (result != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (code == RESTORE) {
            try { confirm(new JSONObject(library.getString(selected, "")), code, uri); }
            catch (Exception e) { toast("게임을 다시 선택하세요."); }
        } else if (code == PICK || code == EXPORT) process(code, uri, selected);
    }

    private void process(int code, Uri uri, String id) {
        if (busy) return;
        busy = true;
        draw();
        jobs.execute(() -> {
            String message;
            try {
                if (code == PICK) {
                    register(uri);
                    message = "게임을 추가했습니다.";
                } else if (code == EXPORT) {
                    new Saves(getFilesDir(), id).export(getContentResolver().openOutputStream(uri, "wt"));
                    message = "세이브를 내보냈습니다.";
                } else {
                    JSONObject game = new JSONObject(library.getString(id, ""));
                    Saves saves = new Saves(getFilesDir(), id);
                    if (code == UNDO) saves.undoRestore();
                    else if (code == IMPORT_SOURCE) {
                        GameTree source = new GameTree(getContentResolver(), Uri.parse(game.getString("tree")),
                            game.getString("root"));
                        saves.importSource(source,game.getString("engine"));
                    } else saves.restore(getContentResolver().openInputStream(uri), game.getString("engine"));
                    message = "세이브를 교체했습니다.";
                }
            } catch (Exception e) {
                if (code == PICK) release(uri);
                message = "처리할 수 없습니다. " + e.getMessage();
            }
            final String status = message;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                busy = false;
                draw();
                toast(status);
            });
        });
    }
}
