package dev.pocket.rpg;

import java.io.*;
import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

final class Paths {
    static String key(String name) {
        return Normalizer.normalize(name, Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
    }

    static String clean(String path) throws IOException {
        if (path == null || path.length() > 4096) throw new IOException("EINVAL");
        StringBuilder result = new StringBuilder();
        for (String s : path.replace('\\', '/').split("/")) {
            if (s.isEmpty() || s.equals(".")) continue;
            if (s.equals("..") || s.indexOf('\0') >= 0 || s.contains(":")) throw new IOException("EACCES");
            if (result.length() > 0) result.append('/');
            result.append(s);
        }
        return result.toString();
    }

    static boolean component(String name) {
        return name != null && !name.isEmpty() && !name.equals(".") && !name.equals("..")
            && !name.contains("/") && !name.contains("\\") && !name.contains(":") && !name.contains("\0");
    }

    static boolean engine(String source, String name) {
        return Pattern.compile("\\bRPGMAKER_NAME\\s*=\\s*['\"]" + name + "['\"]").matcher(source).find();
    }

    static byte[] read(InputStream in, int max) throws IOException {
        try (InputStream source = in; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] block = new byte[16384];
            int size;
            while ((size = source.read(block)) != -1) {
                if (size > max - out.size()) throw new IOException("EFBIG");
                out.write(block, 0, size);
            }
            return out.toByteArray();
        }
    }

    // End is inclusive, as required by HTTP byte ranges.
    static long[] range(String header, long length) {
        if (header == null || !header.startsWith("bytes=") || length < 0) return null;
        String[] values = header.substring(6).split("-", -1);
        if (values.length != 2 || length == 0) return new long[0];
        try {
            long start = values[0].isEmpty() ? Math.max(0, length - Long.parseLong(values[1])) : Long.parseLong(values[0]);
            long end = values[1].isEmpty() || values[0].isEmpty() ? length - 1 : Math.min(length - 1, Long.parseLong(values[1]));
            if (start >= 0 && start <= end) return new long[]{start, end};
        } catch (NumberFormatException ignored) {}
        return new long[0];
    }

    static InputStream slice(InputStream in, long offset, long count) throws IOException {
        try {
            while (offset > 0) {
                long skipped = in.skip(offset);
                if (skipped <= 0) {
                    if (in.read() == -1) throw new EOFException();
                    skipped = 1;
                }
                offset -= skipped;
            }
        } catch (IOException e) { in.close(); throw e; }
        return new FilterInputStream(in) {
            long left = count;
            @Override public int read() throws IOException {
                if (left == 0) return -1;
                left--;
                return super.read();
            }
            @Override public int read(byte[] b, int off, int len) throws IOException {
                if (left == 0) return -1;
                int n = super.read(b, off, (int)Math.min(len, left));
                if (n > 0) left -= n;
                return n;
            }
            @Override public int available() throws IOException {return (int)Math.min(left, super.available());}
        };
    }
}
