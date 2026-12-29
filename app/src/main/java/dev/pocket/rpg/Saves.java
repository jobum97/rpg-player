package dev.pocket.rpg;

import java.io.*;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import java.util.zip.ZipFile;
import java.util.zip.CRC32;

final class Saves {
    static final int LIMIT = 32 << 20;
    final File dir;
    private final File data, previous, pending;
    private static final int MAX_DEPTH = 32;
    private static final long ARCHIVE_LIMIT = 512L << 20;
    Saves(File base, String id) throws IOException {
        if (!id.matches("[a-f0-9-]{36}")) throw new IOException("EINVAL");
        dir = new File(base, id);
        data = new File(base, id + ".data");
        previous = new File(base, id + ".previous");
        pending = new File(base, id + ".pending");
        recover();
    }

    // Copy once, publish only after all source files have been read successfully.
    void seed(GameTree game) throws IOException {
        if (dir.isDirectory()) return;
        copySource(game, null);
    }

    void importSource(GameTree game, String engine) throws IOException {
        if (engine == null || !engine.equals(game.engine()))
            throw new IOException("등록한 게임의 엔진과 폴더를 확인하세요.");
        copySource(game, engine);
    }

    private void copySource(GameTree game, String engine) throws IOException {
        GameTree.Entry save = game.saveSource();
        boolean replace = engine != null;
        File staging = Files.createTempDirectory(dir.getParentFile().toPath(), "seed-").toFile();
        try {
            ImportLimits limits = replace ? new ImportLimits(engine) : null;
            if (save != null && save.dir) copyFolder(game, save, staging, 0, limits);
            if (replace) {
                limits.requireSave();
                install(staging);
            } else Files.move(staging.toPath(), dir.toPath());
        } finally {
            if (staging.exists()) discardStaging(staging);
        }
    }

    private static final class ImportLimits {
        final String engine;
        long left = ARCHIVE_LIMIT;
        int count;
        boolean recognized;
        ImportLimits(String engine) { this.engine = engine; }
        long copy(String name, InputStream in, OutputStream out, CRC32 crc) throws IOException {
            long size = copyLimited(in, out, Math.min(left, LIMIT), crc);
            left -= size;
            String extension = "MV".equals(engine) ? ".rpgsave" : ".rmmzsave";
            String leaf = Paths.key(name.substring(name.lastIndexOf('/') + 1));
            if (size > 0 && leaf.endsWith(extension) && !leaf.equals("global" + extension)
                    && !leaf.equals("config" + extension)) recognized = true;
            return size;
        }
        void requireSave() throws IOException {
            if (!recognized) throw new IOException(engine + " 진행 세이브가 없습니다. 설정과 목록 파일만으로는 교체할 수 없습니다.");
        }
    }

    private void copyFolder(GameTree game, GameTree.Entry folder, File target, int depth,
                            ImportLimits limits) throws IOException {
        if (depth >= MAX_DEPTH) throw new IOException("세이브 폴더가 너무 깊습니다.");
        for (GameTree.Entry entry : game.children(folder).values()) {
            if (!Paths.component(entry.name)) continue;
            if (limits != null && ++limits.count > 4096) throw new IOException("세이브 항목이 너무 많습니다.");
            File file = new File(target, entry.name);
            if (entry.dir) {
                Files.createDirectory(file.toPath());
                copyFolder(game, entry, file, depth + 1, limits);
            } else try (InputStream in = entry.open()) {
                if (limits == null) Files.copy(in, file.toPath());
                else try (OutputStream out = new FileOutputStream(file)) {
                    long size = limits.copy(entry.name, in, out, null);
                    if (entry.size >= 0 && size != entry.size)
                        throw new IOException("원본 세이브의 크기가 달라졌습니다.");
                }
            }
        }
    }

    private static void discardStaging(File temp) {
        File[] children = temp.listFiles();
        if (children != null) for (File child : children) {
            if (Files.isSymbolicLink(child.toPath())) child.delete();
            else discardStaging(child);
        }
        temp.delete();
    }

    // A process death can interrupt a swap. Never seed or play against an
    // empty folder in that window. Finish the swap or put the old saves back.
    private void recover() throws IOException {
        if (!pending.isDirectory()) return;
        if (!dir.exists()) {
            Files.move(pending.toPath(), dir.toPath(), StandardCopyOption.ATOMIC_MOVE);
        } else {
            if (previous.exists()) discardStaging(previous);
            Files.move(pending.toPath(), previous.toPath(), StandardCopyOption.ATOMIC_MOVE);
        }
    }

    boolean canUndo() { return previous.isDirectory(); }

    void undoRestore() throws IOException {
        if (!canUndo()) throw new IOException("이전 세이브가 없습니다.");
        install(previous);
    }

    private void install(File staged) throws IOException {
        if (!dir.isDirectory()) throw new IOException("세이브 폴더가 없습니다.");
        Files.move(dir.toPath(), pending.toPath(), StandardCopyOption.ATOMIC_MOVE);
        try {
            Files.move(staged.toPath(), dir.toPath(), StandardCopyOption.ATOMIC_MOVE);
        } finally { recover(); }
    }

    void restore(InputStream stream, String engine) throws IOException {
        if (stream == null) throw new IOException("ZIP 파일을 열 수 없습니다.");
        File base = dir.getParentFile();
        File archive;
        try (InputStream in = stream) {
            archive = File.createTempFile("import-", ".zip", base);
            try (OutputStream out = new FileOutputStream(archive)) {
                copyLimited(in, out, ARCHIVE_LIMIT, null);
            } catch (IOException e) { archive.delete(); throw e; }
        }
        File staged = null;
        try {
            staged = Files.createTempDirectory(base.toPath(), "restore-").toFile();
            // Require a complete central directory, then verify each file
            // against the actual bytes before touching the live directory.
            try (ZipFile zip = new ZipFile(archive)) {
                unpack(zip, staged, engine);
            }
            install(staged);
        } finally {
            archive.delete();
            if (staged != null && staged.exists()) discardStaging(staged);
        }
    }

    private static long copyLimited(InputStream in, OutputStream out, long limit, CRC32 crc) throws IOException {
        byte[] block = new byte[32768];
        long size = 0;
        for (int n; (n = in.read(block)) != -1;) {
            size += n;
            if (size > limit) throw new IOException("세이브 또는 ZIP의 허용 크기를 넘었습니다.");
            if (crc != null) crc.update(block, 0, n);
            out.write(block, 0, n);
        }
        return size;
    }

    private static void unpack(ZipFile zip, File staged, String engine) throws IOException {
        if (zip.size() > 4096) throw new IOException("ZIP 항목이 너무 많습니다.");
        ImportLimits limits = new ImportLimits(engine);
        Enumeration<? extends ZipEntry> entries = zip.entries();
        while (entries.hasMoreElements()) {
            ZipEntry entry = entries.nextElement();
            String raw = entry.getName().replace('\\','/');
            boolean directory = raw.endsWith("/");
            String path = Paths.clean(raw);
            if (!raw.equals(path + (directory ? "/" : "")) || !isSave(path))
                throw new IOException("ZIP에는 save 폴더만 포함해야 합니다.");
            if (directory && entry.getSize() != 0) throw new IOException("잘못된 ZIP 폴더입니다.");
            if (path.length() == 4 && directory) continue;
            if (path.length() <= 5) throw new IOException("잘못된 세이브 경로입니다.");
            File file = resolve(staged, path.substring(5));
            if (directory) {
                Files.createDirectories(file.toPath());
                continue;
            }
            Files.createDirectories(file.getParentFile().toPath());
            if (!file.createNewFile()) throw new IOException("ZIP에 중복 경로가 있습니다.");
            CRC32 crc = new CRC32();
            try (InputStream in = zip.getInputStream(entry); OutputStream out = new FileOutputStream(file)) {
                long size = limits.copy(path, in, out, crc);
                if (entry.getSize() != size || entry.getCrc() != crc.getValue())
                    throw new IOException("손상된 ZIP 파일입니다.");
            }
        }
        limits.requireSave();
    }

    static boolean isSave(String path) {
        String key = Paths.key(path);
        return key.equals("save") || key.startsWith("save/");
    }

    File file(String path) throws IOException {
        String p = Paths.clean(path);
        if (!isSave(p)) throw new IOException("EACCES");
        return p.length() == 4 ? dir : resolve(dir, p.substring(5));
    }

    // Plugins also keep settings and screenshots beside the game. Shadow only
    // data files, never the launcher, JS or other executable content.
    File privateFile(String path, boolean directory) throws IOException {
        String p = Paths.clean(path);
        if (isSave(p)) return file(p);
        if (p.isEmpty() || (!directory && !Paths.key(p).matches(
                ".+\\.(json(?:\\.unfinished)?|txt|log|ini|csv|dat|sav|rpgsave|rmmzsave|png|jpg|jpeg|webp|bak|tmp)"))) {
            throw new IOException("EACCES");
        }
        return resolve(data, p);
    }

    File existing(String path) throws IOException {
        if (isSave(path)) return file(path);
        if (!data.exists()) return null;
        File local = path.isEmpty() ? data : resolve(data, Paths.clean(path));
        return local.exists() ? local : null;
    }

    private static File resolve(File base, String path) throws IOException {
        String[] parts = path.split("/");
        if (parts.length >= MAX_DEPTH) throw new IOException("EINVAL");
        File current = base;
        for (String part : parts) {
            if (!Paths.component(part)) throw new IOException("EACCES");
            File child = new File(current, part);
            // Keep the first spelling even on a case-insensitive filesystem:
            // an atomic replacement should not rename the entry in a backup.
            if (current.isDirectory()) {
                String[] names = current.list();
                if (names == null) throw new IOException("EIO");
                String wanted = Paths.key(part);
                for (String name : names) if (Paths.key(name).equals(wanted)) {
                    child = new File(current, name);
                    break;
                }
            }
            if (Files.isSymbolicLink(child.toPath())) throw new IOException("EACCES");
            current = child;
        }
        return current;
    }

    void ensureParent(File target) throws IOException {
        File parent = target.getParentFile();
        if (parent == null || (!parent.getCanonicalFile().toPath().startsWith(dir.getCanonicalFile().toPath()) &&
            !parent.getCanonicalFile().toPath().startsWith(data.getCanonicalFile().toPath())))
            throw new IOException("EACCES");
        Files.createDirectories(parent.toPath());
    }

    void write(File target, byte[] bytes) throws IOException {
        if (bytes.length > LIMIT) throw new IOException("EFBIG");
        ensureParent(target);
        File temp = File.createTempFile("tmp", ".part", dir.getParentFile());
        try {
            try (FileOutputStream out = new FileOutputStream(temp)) {
                out.write(bytes);
                out.getFD().sync();
            }
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally { temp.delete(); }
    }

    void export(OutputStream stream) throws IOException {
        if (stream == null) throw new IOException("ZIP 파일을 만들 수 없습니다.");
        try (ZipOutputStream zip = new ZipOutputStream(stream)) {
            exportFolder(zip, dir, "save/");
        }
    }

    private void exportFolder(ZipOutputStream zip, File folder, String prefix) throws IOException {
        File[] files = folder.listFiles();
        if (files == null) throw new IOException("세이브를 읽을 수 없습니다.");
        for (File file : files) {
            if (Files.isSymbolicLink(file.toPath()) || !Paths.component(file.getName())) continue;
            if (file.isDirectory()) {
                exportFolder(zip, file, prefix + file.getName() + "/");
            } else if (file.isFile()) {
                zip.putNextEntry(new ZipEntry(prefix + file.getName()));
                Files.copy(file.toPath(), zip);
                zip.closeEntry();
            }
        }
    }
}
