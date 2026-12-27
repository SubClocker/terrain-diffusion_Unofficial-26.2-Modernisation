package com.github.xandergos.terraindiffusionmc.explorer;

import com.github.xandergos.terraindiffusionmc.pipeline.WorldCachesCheck;
import com.github.xandergos.terraindiffusionmc.world.ContinentSize;
import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.awt.geom.Path2D;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Self-checking test: where an export says that the frontiers, waypoints, players and the ruler's path are. On a planet it
 * is longitude and latitude in every projection, on an endless world blocks; what lies in a cut-out frontier is told by it.
 */
public class ExplorerExportCheck {
    private static int bad;

    private static void check(String what, boolean ok, Object got) {
        System.out.println((ok ? "PASS " : "FAIL ") + what + "   [" + got + "]");
        if (!ok) bad++;
    }

    /** The features of an export in this projection with a square frontier, a waypoint and a player at (x, z) and a ruler from there. */
    private static List<Map<String, Object>> features(ExplorerExport.Proj p, long x, long z, boolean planet) throws Exception {
        ExplorerExport.Job job = new ExplorerExport.Job("check");
        job.width = p.w;
        job.height = p.h;
        job.proj = p;
        String at = "{'name':'here','x':" + x + ",'z':" + z + "}";
        job.vectors = JsonParser.parseString(("{'frontiers':[{'name':'land','color':'#ff0000','rings':[[[" + x + "," + z + "],[" + (x + 4096) + "," + z + "],[" + (x + 4096) + "," + (z + 4096)
                + "],[" + x + "," + (z + 4096) + "]]]}],'waypoints':[" + at + "],'players':[" + at + "],'ruler':{'text':'','points':[[" + x + "," + z + "],[" + (x + 4096) + "," + z + "]]}}")
                .replace('\'', '"')).getAsJsonObject();
        List<Map<String, Object>> out = new ArrayList<>();
        ExplorerExport.vectors(job, p, new ArrayList<>(), out, planet);
        ExplorerExport.ruler(job, p, new ArrayList<>(), out, planet);
        return out;
    }

    private static JsonObject geometry(Map<String, Object> feature) {
        return new Gson().toJsonTree(feature.get("geometry")).getAsJsonObject();
    }

    /** The first position in a geometry. */
    private static double[] first(Map<String, Object> feature) {
        var a = geometry(feature).getAsJsonArray("coordinates");
        while (a.get(0).isJsonArray()) a = a.get(0).getAsJsonArray();
        return new double[]{a.get(0).getAsDouble(), a.get(1).getAsDouble()};
    }

    private static boolean all(List<Map<String, Object>> l, double a, double b) {
        for (var f : l) if (Math.abs(first(f)[0] - a) > 1e-4 || Math.abs(first(f)[1] - b) > 1e-4) return false;
        return l.size() == 4;
    }

    private static String said(List<Map<String, Object>> l) {
        StringBuilder s = new StringBuilder();
        for (var f : l) s.append(first(f)[0]).append(' ').append(first(f)[1]).append(", ");
        return s.toString();
    }

    public static void main(String[] a) throws Exception {
        WorldCachesCheck.game();
        int sc = WorldScaleManager.getCurrentScale();
        WorldPlanet.set(WorldPlanet.CURRENT, ContinentSize.EARTH, sc);
        long per = WorldPlanet.periodBlocks(), x = per / 8, z = -per / 16;   // 45 degrees east, 22.5 north
        double[] c = WorldPlanet.canonical(x, z);
        double lon = WorldPlanet.longitudeDeg(c[0]), lat = WorldPlanet.latitudeDeg(c[1]);
        double i = z / (double) sc, j = x / (double) sc;
        var plane = new ExplorerExport.Plane(1000, 1000, i - 2000, j - 2000, i + 2000, j + 2000);
        var l = features(plane, x, z, true);
        check("block map of a planet: longitude and latitude", all(l, lon, lat), said(l) + "wanted " + lon + " " + lat);
        var g = features(new ExplorerExport.Equi(1000, 500, -180, 360, 90, -90), x, z, true);
        check("flat map of it: the same", all(g, lon, lat), said(g));
        boolean same = true;
        for (int k = 0; k < l.size() && k < g.size(); k++) same &= geometry(l.get(k)).equals(geometry(g.get(k)));
        check("every corner is the same in both", same, "");

        // in a cut-out frontier, also on the copy of the planet beyond its seam
        for (long turn : new long[]{0, 1, -1}) {
            double J = j + turn * per / (double) sc;
            var p = new ExplorerExport.Plane(1000, 1000, i - 2000, J - 2000, i + 2000, J + 2000);
            ExplorerExport.Job job = new ExplorerExport.Job("cut");
            Path2D.Double path = new Path2D.Double();
            double[] u = p.fwd(i - 100, J - 100), v = p.fwd(i + 700, J + 700);
            path.append(new java.awt.geom.Rectangle2D.Double(u[0], u[1], v[0] - u[0], v[1] - u[1]), false);
            job.cutPath = path;
            int in = 0, out = 0;
            for (var f : l) if (ExplorerExport.insideCut(job, p, true, f)) in++;
            for (var f : features(p, x + 12000, z, true)) if (!"frontier".equals(((Map<?, ?>) f.get("properties")).get("kind")) && !ExplorerExport.insideCut(job, p, true, f)) out++;
            check("what lies in the frontier is known, " + turn + " times round", in == 4 && out == 3, in + " in, " + out + " out");
        }

        WorldPlanet.set(WorldPlanet.ENDLESS, ContinentSize.DEFAULT, sc);
        l = features(plane, x, z, false);
        check("endless world: blocks", all(l, x, z), said(l));
        System.out.println(bad == 0 ? "ALL PASS" : bad + " FAILED");
        System.exit(bad == 0 ? 0 : 1);
    }
}
