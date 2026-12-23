package com.github.xandergos.terraindiffusionmc.client;

import com.github.xandergos.terraindiffusionmc.client.map.MiddleRafts;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * Self-checking test (run its main): the map's middle cloud stands where the sky's does. {@link MiddleRafts} against 1000
 * points of td_ac_raft and td_ac_floc as a shader reckoned them (middle_rafts.txt: about the origin, 7000 km from it and
 * anywhere within 10000 km), and the shader's text against the one the table was made from.
 */
public final class MiddleRaftsCheck {
    private MiddleRaftsCheck() {
    }

    public static void main(String[] args) throws Exception {
        String glsl = read("/td_shaders/include/td/td_weather.glsl");
        String text = function(glsl, "float td_noise2(") + function(glsl, "vec4 td_ac_raft(") + function(glsl, "float td_ac_floc(");
        String now = Integer.toHexString(text.replaceAll("//[^\\n]*", "").replaceAll("\\s+", "").hashCode()), then = "";
        double worst = 0, sum = 0, worstTufts = 0, worstIn = 0, worstClosed = 0;
        float[] raft = new float[4];
        int n = 0, apart = 0, under5 = 0;
        for (String line : read("/middle_rafts.txt").split("\n")) {
            if (line.startsWith("# text ")) then = line.substring(7).trim();
            if (line.startsWith("#") || line.isBlank()) continue;
            String[] v = line.trim().split(" ");
            double x = Double.parseDouble(v[0]), z = Double.parseDouble(v[1]);
            float cover = Float.parseFloat(v[2]);
            MiddleRafts.raft(x, z, cover, raft);
            double none = cover <= 0.01f ? 0 : 1, d = Math.abs(raft[0] - none * Double.parseDouble(v[3]));
            worst = Math.max(worst, d);
            worstTufts = Math.max(worstTufts, Math.abs(raft[1] - none * Double.parseDouble(v[4])));
            worstIn = Math.max(worstIn, Math.abs(raft[2] - none * Double.parseDouble(v[5])));
            worstClosed = Math.max(worstClosed, Math.abs(raft[3] - none * Double.parseDouble(v[6])));
            sum += d;
            if (d > 0.02) apart++;
            if (cover <= 0.03f && raft[0] > 0.02f) under5++;
            n++;
        }
        System.out.printf("%d points: apart by %.4f on average, %.4f at most (tufts %.4f, how far in %.4f, how closed %.4f), %d by more than 0.02; clouds under 3 %% cover at %d%n",
                n, sum / Math.max(n, 1), worst, worstTufts, worstIn, worstClosed, apart, under5);
        boolean same = now.equals(then);
        if (!same) System.out.println("the shader's sums changed (" + now + ", the table's " + then + "): change MiddleRafts with them and make the table again");
        boolean ok = same && n == 1000 && apart == 0 && worstTufts < 0.02 && worstIn < 0.03 && worstClosed < 0.03;
        System.out.println(ok ? "PASS" : "FAIL");
        if (!ok) System.exit(1);
    }

    private static String function(String s, String head) {
        int i = s.indexOf(head);
        return s.substring(i, s.indexOf("\n}\n", i) + 3);
    }

    private static String read(String name) throws Exception {
        try (InputStream in = MiddleRaftsCheck.class.getResourceAsStream(name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).replace("\r", "");
        }
    }
}
