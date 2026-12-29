package dev.pocket.rpg;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;

/** Six configurable virtual keys, in reading order. */
final class PadLayout {
    private static final int[] DEFAULTS = {33, 34, 16, 88, 90, 13};
    private static final Map<Integer,String> LABELS = new LinkedHashMap<>();
    static {
        LABELS.put(33, "Pg↑");
        LABELS.put(34, "Pg↓");
        LABELS.put(16, "⇧");
        LABELS.put(13, "⏎");
        LABELS.put(17, "Ctrl");
        LABELS.put(18, "Alt");
        LABELS.put(27, "Esc");
        LABELS.put(32, "␣");
        LABELS.put(9, "Tab");
        LABELS.put(8, "⌫");
        LABELS.put(35, "End");
        LABELS.put(36, "Home");
        LABELS.put(44, "PrtSc");
        LABELS.put(45, "Ins");
        LABELS.put(46, "Del");
        for (int i = 'A'; i <= 'Z'; i++) LABELS.put(i, String.valueOf((char)i));
        for (int i = '0'; i <= '9'; i++) LABELS.put(i, String.valueOf((char)i));
        for (int i = 1; i <= 12; i++) LABELS.put(111+i,"F"+i);
        for (int i = 0; i <= 9; i++) LABELS.put(96+i,"N"+i);
        LABELS.put(106,"N*");
        LABELS.put(107,"N+");
        LABELS.put(109,"N-");
        LABELS.put(110,"N.");
        LABELS.put(111,"N/");
        LABELS.put(144,"Num");
        String marks = ";=,-./`[\\]'";
        int[] codes = {186,187,188,189,190,191,192,219,220,221,222};
        for (int i=0;i<codes.length;i++) LABELS.put(codes[i],marks.substring(i,i+1));
    }
    private final int[] codes = DEFAULTS.clone();
    PadLayout(String saved) {
        String[] values = saved.split(",", -1);
        if (values.length != codes.length) return;
        int[] parsed = new int[codes.length];
        try {
            for (int i = 0; i < codes.length; i++) {
                parsed[i] = Integer.parseInt(values[i]);
                if (!LABELS.containsKey(parsed[i])) return;
                for (int j = 0; j < i; j++) if (parsed[i] == parsed[j]) return;
            }
        } catch (NumberFormatException badValue) {
            return;
        }
        System.arraycopy(parsed, 0, codes, 0, codes.length);
    }
    static Integer[] choices() { return LABELS.keySet().toArray(new Integer[0]); }
    static final String[] GROUPS = {"기본 키", "알파벳", "숫자", "기능키", "숫자패드", "기호"};
    static int group(int key) {
        if (key >= 186) return 5;
        if (key >= 112 && key <= 123) return 3;
        if (key >= 96) return 4;
        if (key >= 65) return 1;
        if (key >= 48) return 2;
        return 0;
    }
    static Integer[] choices(int group) {
        ArrayList<Integer> items = new ArrayList<>();
        for (int key : LABELS.keySet()) if (group(key)==group) items.add(key);
        return items.toArray(new Integer[0]);
    }
    static String label(int code) { return LABELS.get(code); }
    static String name(int code) {
        if (code>=96 && code<=111) return "숫자패드 "+label(code).substring(1);
        switch (code) {
            case 8: return "Backspace";
            case 13: return "Enter";
            case 16: return "Shift";
            case 32: return "Space";
            case 44: return "Print Screen";
            case 45: return "Insert";
            case 46: return "Delete";
            case 144: return "Num Lock";
            default: return label(code);
        }
    }
    int get(int slot) { return codes[slot]; }
    void assign(int slot, int code) {
        if (!LABELS.containsKey(code)) throw new IllegalArgumentException();
        for (int i = 0; i < codes.length; i++) if (codes[i] == code) codes[i] = codes[slot];
        codes[slot] = code;
    }
    String encode() {
        StringBuilder saved = new StringBuilder();
        for (int code : codes) {
            if (saved.length() > 0) saved.append(',');
            saved.append(code);
        }
        return saved.toString();
    }
}
