package com.github.xandergos.terraindiffusionmc.village;

/**
 * Names of settlements: the same invented syllables the explorer map names seas, rivers and ranges with, and an ending that
 * belongs to the region, so that the villages of one country sound alike and those beyond the mountains do not. A name
 * depends on the world and the cell of the list the settlement was found in ({@link SettlementIndex.Settlement#id}), and
 * on nothing that may change: not where it stands in the end, nor how large it is or grows. So signposts, maps and
 * commands give a place the same name, also one whose ground nobody has seen yet.
 */
public final class SettlementNames {
    private static final String[] ON = {"", "b", "br", "c", "d", "dr", "f", "g", "gr", "h", "k", "l", "m", "n", "p", "r", "s", "st", "t", "tr", "v", "z", "y"};
    private static final String[] NU = {"a", "e", "i", "o", "u", "a", "e", "o", "ai", "ou", "ia"};
    private static final String[] CO = {"", "", "n", "r", "l", "s", "nd", "rn", "m", "sk", "lt", "v", "k"};

    /** Endings of a country; the first two, those of towns, are half as common as the others. */
    private static final String[][] MILD = {
            {"kale", "hisar", "koy", "tepe", "dere", "su", "ova", "li", "oren"},
            {"opol", "grad", "ovo", "itsa", "evo", "ets", "ino", "ena"},
            {"isi", "umi", "uri", "eti", "ani", "ara", "auri", "ula"},
            {"ounta", "opoli", "ousa", "ari", "ena", "ada", "eri", "os"},
            {"esti", "etu", "ivka", "any", "eni", "oara", "ita", "aia"}};
    private static final String[][] COLD = {
            {"stad", "borg", "vik", "nes", "by", "mark", "sund", "dal"},
            {"gorsk", "insk", "ovka", "ozero", "ino", "aya", "ma", "nka"}};
    private static final String[][] WARM = {
            {"abad", "oum", "ane", "ara", "ir", "ouk", "esh", "at"},
            {"ando", "ombe", "ala", "oru", "adi", "ise", "onga", "abe"}};

    private SettlementNames() {
    }

    /** The name of a settlement, or of the monastery at the end of a road (at most 12 letters). A castle bears the name of its town. */
    public static String of(SettlementIndex.Settlement s) {
        return CastleRoads.is(s) ? of(s.id() << 8 >> 8) : of(s.id(), RoadNetwork.lone(s));
    }

    /** What a signpost says of a place: its name; of a castle, whose road never leaves the land of its town, only what it is. */
    static String sign(SettlementIndex.Settlement s) {
        return CastleRoads.is(s) ? "Castle" : of(s);
    }

    /** The name of the settlement with this id. */
    static String of(long id) {
        return of(id, false);
    }

    private static String of(long id, boolean lone) {
        long world = SettlementIndex.worldSeed(), cell = lone ? id << 8 >> 8 : id;   // (without its mark)
        double reg = 3600 * Math.pow(SettlementIndex.scale(), 0.85), wide = SettlementIndex.cellBlocks();
        long rx = (long) Math.floor(((int) (cell >> 32) + 0.5) * wide / reg), rz = (long) Math.floor(((int) cell + 0.5) * wide / reg);
        float[] c = SiteClimate.at((rx + 0.5) * reg, (rz + 0.5) * reg, SettlementIndex.coarseBlocks());
        float tAnn = c != null ? c[1] : 10f;
        String[][] group = tAnn < 4.5f ? COLD : tAnn > 20f ? WARM : MILD;
        String[] ends = group[(int) Math.floorMod(SettlementIndex.mix(world ^ 0x4A3EL, rx, rz), (long) group.length)];
        long h = SettlementIndex.mix(world ^ 0x5E77L, id, 0x3A3E);
        StringBuilder b = new StringBuilder();
        int syl = SettlementIndex.unit(h) < 0.45 ? 2 : 1;
        for (int i = 0; i < syl; i++) {
            h = SettlementIndex.mix(h, i, 1);
            b.append(ON[(int) ((h >>> 8) % ON.length)]).append(NU[(int) ((h >>> 20) % NU.length)]);
            if (i == syl - 1) b.append(CO[(int) ((h >>> 32) % CO.length)]);
        }
        h = SettlementIndex.mix(h, 7, 7);
        int k = (int) ((h >>> 12) % (2 * ends.length - 2));
        String end = ends[k < 2 ? k : k / 2 + 1];
        String root = b.toString();
        if (vowel(root.charAt(root.length() - 1)) && vowel(end.charAt(0))) root = root.length() > 2 ? root.substring(0, root.length() - 1) : root + "n";
        if (root.length() < 2) root = "a" + root;
        String r = (root + end).replaceAll("(.)\\1\\1+", "$1$1");
        if (r.length() > 12) r = r.substring(r.length() - 12);
        return Character.toUpperCase(r.charAt(0)) + r.substring(1);
    }

    private static boolean vowel(char c) {
        return "aeiouy".indexOf(c) >= 0;
    }
}
