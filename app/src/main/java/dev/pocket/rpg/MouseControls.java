package dev.pocket.rpg;

import android.annotation.SuppressLint;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.function.Consumer;
import java.util.function.BooleanSupplier;

/** Optional touch-to-mouse conversion for plugins that listen to desktop events. */
final class MouseControls implements View.OnTouchListener {
    private static final String[] LABELS = {"왼쪽 ▾", "가운데 ▾", "오른쪽 ▾", "이동만 ▾"};
    private static final String[] OPTIONS = {"왼쪽 클릭", "가운데 클릭", "오른쪽 클릭", "클릭 없이 이동"};
    final LinearLayout bar;
    private final Consumer<String> send;
    private final SharedPreferences prefs;
    private final TextView mode;
    private int button;
    private int pointer = -1;
    private BooleanSupplier menuOpen = () -> false;
    private boolean nativeGesture;
    void setNativeMenu(BooleanSupplier menuOpen) { this.menuOpen = menuOpen; }

    MouseControls(Ui owner, SharedPreferences prefs, Consumer<String> send) {
        bar = new LinearLayout(owner);
        this.prefs = prefs;
        this.send = send;
        bar.setOrientation(LinearLayout.HORIZONTAL);
        mode = tool(owner,"","마우스 버튼 선택",82,v -> {
            cancel();
            new AlertDialog.Builder(owner).setTitle("화면을 터치했을 때")
                .setSingleChoiceItems(OPTIONS,
                    button,(dialog,index)->{
                        choose(index);
                        dialog.dismiss();
                    }).setNegativeButton("닫기",null).show();
        });
        tool(owner,"휠↑","휠 위로",48,v->wheel(-1));
        tool(owner,"휠↓","휠 아래로",48,v->wheel(1));
        tool(owner,"×","마우스 모드 끄기",48,v->enable(false)).setTextSize(22);
        showButton(0);
        bar.setVisibility(prefs.getBoolean("mouse",false) ? View.VISIBLE : View.GONE);
    }

    private TextView tool(Ui owner,String label,String description,int width,View.OnClickListener click) {
        TextView t = owner.action(label,0xcf233147,Ui.INK,click);
        t.setContentDescription(description);
        t.setTextSize(14);
        t.setPadding(0,0,0,0);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(owner.dp(width-2),owner.dp(46));
        p.setMargins(owner.dp(1),0,owner.dp(1),0);
        bar.addView(t,p);
        return t;
    }

    boolean active() { return bar.getVisibility()==View.VISIBLE; }
    void enable(boolean enabled) {
        cancel();
        showButton(0);
        bar.setVisibility(enabled ? View.VISIBLE : View.GONE);
        prefs.edit().putBoolean("mouse",enabled).apply();
    }
    private void choose(int index) {
        cancel();
        showButton(index);
    }
    private void showButton(int index) {
        button = index;
        mode.setText(LABELS[index]);
        mode.setContentDescription("마우스 버튼 선택 · "+OPTIONS[index]);
    }
    private void wheel(int direction) {
        send.accept("window.pocketMouse && pocketMouse('wheel',"+direction+")");
    }
    void cancel() {
        if (pointer==-1) return;
        pointer = -1;
        send.accept("window.pocketMouse && pocketMouse('cancel')");
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override public boolean onTouch(View view,MotionEvent event) {
        if (!active() || event.isFromSource(InputDevice.SOURCE_MOUSE)) return false;
        int action = event.getActionMasked();
        // Keep a whole tap native even when it closes the menu on pointerdown.
        if (action==MotionEvent.ACTION_DOWN) {
            nativeGesture = button==0 && menuOpen.getAsBoolean();
            if (nativeGesture) cancel();
        }
        if (nativeGesture) return false;
        if (action==MotionEvent.ACTION_CANCEL || view.getWidth()==0 || view.getHeight()==0) {
            cancel();
            return true;
        }
        if (action==MotionEvent.ACTION_DOWN) {
            cancel();
            pointer = event.getPointerId(0);
        }
        if (pointer==-1) return true;
        int index = event.findPointerIndex(pointer);
        if (index<0) return true;
        String kind;
        if (action==MotionEvent.ACTION_DOWN) kind = "down";
        else if (action==MotionEvent.ACTION_MOVE) kind = "move";
        else if (action==MotionEvent.ACTION_UP || (action==MotionEvent.ACTION_POINTER_UP &&
                event.getActionIndex()==index)) {
            kind = "up";
            pointer = -1;
        } else return true;
        float x = event.getX(index)/view.getWidth();
        float y = event.getY(index)/view.getHeight();
        send.accept("window.pocketMouse && pocketMouse('"+kind+"',"+x+","+y+","+button+")");
        return true;
    }
}
