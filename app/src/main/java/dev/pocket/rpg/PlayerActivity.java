package dev.pocket.rpg;

import android.annotation.SuppressLint;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.view.*;
import android.webkit.*;
import android.widget.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.json.JSONObject;

public final class PlayerActivity extends Ui {
    private FrameLayout frame;
    private WebView web;
    private SharedPreferences prefs;
    private String id, title;
    private boolean desktop;
    private boolean menuOpen;
    private final ArrayDeque<String> messages = new ArrayDeque<>();
    private View pad, keys;
    private MouseControls mouse;
    private PadLayout layout;
    private final TextView[] buttons = new TextView[6];

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        frame = new FrameLayout(this);
        frame.setBackgroundColor(Color.BLACK);
        setContentView(frame);
        ProgressBar bar = new ProgressBar(this);
        frame.addView(bar, new FrameLayout.LayoutParams(dp(44), dp(44), Gravity.CENTER));
        try {
            JSONObject item = new JSONObject(getIntent().getStringExtra("game"));
            id = item.getString("id");
            title = item.getString("name");
            prefs = getSharedPreferences("controls-" + id, MODE_PRIVATE);
            layout = new PadLayout(prefs.getString("layout", ""));
            desktop = prefs.getBoolean("desktop", true);
            applyOrientation();
            new Thread(() -> {
                try {
                    GameTree game = new GameTree(getContentResolver(), Uri.parse(item.getString("tree")), item.getString("root"));
                    if (!item.getString("engine").equals(game.engine())) throw new Exception("게임 파일을 확인하세요.");
                    String runtime = new String(Paths.read(getAssets().open("runtime.js"), 1 << 20), StandardCharsets.UTF_8);
                    Saves saves = new Saves(getFilesDir(), id);
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        try { launch(game, saves, runtime); }
                        catch (Exception e) { failure(e); }
                    });
                } catch (Exception e) { runOnUiThread(() -> failure(e)); }
            }, "open-game").start();
        } catch (Exception e) { failure(e); }
    }

    private void failure(Exception e) {
        if (isFinishing() || isDestroyed()) return;
        new AlertDialog.Builder(this).setTitle("게임을 열 수 없습니다")
            .setMessage("폴더 접근 권한과 게임 파일을 확인한 뒤 다시 등록해 주세요.\n\n" + e.getMessage())
            .setPositiveButton("목록으로", (d, i) -> finish()).setOnCancelListener(d -> finish()).show();
    }

    @SuppressLint({"SetJavaScriptEnabled", "JavascriptInterface", "ClickableViewAccessibility"})
    private void launch(GameTree game, Saves saves, String runtime) {
        frame.removeAllViews();
        web = new WebView(this);
        web.setBackgroundColor(Color.BLACK);
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        web.setHorizontalScrollBarEnabled(false);
        web.setVerticalScrollBarEnabled(false);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setBlockNetworkLoads(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setCacheMode(WebSettings.LOAD_NO_CACHE);
        s.setSupportZoom(false);
        s.setTextZoom(100);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        if (desktop) {
            // MV otherwise selects the mobile M4A branch even for Ogg-only Windows exports.
            String ua = s.getUserAgentString().replaceFirst("\\([^)]*\\)", "(Windows NT 10.0; Win64; x64)");
            s.setUserAgentString(ua.replace(" Mobile", ""));
        }
        String host = "g-" + id + ".invalid";
        GameBridge bridge = new GameBridge(game, saves, desktop,
            prefs.getBoolean("desktopGraphics",false), () -> runOnUiThread(this::finish));
        web.addJavascriptInterface(bridge, "PocketHost");
        web.setWebViewClient(new GameClient(this, game, saves, host, runtime));
        web.setWebChromeClient(new WebChromeClient() {
            @Override public boolean onJsAlert(WebView view, String url, String message, JsResult result) {
                // Keep the original alert. Never record a game's dialogue.
                String hint = alertHint(message);
                if (hint != null) note(hint);
                return false;
            }
            @Override public boolean onConsoleMessage(ConsoleMessage msg) {
                if ("PocketRPG: Effekseer unavailable".equals(msg.message())) {
                    String warning = "효과 렌더러 초기화 실패로 일부 입자 효과가 표시되지 않습니다.";
                    note(warning);
                    toast(warning);
                    return true;
                }
                if (msg.messageLevel() == ConsoleMessage.MessageLevel.ERROR)
                    note(consoleError(msg, host));
                return true;
            }
        });
        frame.addView(web, -1, -1);
        web.requestFocus();
        android.util.DisplayMetrics metrics = getResources().getDisplayMetrics();
        int size = Math.min(56, Math.max(38, (int)(Math.min(metrics.widthPixels, metrics.heightPixels) /
            metrics.density / 7)));
        pad = new DirectionPad(dp(size));
        overlay(pad, size * 3, size * 3, Gravity.START | Gravity.BOTTOM);
        LinearLayout cluster = new LinearLayout(this);
        cluster.setOrientation(LinearLayout.VERTICAL);
        for (int r = 0; r < 2; r++) {
            LinearLayout row = new LinearLayout(this);
            for (int c = 0; c < 3; c++) button(row, r * 3 + c, size, size + r * 12);
            cluster.addView(row);
        }
        keys = cluster;
        overlay(cluster, size * 3, size * 2 + 12, Gravity.END | Gravity.BOTTOM);
        syncControls();
        TextView menu = action("☰", 0x99233147, INK, v -> menu());
        menu.setContentDescription("플레이 메뉴");
        menu.setTextSize(20);
        menu.setPadding(0,0,0,0);
        overlay(menu, 48, 48, Gravity.TOP | Gravity.END);
        mouse = new MouseControls(this,prefs,this::js);
        mouse.setNativeMenu(bridge::menuOpen);
        bridge.onMenuChanged(() -> runOnUiThread(() -> {
            if (web == null || isFinishing() || isDestroyed()) return;
            menuOpen = bridge.menuOpen();
            if (menuOpen) release();
            syncControls();
        }));
        overlay(mouse.bar,226,46,Gravity.TOP | Gravity.START);
        web.setOnTouchListener(mouse);
        web.loadUrl("https://" + host + "/index.html");
    }

    static String alertHint(String message) {
        if (message == null || !(message.startsWith("File corrupted！") ||
                message.startsWith("File corrupted!")) || !message.contains("reinstall the application")) return null;
        return "게임에서 파일 손상 경고를 표시했습니다. PC에서 같은 버전이 실행되는지 확인하고 복사한 폴더를 원본과 비교하세요.";
    }
    static String consoleError(ConsoleMessage msg, String host) {
        String text = String.valueOf(msg.message());
        String source = msg.sourceId() == null ? "" : msg.sourceId().split("[?#]",2)[0];
        String origin = "https://" + host;
        if (source.startsWith(origin + "/")) source = source.substring(origin.length());
        String lower = source.toLowerCase(Locale.ROOT);
        if (lower.startsWith("/js/plugins/") && lower.endsWith(".js") &&
                (text.contains("Unexpected token '<'") || text.contains("Unexpected token <"))) {
            text = "플러그인 파일에 HTML 페이지가 저장되었는지 확인하세요.\n" + text;
        }
        return text + "  " + source + " #" + msg.lineNumber();
    }

    synchronized void note(String s) {
        if (messages.size() >= 25) messages.removeFirst();
        messages.addLast(s.substring(0, Math.min(420, s.length())));
    }
    private synchronized String errors() {
        return messages.isEmpty() ? "기록된 오류가 없습니다." : String.join("\n\n", messages);
    }
    void renderFailed() {
        toast("WebView가 종료되었습니다. 게임을 다시 실행하세요.");
        dispose();
        finish();
    }

    private void overlay(View child, int width, int height, int gravity) {
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(dp(width), dp(height), gravity);
        p.setMargins(dp(10), dp(6), dp(10), dp(14));
        frame.addView(child, p);
    }
    private void syncControls() {
        for (int i = 0; i < buttons.length; i++) {
            int code = layout.get(i);
            String name = PadLayout.label(code);
            buttons[i].setText(name);
            buttons[i].setTextSize(name.length() > 1 ? 13 : 20);
            buttons[i].setContentDescription(PadLayout.name(code));
        }
        int visibility = prefs.getBoolean("pad", true) ? View.VISIBLE : View.GONE;
        float alpha = prefs.getBoolean("dim", false) ? 0.35f : 0.76f;
        for (View v : new View[]{pad, keys}) {
            v.setVisibility(menuOpen && v == pad ? View.GONE : visibility);
            v.setAlpha(alpha);
        }
    }
    private void applyOrientation() {
        setRequestedOrientation(prefs.getBoolean("rotate", false) ?
            ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR : ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
    }
    private void js(String code) { if (web != null) web.evaluateJavascript(code, null); }
    private void key(int code, boolean down, boolean cancelled) {
        js("window.pocketTouchKey && pocketTouchKey(" + code + "," + down + "," + cancelled + ")");
    }
    private TextView keycap(String name) {
        TextView t = label(name, name.length() > 1 ? 14 : 20, INK, true);
        t.setGravity(Gravity.CENTER);
        t.setBackground(shape(0xcc293c54, 16));
        return t;
    }
    @SuppressLint("ClickableViewAccessibility")
    private void button(LinearLayout row, int slot, int width, int height) {
        TextView t = buttons[slot] = keycap("");
        t.setOnTouchListener((v,e) -> {
            int code = layout.get(slot);
            int event = e.getActionMasked();
            if (event == MotionEvent.ACTION_DOWN) {
                key(code, true, false);
                t.setBackground(shape(0xff277d79, 16));
            } else if (event == MotionEvent.ACTION_UP || event == MotionEvent.ACTION_CANCEL) {
                key(code, false, event == MotionEvent.ACTION_CANCEL);
                t.setBackground(shape(0xcc293c54, 16));
            }
            return true;
        });
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(width - 4), dp(height - 4));
        p.setMargins(dp(2), dp(2), dp(2), dp(2));
        row.addView(t, p);
    }

    private final class DirectionPad extends FrameLayout {
        private final int[] codes = {37,38,39,40};
        private final int cell;
        private int mask;
        DirectionPad(int cell) {
            super(PlayerActivity.this);
            this.cell = cell;
            String[] names = {"◀", "▲", "▶", "▼"};
            int[] cols = {0,1,2,1}, rows = {1,0,1,2};
            for (int i=0; i<4; i++) {
                LayoutParams p = new LayoutParams(cell-dp(2), cell-dp(2));
                p.leftMargin = cols[i] * cell;
                p.topMargin = rows[i] * cell;
                addView(keycap(names[i]), p);
            }
        }
        void reset() { setMask(0, true); }
        private void setMask(int next, boolean cancelled) {
            for (int i=0; i<4; i++) {
                int bit = 1 << i;
                if (((next ^ mask) & bit) == 0) continue;
                boolean down = (next & bit) != 0;
                key(codes[i], down, cancelled);
                getChildAt(i).setBackground(shape(down ? 0xff277d79 : 0xcc293c54, 16));
            }
            mask = next;
        }
        @SuppressLint("ClickableViewAccessibility")
        @Override public boolean onTouchEvent(android.view.MotionEvent e) {
            int event = e.getActionMasked();
            int next = 0;
            if (event != MotionEvent.ACTION_CANCEL && event != MotionEvent.ACTION_UP) {
                float x = e.getX() / cell - 1.5f, y = e.getY() / cell - 1.5f;
                if (Math.abs(x) > .32f && Math.abs(x) >= Math.abs(y)*.55f) next |= x < 0 ? 1 : 4;
                if (Math.abs(y) > .32f && Math.abs(y) >= Math.abs(x)*.55f) next |= y < 0 ? 2 : 8;
            }
            setMask(next, event == MotionEvent.ACTION_CANCEL);
            return true;
        }
    }

    private void release() {
        if (mouse != null) mouse.cancel();
        if (pad != null) ((DirectionPad)pad).reset();
        for (TextView button : buttons) if (button != null) button.setBackground(shape(0xcc293c54, 16));
        js("window.pocketRelease && pocketRelease()");
    }

    private void configureKeys() {
        String[] positions = {"위 왼쪽", "위 가운데", "위 오른쪽", "아래 왼쪽", "아래 가운데", "아래 오른쪽"};
        String[] items = new String[positions.length];
        for (int i = 0; i < items.length; i++) items[i] = positions[i] + "     " + PadLayout.name(layout.get(i));
        new AlertDialog.Builder(this).setTitle("오른쪽 가상 키").setItems(items, (d, slot) -> {
            new AlertDialog.Builder(this).setTitle(positions[slot] + " 키 종류")
                .setItems(PadLayout.GROUPS, (groups,group) -> {
                    Integer[] choices = PadLayout.choices(group);
                    String[] names = new String[choices.length];
                    for (int i = 0; i < choices.length; i++) names[i] = PadLayout.name(choices[i]);
                    new AlertDialog.Builder(this).setTitle(positions[slot] + " 키 선택")
                        .setSingleChoiceItems(names, Arrays.asList(choices).indexOf(layout.get(slot)), (picker, index) -> {
                            layout.assign(slot, choices[index]);
                            saveLayout();
                            picker.dismiss();
                            configureKeys();
                        }).setNegativeButton("취소", null).show();
                }).setNegativeButton("취소", null).show();
        }).setNeutralButton("기본 배치", (d,i) -> {
            layout = new PadLayout("");
            saveLayout();
        }).setPositiveButton("완료", null).show();
    }

    private void saveLayout() {
        prefs.edit().putString("layout", layout.encode()).putBoolean("pad", true).apply();
        syncControls();
    }
    @Override public void onBackPressed() { if (web == null) finish(); else menu(); }
    private void menu() {
        release();
        String[] options = {
            prefs.getBoolean("pad",true) ? "가상 키 숨기기" : "가상 키 표시",
            prefs.getBoolean("dim",false) ? "키 선명하게" : "키 투명하게",
            "오류 기록 보기", desktop ? "웹 모드로 다시 실행" : "윈도우 호환 모드로 다시 실행",
            "다시 시작", "게임 목록으로", prefs.getBoolean("rotate",false) ? "가로 화면 고정" : "자동 회전 허용",
            "가상 키 배치 변경",
            mouse.active() ? "마우스 모드 끄기" : "마우스 모드 켜기",
            prefs.getBoolean("desktopGraphics",false) ? "모바일 그래픽으로 다시 실행" : "PC 그래픽으로 다시 실행"
        };
        if (!desktop) options = Arrays.copyOf(options, options.length - 1);
        new AlertDialog.Builder(this).setTitle(title).setItems(options, (d,i) -> {
            if (i < 2) {
                String k = i == 0 ? "pad" : "dim";
                prefs.edit().putBoolean(k, !prefs.getBoolean(k,i==0)).apply();
                syncControls();
            } else if (i == 8) {
                mouse.enable(!mouse.active());
            } else if (i == 7) {
                configureKeys();
            } else if (i == 6) {
                prefs.edit().putBoolean("rotate", !prefs.getBoolean("rotate",false)).apply();
                applyOrientation();
            } else if (i == 2) {
                new AlertDialog.Builder(this).setTitle("최근 오류").setMessage(errors()).setPositiveButton("닫기", null).show();
            } else {
                String msg = "저장하지 않은 진행 상황은 사라집니다.";
                if (i == 3) msg += "\n웹 모드의 저장 공간은 윈도우 세이브와 별개이며 ZIP 내보내기에서 제외됩니다.";
                if (i == 9) msg += "\n모바일은 Pixi의 WebGL 1을 우선하고, PC는 게임의 원래 그래픽 설정을 사용합니다. 기기와 엔진 버전에 따라 적용 여부가 달라집니다.";
                new AlertDialog.Builder(this).setMessage(msg).setNegativeButton("취소",null)
                    .setPositiveButton("계속", (dialog,k) -> {
                        if (i == 5) finish();
                        else {
                            if (i == 3) prefs.edit().putBoolean("desktop",!desktop).apply();
                            if (i == 9) prefs.edit().putBoolean("desktopGraphics", !prefs.getBoolean("desktopGraphics",false)).apply();
                            recreate();
                        }
                    }).show();
            }
        }).setNegativeButton("계속 플레이", null).show();
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused) getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN
            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        else release();
    }
    @Override protected void onPause() {
        release();
        if (web != null) {
            js("if(window.WebAudio && WebAudio._context) WebAudio._context.suspend()");
            web.onPause();
        }
        super.onPause();
    }
    @Override protected void onResume() {
        super.onResume();
        if (web != null) {
            web.onResume();
            js("if(window.WebAudio && WebAudio._context) WebAudio._context.resume()");
        }
    }
    private void dispose() {
        if (web == null) return;
        frame.removeView(web);
        web.destroy();
        web = null;
    }
    @Override protected void onDestroy() { dispose(); super.onDestroy(); }
}
