package cubicproof;

import net.fabricmc.loader.api.entrypoint.PreLaunchEntrypoint;

/** -Dtd.link=class,class: loads and links (verifies) each class as the mixins leave it, says how it went, and ends. -Dtd.check=columns,light: those checks too, on the same classes. */
public class LinkCheck implements PreLaunchEntrypoint {
    @Override
    public void onPreLaunch() {
        if (Boolean.getBoolean("nomodels")) keptWindows();
        if (Boolean.getBoolean("td.standin")) com.github.xandergos.terraindiffusionmc.pipeline.StandInModels.use();
        String l = System.getProperty("td.link");
        if (l == null) return;
        int bad = 0;
        if (l.startsWith("@")) { // a file with class names: only loaded, for a comparison of what the mixins make of them (-Dmixin.debug.export=true)
            int n = 0;
            try {
                for (String c : java.nio.file.Files.readAllLines(java.nio.file.Path.of(l.substring(1)))) {
                    try {
                        Class.forName(c, false, LinkCheck.class.getClassLoader());
                        n++;
                    } catch (Throwable t) {
                        System.out.println("[link] not loaded: " + c + " " + t.toString().lines().findFirst().orElse(""));
                    }
                }
            } catch (java.io.IOException e) {
                throw new RuntimeException(e);
            }
            System.out.println("[link] " + n + " classes loaded");
            System.out.flush();
            Runtime.getRuntime().halt(0);
        }
        for (String n : l.split(",")) {
            try {
                Class<?> c = Class.forName(n, false, LinkCheck.class.getClassLoader());
                int own = 0;
                for (var m : c.getDeclaredMethods()) if (m.getName().contains("td$") || m.getName().contains("cubicproof$")) own++;
                System.out.println("[link] OK " + n + ", handlers of ours: " + own);
            } catch (Throwable t) {
                bad++;
                Throwable r = t;
                while (r.getCause() != null) r = r.getCause();
                System.out.println("[link] FAIL " + n + ": " + t.toString().lines().findFirst().orElse("") + " / " + r.toString().lines().limit(6).toList());
            }
        }
        System.out.println("[link] " + bad + " bad");
        if (System.getProperty("td.check") != null) {
            net.minecraft.SharedConstants.tryDetectVersion();
            net.minecraft.server.Bootstrap.bootStrap();
        }
        for (String c : System.getProperty("td.check", "").split(",")) {
            try {
                if (c.equals("table")) MemTable.main(null);
                else if (c.equals("queue")) QueueCheck.main(null);
                else if (c.equals("around")) AroundCheck.main(null);
                else if (c.equals("ground")) GroundCheck.main(null);
                else if (c.equals("bed")) BedCheck.main(null);
                else if (c.equals("wait")) WaitCheck.main(null);
                else if (c.equals("cliffsaved")) CliffGround.main(null);
                else if (c.equals("order")) OrderCheck.main(null);
                else if (c.equals("cliffs")) CliffCheck.main(null);
                else if (c.equals("bank")) BankCheck.main(null);
                else if (c.equals("notes")) NotesCheck.main(null);
                else if (c.equals("ahead")) AheadCheck.main(null);
                else if (c.equals("twice")) TwiceCheck.main(null);
                else if (c.equals("saved")) SavedCheck.main(null);
                else if (c.equals("save")) SaveCheck.main(null);
                else if (c.equals("geology")) GeoCount.main(null);
                else if (c.equals("savedrock")) cubicproof.rock.SavedRock.main(null);
                else if (c.equals("stone")) cubicproof.rock.StoneCheck.main(null);
                else if (c.equals("columns")) ColumnCheck.main(null);
                if (c.equals("light")) LightCheck.main(null);
                if (c.equals("rock")) RockCheck.main(null);
            } catch (Throwable t) {
                bad++;
                System.out.print("[link] " + c + " ended with ");
                t.printStackTrace(System.out);
            }
        }
        System.out.flush();
        Runtime.getRuntime().halt(bad);
    }

    /** -Dnomodels=true -Dtdstore=folder: what the terrain models gave once is read from the disk, by a test class put before the mod's own store. */
    static void keptWindows() {
        try {
            var u = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
            u.setAccessible(true);
            var models = com.github.xandergos.terraindiffusionmc.pipeline.PipelineModels.class;
            for (Object[] q : new Object[][]{{"INSTANCE", ((sun.misc.Unsafe) u.get(null)).allocateInstance(models)}, {"loadDone", new java.util.concurrent.CountDownLatch(0)}, {"loadStarted", true}}) {
                var f = models.getDeclaredField((String) q[0]);
                f.setAccessible(true);
                f.set(null, q[1]);
            }
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }
}
