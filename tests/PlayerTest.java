package dev.pocket.rpg;

import java.io.*;
import java.nio.file.Files;
import java.util.*;
import java.util.zip.ZipInputStream;

public class PlayerTest {
    interface Task { void run() throws Exception; }
    static int checks;
    static void check(boolean ok) {
        if (!ok) throw new AssertionError("Failed check " + (checks + 1));
        checks++;
    }
    static void blocked(Task task) throws Exception {
        try { task.run(); } catch (IOException e) { checks++; return; }
        throw new AssertionError("Access should be denied");
    }
    static ByteArrayInputStream archive(String... entries) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (java.util.zip.ZipOutputStream zip = new java.util.zip.ZipOutputStream(bytes)) {
            for (String name : entries) {
                zip.putNextEntry(new java.util.zip.ZipEntry(name));
                zip.write(87);
                zip.closeEntry();
            }
        }
        return new ByteArrayInputStream(bytes.toByteArray());
    }
    public static void main(String[] args) throws Exception {
        check(Paths.clean("/Data\\Characters//./Test.JSON").equals("Data/Characters/Test.JSON"));
        check(Paths.key("A\u0300.OGG").equals(Paths.key("À.ogg")));
        check(Paths.engine("Utils.RPGMAKER_NAME = 'MV';", "MV"));
        check(Paths.engine("Utils.RPGMAKER_NAME=\"MZ\";", "MZ"));
        check(!Paths.engine("Utils.RPGMAKER_NAME='MV';", "MZ"));
        blocked(() -> Paths.clean("../www/index.html"));
        blocked(() -> Paths.clean("save\\..\\file"));
        blocked(() -> Paths.clean("C:/data"));
        blocked(() -> Paths.clean("a\0b"));
        check(Arrays.equals(Paths.range("bytes=10-99", 25), new long[]{10,24}));
        check(Arrays.equals(Paths.range("bytes=10-", 25), new long[]{10,24}));
        check(Arrays.equals(Paths.range("bytes=-2", 25), new long[]{23,24}));
        check(Paths.range("bytes=30-", 25).length == 0);
        check(Paths.range("bytes=5-2", 25).length == 0);
        check(Paths.range(null, 25) == null);
        byte[] data = {2,3,5,7,11};
        check(Arrays.equals(Paths.read(Paths.slice(new ByteArrayInputStream(data),1,3),3),new byte[]{3,5,7}));
        blocked(() -> Paths.read(new ByteArrayInputStream(data),4));
        File base = Files.createTempDirectory(new File("build").toPath(),"tests-").toFile();
        Saves saves = new Saves(base, UUID.randomUUID().toString());
        check(saves.dir.mkdir());
        blocked(() -> saves.file("save/../index.html"));
        blocked(() -> saves.file("data/System.json"));
        blocked(() -> saves.file("save/folder/../../file1.rmmzsave"));
        blocked(() -> saves.write(base, data));
        saves.write(saves.file("/save/File1.rmmzsave"), data);
        check(saves.file("SAVE/file1.rmmzsave").isFile());
        saves.write(saves.file("save/file1.rmmzsave"),new byte[]{88});
        check(saves.dir.list().length == 1);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        saves.export(out);
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(out.toByteArray()))) {
            check(zip.getNextEntry().getName().equals("save/File1.rmmzsave"));
            check(zip.read() == 88 && zip.read() == -1);
            check(zip.getNextEntry() == null);
        }
        saves.write(saves.file("save/Profiles/Alice/slot1.rpgsave"),data);
        check(saves.file("SAVE/profiles/alice/SLOT1.rpgsave").isFile());
        blocked(() -> saves.privateFile("js/boot.js",false));
        blocked(() -> saves.privateFile("config/../../secret.json",false));
        saves.write(saves.privateFile("settings/layout.json",false),data);
        check(saves.existing("SETTINGS/LAYOUT.JSON").length() == data.length);
        out.reset();
        saves.export(out);
        Set<String> names = new HashSet<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(out.toByteArray()))) {
            java.util.zip.ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) names.add(entry.getName());
        }
        check(names.equals(new HashSet<>(Arrays.asList("save/File1.rmmzsave","save/Profiles/Alice/slot1.rpgsave"))));
        byte[] backup = out.toByteArray();
        check(!saves.canUndo());
        blocked(saves::undoRestore);
        blocked(() -> saves.restore(archive("save/file.rpgsave"),"MZ"));
        blocked(() -> saves.restore(archive("save/Global.rmmzsave","save/config.rmmzsave"),"MZ"));
        blocked(() -> saves.restore(archive("save/CONFIG.rpgsave","save/slot/global.rpgsave"),"MV"));
        blocked(() -> saves.restore(archive("save/file.rmmzsave","save/../bad.dat"),"MZ"));
        blocked(() -> saves.restore(archive("/save/file.rmmzsave"),"MZ"));
        blocked(() -> saves.restore(archive("save/file.rmmzsave","save/FILE.rmmzsave"),"MZ"));
        blocked(() -> saves.restore(archive("save\\sub\\..\\file.rmmzsave"),"MZ"));
        blocked(() -> saves.restore(archive("save\\sub\\file.rmmzsave","SAVE/sub/File.rmmzsave"),"MZ"));
        blocked(() -> saves.restore(archive("\\save\\file.rmmzsave"),"MZ"));
        blocked(() -> saves.restore(archive("save\\file.rmmzsave","save\\sub\\"),"MZ"));
        blocked(() -> saves.restore(archive("save/file.rmmzsave","other/file"),"MZ"));
        blocked(() -> saves.restore(new ByteArrayInputStream(Arrays.copyOf(backup,backup.length-18)),"MZ"));
        check(!saves.canUndo() && saves.file("save/File1.rmmzsave").isFile());
        saves.restore(archive("SAVE\\이름\\File2.rmmzsave"),"MZ");
        check(saves.file("save/이름/file2.rmmzsave").isFile());
        saves.undoRestore();
        check(saves.file("save/file1.rmmzsave").isFile());
        saves.restore(archive("save/File2.rmmzsave"), "MZ");
        check(saves.canUndo() && saves.file("save/file2.rmmzsave").isFile());
        check(!saves.file("save/file1.rmmzsave").exists());
        blocked(() -> saves.restore(archive("save/wrong.rpgsave"), "MZ"));
        saves.undoRestore();
        check(saves.file("save/file1.rmmzsave").isFile() && !saves.file("save/file2.rmmzsave").exists());
        saves.undoRestore();
        check(saves.file("save/file2.rmmzsave").isFile());
        saves.restore(new ByteArrayInputStream(backup),"MZ");
        check(Arrays.equals(data, Files.readAllBytes(saves.file("save/profiles/alice/slot1.rpgsave").toPath())));
        check(saves.existing("settings/layout.json").length() == data.length);
        File pending = new File(base, saves.dir.getName() + ".pending");
        Files.move(saves.dir.toPath(), pending.toPath());
        Saves recovered = new Saves(base,saves.dir.getName());
        check(recovered.file("save/File1.rmmzsave").isFile() && recovered.canUndo());
        Files.move(saves.dir.toPath(), pending.toPath());
        check(saves.dir.mkdir());
        saves.write(saves.file("save/file3.rmmzsave"),data);
        new Saves(base,saves.dir.getName()).undoRestore();
        check(saves.file("save/File1.rmmzsave").isFile());
        check(!saves.file("save/file3.rmmzsave").exists());
        System.out.println(checks + " checks passed");
    }
}
